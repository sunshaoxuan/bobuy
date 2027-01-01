"""Publish one staged Bobuy release on its existing production node only."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time


def run(*args, **kwargs):
    return subprocess.run(args, check=True, **kwargs)


def refuse_persisted_overlay():
    overlay = Path('/opt/bobuy/.cd/runtime-env-last')
    if overlay.is_symlink() or overlay.exists():
        raise RuntimeError(
            'The manual publisher does not use the encrypted overlay and refuses '
            'production changes and recovery while .cd/runtime-env-last is present. '
            'Use CD, or set PROD_ENCRYPTED_ENV_ENABLED to false and complete a '
            'successful CD (which deletes the persisted overlay) before using '
            'the manual publisher.')


def validate_restored_database(expected, actual):
    if not expected or expected != actual:
        raise RuntimeError('Restored database differs from the stopped-writer snapshot')


def database_fingerprint(database=None):
    command = 'psql -U "$POSTGRES_USER" -d ' + (database or '"$POSTGRES_DB"') + ' -qAt -v ON_ERROR_STOP=1'

    def sql(query):
        return subprocess.check_output(['docker', 'exec', '-i', 'bobuy-postgres', 'sh', '-c', command],
            input=query, text=True).strip()

    tables = sql("select tablename from pg_tables where schemaname='public' order by tablename;").splitlines()
    if 'flyway_schema_history' not in tables:
        raise RuntimeError('Missing migration history in database snapshot')
    result = {}
    for table in tables:
        identifier = '"' + table.replace('"', '""') + '"'
        result[table] = sql("select count(*) || ':' || md5(coalesce(string_agg(v, chr(10) order by v), '')) "
            'from (select row_to_json(t)::text v from public.' + identifier + ' t) rows;')
    result['columns'] = sql("select md5(string_agg(row_to_json(c)::text, ',' order by table_name, column_name)) "
        "from (select table_name, column_name, column_default, is_nullable, data_type, "
        "udt_name, character_maximum_length, numeric_precision, numeric_scale from information_schema.columns "
        "where table_schema='public') c;")
    result['indexes'] = sql("select md5(string_agg(indexdef, ',' order by indexname)) from pg_indexes where schemaname='public';")
    constraints = json.loads(sql("select coalesce(json_agg(s), '[]'::json) from (select conrelid::regclass::text as relation, "
        "conname, contype, convalidated, condeferrable, condeferred, pg_get_constraintdef(c.oid) as definition "
        "from pg_constraint c join pg_namespace n on n.oid=c.connamespace where n.nspname='public' "
        "order by conrelid::regclass::text, conname) s;"))
    for constraint in constraints:
        if constraint['contype'] == 'c':
            # Reparse through PostgreSQL, which canonicalizes restored array casts.
            constraint['definition'] = sql('BEGIN; CREATE TEMP TABLE __bobuy_constraint_probe (LIKE '
                + constraint['relation'] + '); ALTER TABLE __bobuy_constraint_probe ADD CONSTRAINT __probe '
                + constraint['definition'] + "; SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                "WHERE conrelid='__bobuy_constraint_probe'::regclass AND conname='__probe'; ROLLBACK;")
    result['constraints'] = hashlib.sha256(json.dumps(constraints, sort_keys=True).encode()).hexdigest()
    result['sequences'] = sql("select md5(string_agg(sequencename || ':' || coalesce(last_value::text, 'null'), ',' order by sequencename)) "
        "from pg_sequences where schemaname='public';")
    return result


CONTENT_TABLES = ('bb_recommendation_post','bb_recommendation_item','bb_recommendation_image','bb_category','bb_supplier','bb_product','bb_merchant_sku','bb_order_header','bb_product_price_adjustment')


def content_projection_query(table, columns):
    if table not in CONTENT_TABLES or not columns or len(set(columns)) != len(columns):
        raise ValueError('Invalid frozen content projection')
    identifier = lambda value: '"' + value.replace('"', '""') + '"'
    arguments = ','.join("'" + name.replace("'", "''") + "',t." + identifier(name) for name in columns)
    return "select count(*) || ':' || md5(coalesce(string_agg(v, chr(10) order by v), '')) from (select jsonb_build_object(" + arguments + ')::text v from public.' + identifier(table) + ' t) rows;'


def content_fingerprint(before=None):
    # Freeze every pre-existing field, including IDs, publication state, original
    # image bytes and prices. Additive migration defaults do not fake a data edit.
    def sql(query):
        return subprocess.check_output(['docker','exec','-i','bobuy-postgres','sh','-c',
            'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -qAt -v ON_ERROR_STOP=1'],input=query,text=True).strip()
    result = {}
    if before is not None and not before:
        raise ValueError('Missing frozen-content inventory')
    for table in (before if before is not None else CONTENT_TABLES):
        columns = before[table]['columns'] if before is not None else sql("select column_name from information_schema.columns where table_schema='public' and table_name='" + table + "' order by ordinal_position;").splitlines()
        # V17 introduces this table. Freeze it on every subsequent release;
        # this release separately verifies that no adjustments were generated.
        if before is None and table == 'bb_product_price_adjustment' and not columns:
            continue
        # A removed/renamed old column fails in PostgreSQL; changed values/counts
        # fail the exact hash comparison. Backup restore still checks full schema.
        result[table] = {'columns':columns,'fingerprint':sql(content_projection_query(table,columns))}
    return result


def maintenance_config(config, estimated_end=None):
    blocks = list(re.finditer(r'location\s+/api\s*\{([^{}]*)\}', config))
    upstream = r'proxy_pass\s+http://gateway-service:8080\s*;'
    if len(blocks) != 1 or len(re.findall(upstream, blocks[0].group(1))) != 1:
        raise RuntimeError('Cannot establish the API write-freeze boundary')
    block = blocks[0]
    frozen = re.sub(upstream, 'default_type application/json;\n        return 503 \'{"message":"Release maintenance in progress"}\';', block.group())
    result = config[:block.start()] + frozen + config[block.end():]
    if estimated_end:
        # Unix seconds supplied by the release operator. Both direct and intercepted 503s
        # use the same deadline. Never interpolate arbitrary configuration into nginx.
        if not re.fullmatch(r'[0-9]{10}', estimated_end):
            raise ValueError('Expected maintenance end in Unix seconds')
        marker = '"message":"Release maintenance in progress"'
        result = result.replace(marker, marker + ',"estimatedEnd":' + str(int(estimated_end) * 1000))
    return result


def cleanup_added_tables_sql(snapshot):
    tables = sorted(set(snapshot) - {'columns','indexes','constraints','sequences'})
    if 'flyway_schema_history' not in tables or len(tables)<2 or any(not re.fullmatch(r'[a-zA-Z_][a-zA-Z0-9_]*',name) for name in tables):
        raise ValueError('Verified pre-upgrade table inventory is required for rollback')
    names=','.join("'"+name+"'" for name in tables)
    return """DO $cleanup$ DECLARE added record; BEGIN
    FOR added IN SELECT tablename FROM pg_tables WHERE schemaname='public'
      AND NOT (tablename=ANY(ARRAY["""+names+"""]::text[]))
    LOOP EXECUTE format('DROP TABLE public.%I CASCADE',added.tablename); END LOOP;
    END $cleanup$;"""


def restore_database(compose, dump, snapshot):
    refuse_persisted_overlay()
    added_table_cleanup = cleanup_added_tables_sql(snapshot)
    # All application writers stop before replacing the migrated database.
    run(*compose, 'stop', 'core-service', 'ai-service', 'im-service', 'auth-service', 'gateway-service')
    # A pre-upgrade dump does not know foreign keys introduced by an upgrade.
    # Remove dependency edges only while all writers are stopped; pg_restore
    # recreates the complete original constraints from the verified snapshot.
    run('docker', 'exec', '-i', 'bobuy-postgres', 'sh', '-c',
        'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -q -v ON_ERROR_STOP=1',
        input=DROP_FOREIGN_KEYS_SQL, text=True)
    # A pre-upgrade archive cannot remove tables created by the failed migration.
    # Remove only tables absent from the verified stopped-writer inventory; all
    # writers are stopped and the complete snapshot will restore old objects.
    run('docker','exec','-i','bobuy-postgres','sh','-c',
        'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -q -v ON_ERROR_STOP=1',
        input=added_table_cleanup,text=True)
    with dump.open('rb') as source:
        run('docker', 'exec', '-i', 'bobuy-postgres', 'sh', '-c',
            'pg_restore --clean --if-exists --exit-on-error -U "$POSTGRES_USER" -d "$POSTGRES_DB"', stdin=source)


DROP_FOREIGN_KEYS_SQL = """
DO $restore$
DECLARE constraint_row record;
BEGIN
    FOR constraint_row IN
        SELECT n.nspname, t.relname, c.conname FROM pg_constraint c
        JOIN pg_class t ON t.oid=c.conrelid JOIN pg_namespace n ON n.oid=t.relnamespace
        WHERE c.contype='f' AND n.nspname='public'
    LOOP
        EXECUTE format('ALTER TABLE %I.%I DROP CONSTRAINT %I',
            constraint_row.nspname, constraint_row.relname, constraint_row.conname);
    END LOOP;
END $restore$;
"""


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument('release')
    parser.add_argument('--mode', required=True, choices=('reference-data', 'maintenance'),
                        help='Explicit release classification; no implicit snapshot/write-freeze path')
    parser.add_argument('--plan', type=Path)
    parser.add_argument('--plan-sha256')
    parser.add_argument('--maintenance-reason')
    args = parser.parse_args(argv)
    if not re.fullmatch(r'[0-9]{8}\.[1-9][0-9]*', args.release):
        raise ValueError('Invalid release tag')
    root = Path('/opt/bobuy')
    refuse_persisted_overlay()
    stage = root / 'releases' / args.release
    if args.mode == 'reference-data':
        if args.maintenance_reason or not args.plan or not args.plan_sha256:
            parser.error('reference-data requires --plan and --plan-sha256, without maintenance options')
        from reference_data_release import execute_reference_import
        execute_reference_import(stage, args.plan, args.plan_sha256)
        return
    if args.plan or args.plan_sha256 or not args.maintenance_reason or not args.maintenance_reason.strip():
        parser.error('maintenance requires --maintenance-reason and cannot accept a reference-data plan')
    backup = stage / 'backup'
    if os.geteuid() != 0 or not (stage / 'images.tar').is_file():
        raise RuntimeError('Run as root with the staged image archive')
    if backup.exists():
        raise RuntimeError('Release already attempted; inspect its receipt before retrying')
    os.umask(0o077)
    backup.mkdir()
    (stage / 'maintenance-assessment.json').write_text(json.dumps({
        'mode': 'maintenance', 'reason': args.maintenance_reason,
        'fullSnapshot': True, 'globalWriteFreeze': True}, indent=2) + '\n')
    compose = ['docker', 'compose', '--env-file', '/etc/bobuy.env', '-p', 'bobuy',
               '-f', str(root / 'docker-compose.yml'), '-f', str(root / 'compose.production.yml')]
    applications = ['core-service', 'ai-service', 'im-service', 'auth-service',
                    'gateway-service', 'frontend']
    old_env = Path('/etc/bobuy.env').read_text()
    if len(re.findall(r'^BOBUY_RELEASE=.*$', old_env, re.M)) != 1:
        raise RuntimeError('Release setting must occur exactly once')
    shutil.copyfile('/etc/bobuy.env', backup / 'production.env')
    for name in ['docker-compose.yml', 'compose.production.yml', 'infra/nginx/bobuy.conf']:
        target = backup / name
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(root / name, target)
    snapshot = root / 'scripts/protected-node-state.py'
    before = subprocess.check_output(['python3', str(snapshot)])
    (stage / 'protected-before.json').write_bytes(before)
    run('docker', 'load', '-i', str(stage / 'images.tar'))

    def healthy(container):
        for _ in range(90):
            status = subprocess.check_output(['docker', 'inspect', container,
                '--format', '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}'], text=True).strip()
            if status == 'healthy':
                return
            time.sleep(2)
        raise RuntimeError(container + ' health timeout')

    database_upgrade_started = False
    backup_verified = False
    try:
        final_config = (stage / 'bobuy.conf').read_text()
        (root / 'infra/nginx/bobuy.conf').write_text(maintenance_config(final_config, os.getenv('BOBUY_MAINTENANCE_END')))
        run('docker', 'exec', 'bobuy-gateway', 'nginx', '-t')
        run('docker', 'exec', 'bobuy-gateway', 'nginx', '-s', 'reload')
        run(*compose, 'stop', *applications[:-1])
        expected_database = database_fingerprint()
        frozen_content = content_fingerprint()
        (stage / 'content-frozen-before.json').write_text(json.dumps(frozen_content, indent=2))
        with (backup / 'database.dump').open('wb') as output:
            run('docker', 'exec', 'bobuy-postgres', 'sh', '-c',
                'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc', stdout=output)
        database = 'bobuy_restore_' + args.release.replace('.', '_')
        run('docker', 'exec', 'bobuy-postgres', 'sh', '-c',
            'createdb -U "$POSTGRES_USER" ' + database)
        try:
            with (backup / 'database.dump').open('rb') as source:
                run('docker', 'exec', '-i', 'bobuy-postgres', 'sh', '-c',
                    'pg_restore --exit-on-error -U "$POSTGRES_USER" -d ' + database, stdin=source)
            validate_restored_database(expected_database, database_fingerprint(database))
        finally:
            run('docker', 'exec', 'bobuy-postgres', 'sh', '-c',
                'dropdb -U "$POSTGRES_USER" ' + database)
        (stage / 'backup-check.json').write_text(json.dumps({
            'databaseRestore': 'PASS', 'restoredMigrationHistoryAndSchema': 'PASS',
            'temporaryDatabaseRemoved': True, 'imageStorage': 'PostgreSQL database.dump (including image bytea)'}))
        backup_verified = True
        Path('/etc/bobuy.env').write_text(re.sub(r'^BOBUY_RELEASE=.*$',
            'BOBUY_RELEASE=' + args.release, old_env, flags=re.M))
        run(*compose, 'config', '--quiet')
        database_upgrade_started = True
        run(*compose, 'up', '-d', '--no-deps', 'core-service')
        healthy('bobuy-core-service')
        run(*compose, 'up', '-d', '--no-deps', *applications[1:])
        for service in applications[1:-1]:
            healthy('bobuy-' + service)
        current_content = content_fingerprint(frozen_content)
        validate_restored_database(frozen_content, current_content)
        (stage / 'content-frozen-after.json').write_text(json.dumps(current_content, indent=2))
        after = subprocess.check_output(['python3', str(snapshot)])
        (stage / 'protected-after.json').write_bytes(after)
        if json.loads(before) != json.loads(after):
            raise RuntimeError('Protected-node state changed; inspect without altering it')
        (stage / 'release-result.json').write_text(json.dumps({
            'release': args.release, 'applicationHealth': 'PASS', 'protectedState': 'PASS',
            'publicRegistration': 'CLOSED_PENDING_SMTP_ABUSE_RECOVERY',
            'browserVerification': 'PENDING'}))
        shutil.copyfile(stage / 'bobuy.conf', root / 'infra/nginx/bobuy.conf')
        run('docker', 'exec', 'bobuy-gateway', 'nginx', '-t')
        run('docker', 'exec', 'bobuy-gateway', 'nginx', '-s', 'reload')
        print('PASS: release activated; production browser verification still required')
    except Exception:
        if database_upgrade_started:
            if not backup_verified:
                raise RuntimeError('Refusing database rollback without a verified backup')
            restore_database(compose, backup / 'database.dump', expected_database)
            validate_restored_database(expected_database, database_fingerprint())
        Path('/etc/bobuy.env').write_text(old_env)
        shutil.copyfile(backup / 'infra/nginx/bobuy.conf', root / 'infra/nginx/bobuy.conf')
        run(*compose, 'up', '-d', '--no-deps', *applications)
        for service in applications[:-1]:
            healthy('bobuy-' + service)
        run('docker', 'exec', 'bobuy-gateway', 'nginx', '-t')
        run('docker', 'exec', 'bobuy-gateway', 'nginx', '-s', 'reload')
        print('Rollback activated with the verified pre-upgrade database when migration started.')
        raise


if __name__ == '__main__':
    main()
