import {customerCaption,municipality,localTime} from '../components/merchantDisplay';
import { useEffect, useState } from 'react';
import { Button, Drawer, Input, Select, Spin } from 'antd';
import { authorizedFetch, masterDataApi, type MerchantProfile, type GeographicArea } from '../api';
import { useUserRole } from '../context/UserRoleContext';
import { useI18n } from '../i18n';
import { copy } from './copy';
import { validYen } from './FeeAdjustment';

type Mode = 'PER_PACKAGE' | 'FREE' | 'PERCENT' | 'FREIGHT' | 'INHERIT';
type Rate = { mode: Mode; yen?: number; percent?: number };
type Revision = { rate: Rate; version: number; effectiveAt: string };
type Rules = { base: Revision | null; agreement: Revision | null; effective: Revision | null };
type Target = 'base' | 'agreement';
type Props = { profile: MerchantProfile; close: () => void };

function Area({parent, value, onChange, disabled}: {
  parent: string; value?: string; onChange: (code: string) => void; disabled: boolean;
}) {
  const feeText = copy(useI18n().locale);
  const [rows, setRows] = useState<GeographicArea[]>();
  const [retry, setRetry] = useState(0);
  useEffect(() => {
    let active = true;
    masterDataApi.geographicAreas(parent).then(data => {
      if (active) setRows(data);
    }, () => { if (active) setRows([]); });
    return () => { active = false; };
  }, [parent, retry]);
  const label = feeText(parent === 'JP' ? 'pref' : 'city');
  if (!rows?.length && rows) return <Button onClick={() => { setRows(undefined); setRetry(retry + 1); }}>{label} · {feeText('reload')}</Button>;
  return <Select aria-label={label} placeholder={label} value={value} onChange={onChange}
    popupClassName="fee-options" virtual={false} loading={!rows} disabled={disabled || !rows}
    showSearch optionFilterProp="label" options={rows?.map(r => ({label:r.name, value:r.code}))} />;
}

export function Rule({profileId, area, admin, lock, locked}: {
  lock: (state: boolean) => void; locked: boolean; admin: boolean;
} & ({profileId: string; area?: string} | {profileId?: undefined; area: string})) {
  const { locale } = useI18n();
  const feeText = copy(locale);
  const [rules, setRules] = useState<Rules>();
  const [error, setError] = useState<'fail' | 'denied' | 'stale'>();
  const [saved, setSaved] = useState(false);
  const [target, setTarget] = useState<Target>();
  const [mode, setMode] = useState<Mode>(area ? 'FREIGHT' : 'PER_PACKAGE');
  const [input, setInput] = useState('');
  const [busy, setBusy] = useState(false);
  const [refresh, setRefresh] = useState(0);
  const query = new URLSearchParams(area ? {areaCode:area} : {});
  const read = new URLSearchParams(query);
  if (profileId !== undefined) read.set('profileId',profileId);
  const readUrl = '/api/fees/rules?' + read;
  const baseOnly = profileId === undefined;
  useEffect(() => {
    const controller = new AbortController();
    setBusy(true);
    authorizedFetch(readUrl, {signal:controller.signal}).then(async response => {
      const data = response.ok && (await response.json()).data;
      if (controller.signal.aborted) return;
      if (!data || (baseOnly && data.areaCode !== area)) setError(response.status === 403 ? 'denied' : 'fail');
      else { setRules(data); setError(undefined); }
    }).catch(() => { if (!controller.signal.aborted) setError('fail'); })
      .finally(() => { if (!controller.signal.aborted) setBusy(false); });
    return () => controller.abort();
  }, [readUrl, refresh, area, baseOnly]);

  function describe(rev: Revision | null) {
    if (!rev) return feeText('missing');
    const r = rev.rate;
    if (r.mode === 'FREE') return feeText('FREE');
    if (r.mode === 'PERCENT') return r.percent + '%';
    return '¥' + r.yen?.toLocaleString(locale) + (r.mode === 'PER_PACKAGE' ? ' · ' + feeText('PER_PACKAGE') : '');
  }
  function edit(next: Target) {
    const rate = rules?.[next]?.rate;
    setTarget(next);
    lock(true);
    setSaved(false);
    setMode(area ? 'FREIGHT' : rate && rate.mode !== 'INHERIT' ? rate.mode : 'PER_PACKAGE');
    setInput(String(rate?.yen ?? rate?.percent ?? ''));
  }
  const valid = mode === 'FREE' || mode === 'INHERIT' || (mode === 'PERCENT'
    ? /^\d{1,6}(\.\d{1,6})?$/.test(input) : validYen(input));
  async function save() {
    if (!target || !rules || busy || !valid || error || (target === 'base' && !admin)) return;
    if (target === 'agreement' && !profileId) return;
    const path = target === 'base' ? 'base' : 'customers/' + encodeURIComponent(profileId!);
    const rate = mode === 'FREE' || mode === 'INHERIT' ? {mode}
      : mode === 'PERCENT' ? {mode, percent:Number(input)} : {mode, yen:Number(input)};
    setBusy(true);
    try {
      const response = await authorizedFetch('/api/fees/' + path + (area ? '?' + query : ''), {
        method:'PUT', body:JSON.stringify({expectedVersion:rules[target]?.version ?? 0, rate})
      }, {withJsonContentType:true, includeCsrfToken:true});
      const result = await response.json();
      if (!response.ok || !result.data || (baseOnly && result.data.areaCode !== area)) {
        setError(response.status === 403 ? 'denied' : result.errorCode === 'INVALID_STATUS' ? 'stale' : 'fail');
        return;
      }
      if (target === 'base' && !baseOnly) {
        // A base receipt contains no customer agreement. Refresh the combined view.
        setRules(undefined);
        setRefresh(n => n + 1);
      } else setRules(result.data);
      setTarget(undefined);
      lock(false);
      setSaved(true);
    } catch { setError('fail'); }
    finally { setBusy(false); }
  }

  const custom = rules?.agreement && rules.agreement.rate.mode !== 'INHERIT';
  const choices: Mode[] = area ? ['FREIGHT'] : ['PER_PACKAGE','PERCENT','FREE'];
  if (target === 'agreement' && custom) choices.push('INHERIT');
  return <div className="fee-stack">
    {rules && <div className="fee-summary">
      {!baseOnly && <div>{feeText('current')}<strong>{describe(rules.effective)}</strong></div>}
      <div>{feeText('base')}<span>{describe(rules.base)}</span></div>
      {!baseOnly && <div>{feeText('customer')}<span>{custom ? describe(rules.agreement) : feeText('inherited')}</span></div>}
      {rules.effective && <small>{localTime(rules.effective.effectiveAt,locale)}</small>}
    </div>}
    {busy && <Spin />}
    {saved && <span role="status">{feeText('saved')}</span>}
    {error && <div className="fee-row" role="alert">{feeText(error)}
      <Button disabled={busy} onClick={() => setRefresh(n => n + 1)}>{feeText('reload')}</Button>
    </div>}
    {rules && !target && !error && <div className="fee-row">
      {!baseOnly && <Button disabled={busy || locked} onClick={() => edit('agreement')}>{feeText('edit')}</Button>}
      {admin && <Button disabled={busy || locked} onClick={() => edit('base')}>{feeText('editBase')}</Button>}
    </div>}
    {target && <div className="fee-stack">
      <strong>{feeText(target === 'base' ? 'editBase' : 'edit')}</strong>
      {target === 'base' && <span>{feeText('scope')}</span>}
      {choices.length > 1 && <div className="fee-row">{choices.map(choice =>
        <Button key={choice} disabled={busy} aria-pressed={mode === choice} onClick={() => {
          if (mode !== choice) { setMode(choice); setInput(''); }
        }}>{feeText(choice === 'INHERIT' ? 'reset' : choice === 'FREIGHT' ? 'freight' : choice)}</Button>)}</div>}
      {mode === 'INHERIT' ? <strong>{feeText('base')} · {describe(rules?.base ?? null)}</strong>
        : mode !== 'FREE' && <label>{feeText(mode === 'PERCENT' ? 'percent' : 'yen')}
          <Input disabled={busy} value={input} inputMode={mode === 'PERCENT' ? 'decimal' : 'numeric'}
            onChange={e => setInput(e.target.value)} />
        </label>}
      {!valid && <small>{feeText(mode === 'PERCENT' ? 'decimal' : 'invalid')}</small>}
      <div className="fee-row">
        <Button type="primary" disabled={!valid || !!error || busy} onClick={save}>{feeText(target === 'base' ? 'saveBase' : 'save')}</Button>
        <Button disabled={busy} onClick={() => { setTarget(undefined); lock(false); }}>{feeText('cancel')}</Button>
      </div>
    </div>}
  </div>;
}

export default function FeeDrawer({ profile, close }: Props) {
  const feeText = copy(useI18n().locale);
  const { user, isMerchant } = useUserRole();
  const [pref, setPref] = useState<string>();
  const [city, setCity] = useState<string>();
  const [locked, lock] = useState(false);
  const areas=[...new Set(profile.addresses.map(municipality).filter(Boolean))];
  const props = {profileId:profile.id, admin:!!user?.platformAdmin, lock, locked};
  return <Drawer open width={540} rootClassName="fee-drawer" closable={false} maskClosable={!locked}
    keyboard={!locked} onClose={close} title={feeText('title') + ' · ' + customerCaption(profile)}
    extra={<Button disabled={locked} onClick={close}>{feeText('close')}</Button>}>
    <div className="fee-ui">
      {!isMerchant && !user?.platformAdmin ? feeText('denied') : <>
        <section className="fee-stack"><h3>{feeText('service')}</h3><Rule {...props} /></section>
        <section className="fee-stack">
          <h3>{feeText('freight')}</h3>
          {!!areas.length && <div>{areas.join(' · ')}</div>}
          <div className="fee-row">
            <Area parent="JP" value={pref} disabled={locked} onChange={code => { setPref(code); setCity(undefined); }} />
            {pref && <Area key={pref} parent={pref} value={city} disabled={locked} onChange={setCity} />}
          </div>
          {city ? <Rule key={city} {...props} area={city} /> : <small>{feeText('area')}</small>}
        </section>
      </>}
    </div>
  </Drawer>;
}
