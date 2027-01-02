import { orderLabel, productSummary } from '../displayLabels';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Button, Checkbox, Drawer, Input } from 'antd';
import { ArrowDownOutlined, ArrowUpOutlined } from '@ant-design/icons';
import type { Locale } from '../i18n';
import { currentOwner } from '../merchantOperation';
import { loadCompanions, sameDestination, type Companions, type Parcel, client, Conflict, Denied, Unavailable, Unsaved, type Address, type Board,
  type Command, type EventRow, type Outcome, type Stop } from './deliveryApi';
import { labels } from './deliveryLabels';
import './deliveryList.css';

type Props = { owner: string; trip: number; locale: Locale; fallback: ReactNode };
type Editor = { stop: Stop; mode: 'fill' | 'next' | 'history' };
type State = 'saving' | 'pending' | 'conflict' | 'unsaved';
const place = (a?: Address) => [a?.postalCode, a?.countryRegion, a?.city, a?.addressLine].filter(Boolean).join(' ');
const fields = ['contactName','prefecture','city','street','building','postalCode','areaCode'] as const;
const empty = { contactName:'', prefecture:'', city:'', street:'', building:'', postalCode:'', areaCode:'' };

function completion(stop: Stop, label: ReturnType<typeof labels>) {
  if (stop.remaining || !stop.packages.length) return '';
  const delivered = stop.packages.filter(p => p.outcome === 'DELIVERED').length;
  const pickedUp = stop.packages.filter(p => p.outcome === 'PICKUP').length;
  if (delivered + pickedUp !== stop.packages.length) return '';
  if (delivered && pickedUp) return <span className="delivery-mixed">
    {` · ${label('DELIVERED')} ${delivered} · ${label('PICKUP')} ${pickedUp}`}
  </span>;
  return ' · ' + label(delivered ? 'DELIVERED' : 'PICKUP');
}

function visits(rows: EventRow[]) {
  const grouped = new Map<string, EventRow[]>();
  for (const row of rows) {
    const key = row.visitId ? 'visit/'+row.visitId : 'operation/'+row.operationId;
    const group = grouped.get(key);
    if (group) group.push(row);
    else grouped.set(key,[row]);
  }
  return [...grouped.values()];
}

export function DeliveryList({owner, trip, locale, fallback}: Props) {
  const label = labels(locale);
  const [board, setBoard] = useState<Board | 'loading' | 'error' | 'legacy' | 'denied'>('loading');
  const [version, setVersion] = useState(0);
  const [editor, setEditor] = useState<Editor>();
  const [history, setHistory] = useState<EventRow[] | 'loading' | 'error'>('loading');
  const [sort, setSort] = useState<Stop[]>();
  const [missing, setMissing] = useState(false);
  const [selected, setSelected] = useState<string[]>([]);
  const [others, setOthers] = useState<Companions | 'loading' | 'unavailable'>();
  const [reason, setReason] = useState('');
  const [address, setAddress] = useState(empty);
  const [outcome, setOutcome] = useState<Outcome>();
  const [state, setState] = useState<State>();
  const [saved, setSaved] = useState('');
  const active = useRef<AbortController>();
  const pending = useRef<Command>();
  const busy = useRef(false);
  const dirty = typeof board !== 'string' && !!(state || sort || selected.length || reason || Object.values(address).some(Boolean));

  useEffect(() => {
    const c = new AbortController();
    active.current = c;
    const changed = () => {
      if (currentOwner() !== owner) { c.abort(); setBoard('denied'); }
    };
    window.addEventListener('storage', changed);
    window.addEventListener('bobbuy-auth-changed', changed);
    client(owner,trip,c.signal).load().then(data => {
      if (!c.signal.aborted) setBoard(data);
    }).catch(e => {
      if (!c.signal.aborted) setBoard(e instanceof Denied ? 'denied' : e instanceof Unavailable ? 'legacy' : 'error');
    });
    return () => {
      c.abort();
      window.removeEventListener('storage', changed);
      window.removeEventListener('bobbuy-auth-changed', changed);
    };
  }, [owner,trip,version]);

  useEffect(() => {
    if (editor?.mode !== 'history') return;
    const c = new AbortController();
    client(owner,trip,c.signal).history(editor.stop.profileId).then(rows => {
      if (!c.signal.aborted) setHistory(rows);
    }).catch(e => {
      if (c.signal.aborted) return;
      if (e instanceof Denied) setBoard('denied');
      else setHistory('error');
    });
    return () => c.abort();
  }, [editor,owner,trip]);

  useEffect(() => {
    if (others !== 'loading' || editor?.mode !== 'next' || typeof board === 'string') return;
    const c = new AbortController();
    loadCompanions(owner,board,editor.stop,c.signal).then(rows => {
      if (!c.signal.aborted) setOthers(rows);
    }).catch(() => {
      if (!c.signal.aborted) setOthers('unavailable');
    });
    return () => c.abort();
  }, [others,editor,owner,board]);

  useEffect(() => {
    if (!dirty) return;
    const warn = (e: BeforeUnloadEvent) => { e.preventDefault(); e.returnValue = ''; };
    const guard = (e: MouseEvent) => {
      if (e.target instanceof Element && e.target.closest('a[href]') &&
          (busy.current || !window.confirm(label('leave')))) {
        e.preventDefault();
        e.stopPropagation();
      }
    };
    window.addEventListener('beforeunload',warn);
    document.addEventListener('click',guard,true);
    return () => {
      window.removeEventListener('beforeunload',warn);
      document.removeEventListener('click',guard,true);
    };
  }, [dirty,locale]);

  function reset() {
    setOthers(undefined); setEditor(undefined); setSelected([]); setReason(''); setAddress(empty); setSort(undefined);
    setOutcome(undefined); setState(undefined); setHistory('loading');
  }
  function refresh() {
    reset();
    setBoard('loading');
    setVersion(n => n+1);
  }
  function close() {
    if (!busy.current && !pending.current && (!dirty || window.confirm(label('leave')))) reset();
  }
  async function run(command?: Command) {
    const c = active.current;
    const cmd = pending.current ?? command;
    if (!c || !cmd || busy.current || (pending.current && command)) return;
    const lookup = !!pending.current;
    busy.current = true;
    setSaved('');
    setState('saving');
    try {
      if (!lookup && !navigator.onLine) throw new Unsaved();
      const api = client(owner,trip,c.signal);
      try {
        await api.submit(cmd,lookup);
      } catch (e) {
        if (lookup || e instanceof Denied || e instanceof Conflict || e instanceof Unsaved || e instanceof Unavailable) throw e;
        try { await api.submit(cmd,true); }
        catch (readError) {
          if (readError instanceof Denied) throw readError;
          throw new Error();
        }
      }
      if (c.signal.aborted) return;
      pending.current = undefined;
      setSaved(new Date().toLocaleTimeString(locale));
      if (cmd.kind === 'addresses') setMissing(false);
      refresh();
    } catch (e) {
      if (c.signal.aborted) return;
      if (e instanceof Denied) setBoard('denied');
      else if (!lookup && e instanceof Conflict) setState('conflict');
      else if (!lookup && e instanceof Unsaved) setState('unsaved');
      else if (!lookup && e instanceof Unavailable) setBoard('legacy');
      else { pending.current = cmd; setState('pending'); }
    } finally { busy.current = false; }
  }

  if (board === 'legacy') return <>{fallback}</>;
  if (typeof board === 'string') return <div role="status">{label(board)} {board === 'error' &&
    <Button onClick={refresh}>{label('refresh')}</Button>}</div>;

  const locked = !!state && state !== 'unsaved';
  const notice = state && <div className="delivery-notice" role="status">{label(state)}{' '}
    {state === 'pending' && <Button onClick={() => run()}>{label('lookup')}</Button>}
    {state === 'conflict' && <Button onClick={refresh}>{label('refresh')}</Button>}
  </div>;
  const ready = board.stops.filter(s => !s.missing);
  const absent = board.stops.filter(s => s.missing);
  const shown = sort ?? (missing ? absent : board.stops);
  const name = (s: Stop) => {
    const order = board.orders.get(s.orderId)!.order;
    const names = [order.merchantCustomerAlias?.trim(), s.address?.contactName?.trim()].filter(Boolean);
    return [...new Set(names), label('order')+' '+(board.stops.indexOf(s)+1)].join(' · ');
  };
  // History contains references only. Keep their positions stable across retries and visits in this drawer.
  const events = Array.isArray(history) ? history : [];
  const tripKeys = [...new Set(events.map(row => row.tripId))];
  const orderKeys = [...new Set(events.map(row => row.orderId))];
  const actorKeys = [...new Set(events.map(row => row.actorId))];
  const stop = editor?.stop;
  const related = stop ? board.stops.filter(s => s === stop || sameDestination(s,stop)) : [];
  const local = related.flatMap(s => s.packages.filter(p => selected.includes(p.portion.token.allocationId))
    .map(p => ({token:p.portion.token, attempt:p.attempt, supplementId:s.supplementId ?? null})));
  const extra = Array.isArray(others) ? others.flatMap(row => row.parcels.map(p => p.unit))
    .filter(unit => selected.includes(unit.token.allocationId)) : [];
  const units = [...local,...extra];
  const parcelChoice = (source: Board, s: Stop, p: Parcel, i: number) => {
    const token = p.portion.token;
    const id = token.allocationId;
    const item = source.orders.get(s.orderId)?.order.lines.find(l => l.id === token.target.lineId);
    const enabled = p.portion.deliverable && (!p.outcome || p.outcome==='FAILED') && !!item;
    return <Checkbox key={id} checked={selected.includes(id)} disabled={locked || !enabled}
      onChange={e => {setOutcome(undefined); setSelected(e.target.checked ? [...selected,id] : selected.filter(v => v!==id));}}>
      #{i+1} {productSummary(item)} {item?.spec} {p.portion.grams ? p.portion.grams+' g' : ''}
      {p.outcome && ' · '+label(p.outcome)} {p.failure} {!enabled && !p.outcome && label('blocked')}
    </Checkbox>;
  };
  const move = (i:number, delta:number) => {
    const copy = [...sort!];
    [copy[i],copy[i+delta]] = [copy[i+delta],copy[i]];
    setSort(copy);
  };
  const addressToken = stop?.packages.find(p => p.portion.state !== 'FROZEN')?.portion.token;
  const valid = fields.slice(0,4).every(k => address[k].trim()) &&
    (!address.areaCode || /^JP-\d{5}$/.test(address.areaCode));
  const line = [address.prefecture,address.street,address.building].map(v => v.trim()).filter(Boolean).join(' ');
  return <section className="delivery-work" lang={locale}>
    <div className="delivery-actions"><h2>{label('title')}</h2>
      {board.readonly ? label('readonly') : !sort && ready.length > 1 &&
        <Button onClick={() => setSort(ready)}>{label('sort')}</Button>}
    </div>
    {saved && <div role="status">{label('saved')} {saved}</div>}
    {sort ? <div className="delivery-actions">
      <Button disabled={locked} onClick={close}>{label('cancel')}</Button>
      <Button type="primary" disabled={locked} onClick={() => run({kind:'sort',id:crypto.randomUUID(),
        body:{tripId:trip,revision:board.revision,orderIds:sort.map(s => s.orderId)}})}>{label('save')}</Button>
      {notice}
    </div> : <div className="delivery-actions">
      <Button aria-pressed={!missing} onClick={() => setMissing(false)}>{label('all')} {board.stops.length}</Button>
      <Button aria-pressed={missing} onClick={() => setMissing(true)}>{label('missing')} {absent.length}</Button>
      <span>{label('route')} {ready.length} · {label('left')} {board.remainingStops}</span>
    </div>}
    {!shown.length && <p>{label('empty')}</p>}
    {shown.map((s,i) => {
      const failed = s.packages.some(p => p.outcome === 'FAILED');
      const canFill = !s.address && !s.packages.some(p => p.attempt) && s.packages.some(p => p.portion.state !== 'FROZEN');
      return <article key={s.orderId}>
        <div><strong>{i+1}. {name(s)}</strong>
          <div>{s.window} {place(s.address)}</div>
          {s.missing && <b>{label('missing')}</b>}
          <div>{label('remaining')} {s.remaining}/{s.packages.length}
            {s.payment === 'PAID' ? ' · '+label('paid') : s.payment === 'UNPAID' ? ' · '+label('unpaid') : ''}
            {completion(s,label)}</div>
          {failed && <b>{label('FAILED')} · {s.packages.find(p => p.failure)?.failure}</b>}
        </div>
        <div className="delivery-actions">
          {sort ? <>
            <Button aria-label={label('up')+' '+name(s)} disabled={locked || !i} icon={<ArrowUpOutlined/>} onClick={() => move(i,-1)}/>
            <Button aria-label={label('down')+' '+name(s)} disabled={locked || i===sort.length-1} icon={<ArrowDownOutlined/>} onClick={() => move(i,1)}/>
          </> : <>
            <Button onClick={() => setEditor({stop:s,mode:'history'})}>{label('history')}</Button>
            {!board.readonly && canFill && <Button onClick={() => setEditor({stop:s,mode:'fill'})}>{label('fill')}</Button>}
            {!board.readonly && s.remaining>0 && <Button type="primary" onClick={() => setEditor({stop:s,mode:'next'})}>
              {label(failed ? 'retry' : 'next')}</Button>}
          </>}
        </div>
      </article>;
    })}
    {editor && stop && <Drawer width="min(100vw, 480px)" open title={label(editor.mode)} onClose={close}
      closable={false} extra={<Button disabled={locked} onClick={close}>{label('close')}</Button>} rootClassName="delivery-panel">
      <strong>{name(stop)}</strong>
      <p>{place(stop.address)}</p>
      {editor.mode === 'history' && (typeof history === 'string' ? <p>{label(history)}</p> :
        history.length ? visits(history).map(group => {
          const e = group[0];
          const trips = [...new Set(group.map(row => row.tripId))];
          return <div className="delivery-event" key={e.operationId}>
          <strong>{label(e.outcome)}</strong>
          <div>{label('actor')} {actorKeys.indexOf(e.actorId)+1} · {new Date(e.occurredAt).toLocaleString(locale)}</div>
          {trips.map(id => {
            const rows = group.filter(row => row.tripId === id);
            const numbers = [...new Set(rows.map(row => orderKeys.indexOf(row.orderId)+1))];
            return <div key={id}>{label('trip')} {tripKeys.indexOf(id)+1} · {label('order')} {numbers.join(', ')} · {label('parcels')} {rows.length}</div>;
          })}
          <div>{place(e.address)} {e.reason}</div>
        </div>}) : label('empty'))}
      {editor.mode === 'fill' && addressToken && <>
        <p>{label('once')}</p>
        {fields.map(k => <label key={k}>{label(k)}<Input disabled={locked} autoComplete="off" value={address[k]}
          maxLength={150} placeholder={k==='areaCode' ? 'JP-13101' : undefined}
          onChange={e => setAddress({...address,[k]:e.target.value})}/></label>)}
        <p>{address.contactName} · {address.prefecture} {address.city} {address.street} {address.building}</p>
        <Button type="primary" disabled={locked || !valid} onClick={() => run({kind:'addresses',id:crypto.randomUUID(),
          orderId:stop.orderId,body:{token:addressToken,address:{version:1,contactName:address.contactName.trim(),
            countryRegion:'Japan',city:address.city.trim(),addressLine:line,postalCode:address.postalCode.trim() || null,
            areaCode:address.areaCode || null}}})}>{label('confirm')}</Button>
      </>}
      {editor.mode === 'next' && <>
        {related.map(s => <div className="delivery-event" key={s.orderId}>
          <strong>{name(s)}</strong>
          {s.packages.map((p,i) => parcelChoice(board,s,p,i))}
        </div>)}
        {!stop.missing && <div className="delivery-event">
          {(!others || others === 'unavailable') && <>
            {others && <p role="status">{label(others)}</p>}
            <Button disabled={locked} onClick={() => setOthers('loading')}>{label('companions')}</Button>
          </>}
          {others === 'loading' && <span role="status">{label('loading')}</span>}
          {Array.isArray(others) && <>
            <p role="status">{label(others.length ? 'combine' : 'none')}</p>
            {others.map(({source,stop:s,parcels},i) => <div key={source.tripId+'/'+s.orderId}>
              <strong>{source.tripLabel || label('trip')} · {orderLabel(source.orders.get(s.orderId)?.order,i,label('order'))}</strong>
              <div>{s.window}</div>
              {parcels.map(({parcel,index}) => parcelChoice(source,s,parcel,index))}
            </div>)}
          </>}
        </div>}
        <p>{label('selected')} {units.length}</p>
        <div className="delivery-actions">
          {(['DELIVERED','FAILED','PICKUP'] as const).map(k => <Button key={k} aria-pressed={outcome===k}
            disabled={locked || !local.length || (k==='PICKUP' ? extra.length > 0 : stop.missing)}
            onClick={() => setOutcome(k)}>{label(k==='DELIVERED'?'delivered':k==='FAILED'?'fail':'pickup')}</Button>)}
        </div>
        {outcome==='FAILED' && <label>{label('reason')}<Input disabled={locked} maxLength={500} value={reason}
          onChange={e => setReason(e.target.value)}/></label>}
        {outcome && <Button type="primary" disabled={locked || (outcome==='FAILED' && !reason.trim())}
          onClick={() => run({kind:'attempts',id:crypto.randomUUID(),body:{tripId:trip,units,outcome,
            reason:outcome==='FAILED' ? reason.trim() : null}})}>{label('confirm')} · {units.length}</Button>}
      </>}
      {notice}
    </Drawer>}
    {!sort && <details><summary>{label('check')}</summary>{fallback}</details>}
  </section>;
}
