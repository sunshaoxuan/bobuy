"""Run the regional shelf candidate with a disposable loopback-only synthetic database."""
import argparse
import contextlib
import datetime
import json
import os
from pathlib import Path
import secrets
import shutil
import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
PRODUCT = "preview-costco-jp"
HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}))
FIXTURE = """
INSERT INTO bb_user(id, name, username, roles)
VALUES (100, 'Preview merchant', 'regional-preview', '["AGENT"]'::jsonb);
INSERT INTO bb_supplier(id, merchant_id, name)
VALUES ('preview-jp-supplier', 100, '{"en-US":"Preview supplier"}');
INSERT INTO bb_product(id, merchant_id, name, item_number, description, media_gallery, attributes, price_tiers)
VALUES ('preview-costco-jp', 100, '{"en-US":"Synthetic Japan Costco item","ja-JP":"検証用商品"}', 'PREVIEW-JP', '{}', '[]', '{}', '[]'),
       ('preview-unconfigured', 100, '{"en-US":"Unconfigured fixture"}', 'PREVIEW-UNKNOWN', '{}', '[]', '{}', '[]');
INSERT INTO bb_trip(id, agent_id, delivery_area, delivery_date, status)
VALUES (101, 100, 'Synthetic Tokyo delivery', CURRENT_DATE + 2, 'PUBLISHED');
INSERT INTO bb_trip_shelf_area VALUES (101, 'JP');
INSERT INTO bb_trip_destination_area VALUES (101, 'JP-13');
INSERT INTO bb_supplier_shipping_area VALUES ('preview-jp-supplier', 'JP-13');
INSERT INTO bb_product_region_config VALUES ('preview-costco-jp', 'preview-jp-supplier', FALSE);
INSERT INTO bb_product_shelf_trip VALUES ('preview-costco-jp', 101);
"""


def local_port():
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        return listener.getsockname()[1]


def request(port, path, area=None, age=0):
    headers = {}
    if area:
        observed = datetime.datetime.now(datetime.timezone.utc) - datetime.timedelta(seconds=age)
        headers = {"X-Bobuy-Region": area, "X-Bobuy-Region-Observed-At": observed.isoformat()}
    req = urllib.request.Request(f"http://127.0.0.1:{port}{path}", headers=headers)
    try:
        with HTTP.open(req, timeout=5) as response:
            return response.status, response.headers, response.read()
    except urllib.error.HTTPError as error:
        return error.code, error.headers, error.read()


def wait_for(probe, label, timeout=120):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            if probe():
                return
        except (OSError, urllib.error.URLError):
            pass
        time.sleep(1)
    raise RuntimeError(f"{label} did not become ready")


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def stop(process):
    if process.poll() is None:
        process.terminate()
        try:
            process.wait(timeout=10)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", type=Path, required=True, help="Candidate backend executable JAR")
    parser.add_argument("--java", default="java")
    parser.add_argument("--serve", action="store_true", help="Keep the verified preview open on loopback")
    args = parser.parse_args()
    jar = args.jar.resolve(strict=True)
    java = Path(shutil.which(args.java) or args.java).resolve(strict=True)
    node = shutil.which("node")
    vite = ROOT / "frontend/node_modules/vite/bin/vite.js"
    require(node and vite.is_file(), "Install the repository's frontend dependencies first")

    backend, web = local_port(), local_port()
    password = secrets.token_hex(24)
    jwt_secret = secrets.token_hex(40)
    image = "postgres:16-alpine"
    with tempfile.TemporaryDirectory(prefix="bobuy-regional-preview-") as scratch, contextlib.ExitStack() as cleanup:
        db = subprocess.check_output([
            "docker", "run", "--rm", "-d", "--tmpfs", "/var/lib/postgresql/data",
            "-e", f"POSTGRES_PASSWORD={password}", "-e", "POSTGRES_DB=bobuy_regional_preview",
            "-p", "127.0.0.1::5432", image,
        ], text=True).strip()
        cleanup.callback(subprocess.run, ["docker", "stop", db], stdout=subprocess.DEVNULL, check=False)
        port = int(subprocess.check_output(["docker", "port", db, "5432/tcp"], text=True).split(":")[-1])
        wait_for(lambda: subprocess.run(
            ["docker", "exec", db, "pg_isready", "-h", "127.0.0.1", "-U", "postgres"],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0, "Preview PostgreSQL")
        base_env = {k: os.environ[k] for k in ("PATH", "LANG", "LC_ALL") if k in os.environ}

        def spawn_backend(enabled, log):
            env = {
                **base_env,
                "SERVER_ADDRESS": "127.0.0.1", "SERVER_PORT": str(backend),
                "SPRING_DATASOURCE_URL": f"jdbc:postgresql://127.0.0.1:{port}/bobuy_regional_preview",
                "SPRING_DATASOURCE_USERNAME": "postgres", "SPRING_DATASOURCE_PASSWORD": password,
                "BOBBUY_SECURITY_JWT_SECRET": jwt_secret, "BOBBUY_SEED_ENABLED": "false",
                "SPRING_JPA_HIBERNATE_DDL_AUTO": "none", "SPRING_JPA_DATABASE_PLATFORM": "org.hibernate.dialect.PostgreSQLDialect",
                "SPRING_RABBITMQ_HOST": "127.0.0.1", "SPRING_RABBITMQ_PORT": "1",
                "SPRING_DATA_REDIS_HOST": "127.0.0.1", "SPRING_DATA_REDIS_PORT": "1",
                "SPRING_CLOUD_DISCOVERY_ENABLED": "false", "SPRING_CLOUD_NACOS_DISCOVERY_ENABLED": "false",
                "SPRING_CLOUD_NACOS_CONFIG_ENABLED": "false", "SPRING_RABBITMQ_LISTENER_SIMPLE_AUTO_STARTUP": "false",
            }
            if enabled:
                env["BOBBUY_REGIONAL_SHELVES_ENABLED"] = "true"
            with open(Path(scratch) / log, "w") as output:
                process = subprocess.Popen([str(java), f"-Duser.home={scratch}", "-jar", str(jar)], env=env, cwd=scratch,
                                           stdout=output, stderr=subprocess.STDOUT)
            cleanup.callback(stop, process)
            try:
                wait_for(lambda: request(backend, "/api/storefront/product-catalog")[0] == 200, log)
            except RuntimeError as error:
                raise RuntimeError(f"{error}\n{(Path(scratch) / log).read_text()[-6000:]}") from error
            return process

        off = spawn_backend(False, "default.log")
        subprocess.run(["docker", "exec", "-i", db, "psql", "-U", "postgres",
                        "-d", "bobuy_regional_preview", "-v", "ON_ERROR_STOP=1", "-q"],
                       input=FIXTURE, text=True, check=True)

        def pages(port, region=None, age=0):
            status, headers, payload = request(port, "/api/storefront/product-catalog", region, age)
            if status != 200 or "no-store" not in headers.get("Cache-Control", ""):
                log = Path(scratch) / ("default.log" if port == backend else "preview.log")
                raise RuntimeError(f"Catalog returned {status}, cache={headers.get('Cache-Control')}: "
                                   f"{payload[:300]!r}\n{log.read_text()[-6000:]}")
            return {item["productId"] for item in json.loads(payload)["data"]["items"]}

        require(pages(backend) == {PRODUCT, "preview-unconfigured"}, "Expected unchanged catalog with switch unset")
        stop(off)
        spawn_backend(True, "preview.log")
        with open(Path(scratch) / "vite.log", "w") as output:
            frontend = subprocess.Popen([node, str(vite), "--host", "127.0.0.1", "--port", str(web), "--strictPort"],
                                        cwd=ROOT / "frontend", env={**base_env, "BOBBUY_API_PROXY_TARGET": f"http://127.0.0.1:{backend}"},
                                        stdout=output, stderr=subprocess.STDOUT)
        cleanup.callback(stop, frontend)
        wait_for(lambda: request(web, "/")[0] == 200, "Preview website")
        detail = f"/api/storefront/product-browse/{PRODUCT}"
        require(request(web, f"/products?product={PRODUCT}")[0] == 200, "Website share route failed to load")
        for area, age, allowed in [("JP", 0, True), ("JP-13", 0, True), ("TW", 0, False),
                                   ("US", 0, False), (None, 0, False), ("JP", 601, False)]:
            require(pages(web, area, age) == ({PRODUCT} if allowed else set()), f"Wrong shelf for {area!r}, age {age}")
            require(request(web, detail, area, age)[0] == (200 if allowed else 404), f"Wrong detail for {area!r}, age {age}")
            status, _, payload = request(web, "/api/storefront/product-browse?query=PREVIEW-JP", area, age)
            require(status == 200 and json.loads(payload)["data"]["matchedTotal"] == int(allowed),
                    f"Wrong search result for {area!r}, age {age}")
            print(f"Verified synthetic request: {area or 'unknown'}, age={age}s, visible={allowed}", flush=True)
        if args.serve:
            print(f"Loopback website: http://127.0.0.1:{web}/ (Ctrl+C to remove fixture)", flush=True)
            frontend.wait()


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
