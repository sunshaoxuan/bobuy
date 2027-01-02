import { useEffect, useRef, useState, type ComponentType } from 'react';
import { Button, Input } from 'antd';
import type { Locale } from '../i18n';
import { available, Failure, parseYen, request, verify, yen, type Candidate, type Candidates,
  type Detail, type Draft, type Fee, type Method, type Payment, type Pending, type Preview, type Receipt, type Reversal } from './api';
import { copy } from './labels';
import './mobile.css';

export type SettlementProps = {
  merchantId: number; profileId: string; name: string; locale: Locale; statementId?: string;
  loadCandidates: (profile: string) => Promise<Candidates>;
  FeeAdjustment: ComponentType<{ locale: Locale; label: string; originalYen: number | null;
    overrideYen: number | null; onChange: (value: number | null) => void; disabled?: boolean }>;
  onRecorded: (receipt: Receipt) => void;
};

export function MobileSettlement(props: SettlementProps) {
  return <Session key={JSON.stringify([props.merchantId,props.profileId,props.statementId])} {...props}/>;
}

function Session({merchantId, profileId, name, locale, statementId, loadCandidates, FeeAdjustment, onRecorded}: SettlementProps) {
  const text = copy(locale);
  const money = (value?: number | null) => value == null ? '…' : '¥' + value.toLocaleString(locale);
  const signed = (value?: number) => value == null ? '…' : value === 0 ? text('even')
    : text(value > 0 ? 'credit' : 'debt') + ' ' + money(Math.abs(value));
  const key = 'settlement.v1.' + merchantId + '.' + profileId;
  const [rows,setRows] = useState<Candidate[]>();
  const [chosen,setChosen] = useState<string[]>([]);
  const [statement,setStatement] = useState(statementId);
  const [detail,setDetail] = useState<Detail>();
  const [review,setReview] = useState<{quote:Preview; draft:Draft}>();
  const [busy,setBusy] = useState(true);
  const [error,setError] = useState<'fail'|'stale'|'noStorage'>();
  const [pending,setPending] = useState<Pending>();
  const [retry,setRetry] = useState(false);
  const [receipt,setReceipt] = useState<Receipt>();
  const [tender,setTender] = useState('');
  const [method,setMethod] = useState<Method>('CASH');
  const [later,setLater] = useState(false);
  const [giveChange,setGiveChange] = useState(false);
  const [change,setChange] = useState('');
  const [apply,setApply] = useState('');
  const [expanded,setExpanded] = useState(false);
  const [editing,setEditing] = useState(false);
  const [service,setService] = useState<number|null>(null);
  const [freight,setFreight] = useState<Record<string,number>>({});
  const [repeat,setRepeat] = useState(false);
  const [confirm,setConfirm] = useState(false);
  const [reversing,setReversing] = useState<number>();
  const [reason,setReason] = useState('');
  const sequence = useRef(0);
  const sending = useRef(false);
  const selected = rows?.filter(r => chosen.includes(r.allocationId)) ?? [];
  const snapshot = detail?.snapshot ?? review?.quote.snapshot;
  const a = snapshot?.amounts;
  const amount = later ? 0 : parseYen(tender);
  const returned = giveChange ? parseYen(change) : 0;
  const unpaidPreview = !statement && !later && !tender && !giveChange;
  const net = later || unpaidPreview ? 0 : amount && returned != null && amount > returned ? amount-returned : null;
  const duplicate = detail?.payments.some(p => p.netYen === net);
  const problem = !statement && (!selected.length || selected.length !== chosen.length || !selected.every(available))
    ? 'select' : net == null || (apply !== '' && parseYen(apply) == null) ? 'invalid'
    : detail && net > detail.outstanding ? 'limit' : undefined;
  const balance = detail?.current.yen;
  const closing = detail ? net == null || problem ? undefined : detail.current.yen + net : a?.closing;

  function invalidate() {
    setReview(undefined);
    setEditing(false);
    setRepeat(false);
    setConfirm(false);
  }

  async function load(id = statement) {
    const run = ++sequence.current;
    setBusy(true);
    setError(undefined);
    invalidate();
    try {
      if (id) {
        const fresh = await request<Detail>(profileId + '/' + id);
        if (run !== sequence.current) return;
        verify(fresh.snapshot,merchantId,profileId);
        if (fresh.statementId !== id || !yen(fresh.outstanding) || !yen(fresh.current.version)
            || !Number.isSafeInteger(fresh.current.yen) || !Array.isArray(fresh.payments)
            || typeof fresh.carriedForward !== 'boolean') throw Error();
        setDetail(fresh);
      } else {
        const data = await loadCandidates(profileId);
        if (run !== sequence.current) return;
        if (data.profileId !== profileId || data.merchantId !== merchantId || data.currency !== 'JPY'
            || new Set(data.rows.map(r=>r.allocationId)).size !== data.rows.length) throw Error();
        if (chosen.some(value=>!data.rows.some(r=>r.allocationId===value && available(r)))) {
          setFreight({}); setService(null);
        }
        setRows(data.rows);
        setChosen(ids=>ids.filter(value=>data.rows.some(r=>r.allocationId===value && available(r))));
      }
    } catch { if (run === sequence.current) setError('fail'); }
    finally { if (run === sequence.current) setBusy(false); }
  }

  useEffect(() => {
    try {
      const stored = localStorage.getItem(key);
      if (stored) {
        const value: Pending = JSON.parse(stored);
        if (!value.operation || value.body.profile !== profileId) throw Error();
        setPending(value);
        setBusy(false);
      } else void load();
    } catch { setError('noStorage'); setBusy(false); }
    return () => { sequence.current++; };
  }, []);

  function payment(): Payment {
    return {kind:'RECEIVE',sourceId:crypto.randomUUID(),method,tenderYen:amount!,changeYen:returned!};
  }
  async function preview(nextService = service, nextFreight = freight) {
    if (busy || problem || statement) return;
    const run = ++sequence.current;
    setBusy(true);
    invalidate();
    setError(undefined);
    setEditing(false);
    try {
      const draft: Draft = { items:selected.map(({orderId,allocationId})=>({orderId,allocationId})),
        serviceOverride:nextService,freightOverrides:nextFreight,applyYen:apply ? parseYen(apply) : null,
        payment:later || unpaidPreview ? null : payment() };
      const quote = await request<Preview>(profileId + '/preview',draft);
      if (run !== sequence.current) return;
      verify(quote.snapshot,merchantId,profileId);
      const shares = quote.snapshot.shares;
      if (!quote.token || shares.length !== selected.length || !selected.every(r=>shares.some(s=>
        s.target.orderId===r.orderId && s.target.allocationId===r.allocationId && s.yen===r.finalYen))) throw Error();
      setReview({draft,quote});
    } catch { if (run === sequence.current) setError('fail'); }
    finally { if (run === sequence.current) setBusy(false); }
  }

  function clearRecovery(op: Pending) {
    const stored = localStorage.getItem(key);
    if (stored && JSON.parse(stored).operation === op.operation) localStorage.removeItem(key);
  }

  function restoreRejected(body: Pending['body']) {
    const draft = 'draft' in body ? body.draft : undefined;
    const paid = 'payment' in body ? body.payment : body.draft.payment;
    setStatement('statementId' in body ? body.statementId : undefined);
    if (paid?.kind==='REVERSAL') {
      setReversing(paid.originalLedgerId);
      setReason(paid.reason);
      invalidate();
      return;
    }
    setChosen(draft?.items.map(item => item.allocationId) ?? []);
    setService(draft?.serviceOverride ?? null);
    setFreight(draft?.freightOverrides ?? {});
    setApply(draft?.applyYen?.toString() ?? '');
    setExpanded(draft?.applyYen != null);
    setLater(!paid);
    setMethod(paid?.method ?? 'CASH');
    setTender(paid?.tenderYen.toString() ?? '');
    setGiveChange(!!paid?.changeYen);
    setChange(paid?.changeYen.toString() ?? '');
    invalidate();
  }

  async function send(op: Pending, lookup: boolean) {
    if (sending.current || op.body.profile !== profileId || !/^[a-f0-9-]{36}$/i.test(op.operation)) return;
    sending.current = true;
    const run = ++sequence.current;
    const post = 'statementId' in op.body;
    setBusy(true);
    setRetry(false);
    try {
      const path = lookup ? 'results/' + op.operation + '?payment=' + post
        : (post ? 'payments/' : 'issue/') + op.operation;
      const result = await request<Receipt>(path,lookup ? undefined : op.body);
      if (result.profile !== profileId || result.operationId !== op.operation || !result.statementId
          || ('statementId' in op.body && result.statementId !== op.body.statementId)
          || !Number.isSafeInteger(result.balance.yen)) throw Error();
      if (run !== sequence.current) return;
      clearRecovery(op);
      setPending(undefined);
      setReversing(undefined);
      setReason('');
      setReceipt(result);
      setStatement(result.statementId);
      setDetail(undefined);
      setLater(false); setTender(''); setChange(''); setGiveChange(false); setApply('');
      void load(result.statementId);
      onRecorded(result);
    } catch (err) {
      if (run !== sequence.current) return;
      if (lookup && err instanceof Failure && err.status===404 && err.code==='RESOURCE_NOT_FOUND') setRetry(true);
      if (!lookup && err instanceof Failure && [400,409].includes(err.status)) {
        restoreRejected(op.body);
        clearRecovery(op);
        setPending(undefined);
        setError(err.status===409 ? 'stale' : 'fail');
      }
    } finally {
      sending.current = false;
      if (run === sequence.current) setBusy(false);
    }
  }

  function submit(reversal?:Reversal) {
    if (busy || sending.current || pending || error) return;
    if (!reversal && (problem || unpaidPreview || editing || (duplicate && !repeat))) return;
    try {
      let op: Pending;
      if (reversal && detail && statement && reversing===reversal.originalLedgerId) {
        op = {operation:crypto.randomUUID(),body:{profile:profileId,statementId:statement,
          version:detail.current.version,payment:reversal}};
      } else if (statement && detail && confirm && detail.outstanding && !detail.carriedForward) {
        op = {operation:crypto.randomUUID(),body:{profile:profileId,statementId:statement,
          version:detail.current.version,payment:payment()}};
      } else if (review && !statement) {
        op = {operation:crypto.randomUUID(),body:{profile:profileId,draft:review.draft,token:review.quote.token}};
      } else return;
      const existing = localStorage.getItem(key);
      if (existing) { setPending(JSON.parse(existing)); return; }
      localStorage.setItem(key,JSON.stringify(op));
      setPending(op);
      void send(op,false);
    } catch { setError('noStorage'); }
  }

  const fee = (line: Fee, label: string, isService = false) =>
    <FeeAdjustment key={line.source} locale={locale} label={label} originalYen={line.originalYen}
      overrideYen={isService ? service : freight[line.source] ?? null} disabled={busy}
      onChange={value=>{
        if (isService) { setService(value); void preview(value,freight); }
        else {
          const next = {...freight};
          if (value == null) delete next[line.source]; else next[line.source]=value;
          setFreight(next); void preview(service,next);
        }
      }}/>;

  const blockedReason = (row:Candidate) => text(row.billed ? 'billed' :
    row.blockedBy ?? (row.finalYen == null || row.finalYen===0 ? 'price' : 'blocked'));
  const canPay = !statement || (detail && detail.outstanding>0 && !detail.carriedForward);
  return <section className="e-settle" aria-busy={busy}>
    <h2>{statement ? text('collect') : text('title')} · {name}</h2>
    {pending ? <div className="es-block" role="status">
      {text('pending')}
      <Button disabled={busy} onClick={()=>void send(pending,!retry)}>{text(retry?'retry':'query')}</Button>
    </div> : <>
      {receipt && <strong role="status">{text('success')} · {signed(receipt.balance.yen)}</strong>}
      {error && <div role="alert" className="es-row">{text(error)}
        {error!=='noStorage' && !statement && (service != null || Object.keys(freight).length > 0) &&
          <Button disabled={busy} onClick={()=>{setService(null);setFreight({});void load();}}>{text('clearFees')}</Button>}
        {error!=='noStorage' && <Button disabled={busy} onClick={()=>void load()}>{text('refresh')}</Button>}
      </div>}
      {busy && <div role="status">{text('loading')}</div>}
      {!statement && rows && !rows.some(available) ? <div className="es-block">
        <strong role="status">{text(rows.length && rows.every(r=>r.billed) ? 'allBilled' : 'empty')}</strong>
        {rows.some(r=>r.billed) && <span>{text('billHint')}</span>}
        {rows.map(r=><div className="es-reason" key={r.allocationId}>
          <span>{r.name}<small>{r.purchaseDate}</small></span>
          <b>{blockedReason(r)}</b>
        </div>)}
      </div> : (statement ? detail : rows) && <>
        <div className="es-metrics">
          <div>{text('total')}<b>{money(a?.total)}</b></div>
          <div>{text(statement?'balance':'previous')}<b>{signed(balance ?? a?.opening)}</b></div>
          <div>{text(statement?'remaining':'due')}<b>{money(detail?.outstanding ?? a?.due)}</b></div>
          <label>{text('paid')} (¥)
            {canPay ? <Input disabled={busy || later} inputMode="numeric" value={later?'':tender}
              placeholder={later?text('later'):undefined} onChange={e=>{invalidate();setTender(e.target.value);}}/>
              : <b>{money(detail?.received)}</b>}
          </label>
        </div>
        {closing != null && canPay && <div className="es-row"><strong>{text('left')} · {signed(closing)}</strong>
          <span>{text('net')} {money(detail ? net : a?.net)}</span></div>}
        {review && <div>{text('apply')} · {money(review.quote.snapshot.amounts.creditUsed + review.quote.snapshot.amounts.debtAdded)}</div>}
        {detail && <div className="es-block"><strong>{text('history')} · {money(detail.received)}</strong>
          {detail.payments.map((p,i)=>{
            const original = p.originalLedgerId == null ? -1 :
              detail.payments.findIndex(e=>e.ledgerId===p.originalLedgerId);
            const remainder = detail.payments.filter(e=>e.originalLedgerId===p.ledgerId)
              .reduce((value,e)=>value+e.netYen,p.netYen);
            const allowed = p.netYen>0 && Number.isSafeInteger(p.ledgerId) && yen(remainder) && remainder>0
              && ['CASH','BANK_TRANSFER','OTHER'].includes(p.method);
            return <div key={p.ledgerId ?? i} className="es-row">
              <span>{new Date(p.occurredAt).toLocaleString(locale)} · {money(p.netYen)}
                {' · '+text('paymentRow')+' '+(i+1)}
                {p.originalLedgerId != null && ' · '+text('original')+(original<0 ? '' : ' '+(original+1))}
                {p.reason && ' · '+p.reason}</span>
              {allowed && reversing==null && <Button disabled={busy || !!error} onClick={()=>{
                invalidate(); setReversing(p.ledgerId); setReason('');
              }}>{text('reverse')}</Button>}
              {allowed && reversing===p.ledgerId && <>
                <label>{text('reason')}<Input maxLength={255} disabled={busy} value={reason}
                  onChange={e=>setReason(e.target.value)}/></label>
                <Button danger disabled={busy || !!error || !reason.trim()} onClick={()=>submit({
                  kind:'REVERSAL',originalLedgerId:p.ledgerId,method:p.method,sourceId:crypto.randomUUID(),
                  tenderYen:remainder,changeYen:0,reason:reason.trim()
                })}>{text('reverseNow')} · {money(remainder)}</Button>
              </>}
            </div>;
          })}
          {reversing!=null && <Button disabled={busy} onClick={()=>setReversing(undefined)}>{text('back')}</Button>}
        </div>}
        {canPay && reversing==null && <>
          <div className="es-row" role="group" aria-label={text('method')}>
            {(['CASH','BANK_TRANSFER','OTHER'] as const).map(m=>
              <Button key={m} aria-pressed={!later && method===m} disabled={busy}
                onClick={()=>{invalidate();setMethod(m);setLater(false);setGiveChange(false);setChange('');}}>{text(m)}</Button>)}
            {!statement && <Button aria-pressed={later} disabled={busy} onClick={()=>{
              invalidate();setLater(true);setGiveChange(false);setChange('');
            }}>{text('later')}</Button>}
          </div>
          {!later && method==='CASH' && <div className="es-row">
            <Button disabled={busy} aria-pressed={!giveChange} onClick={()=>{invalidate();setGiveChange(false);}}>{text(statement?'exact':'carry')}</Button>
            <Button disabled={busy} aria-pressed={giveChange} onClick={()=>{invalidate();setGiveChange(true);}}>{text('change')}</Button>
            {giveChange && <Input aria-label={text('change')} disabled={busy} value={change} inputMode="numeric"
              onChange={e=>{invalidate();setChange(e.target.value);}}/>}
          </div>}
          {!statement && <>
            <Button disabled={busy} aria-expanded={expanded} onClick={()=>setExpanded(!expanded)}>{text('apply')}{apply && ' · ¥'+apply}</Button>
            {expanded && <Input aria-label={text('apply')} placeholder={text('auto')} value={apply} inputMode="numeric"
              disabled={busy} onChange={e=>{invalidate();setApply(e.target.value);}}/>}
            <div className="es-block">
              <strong>{text('goods')} · {selected.length}</strong>
              {rows?.map(r=><Button className="es-item" key={r.allocationId} disabled={busy || !available(r)}
                aria-pressed={chosen.includes(r.allocationId)} onClick={()=>{
                  invalidate();setEditing(false);setFreight({});setService(null);
                  setChosen(ids=>ids.includes(r.allocationId)?ids.filter(i=>i!==r.allocationId):[...ids,r.allocationId]);
                }}>
                <span>{r.name}<small>{r.purchaseDate}</small></span>
                <b>{available(r)?money(r.finalYen):blockedReason(r)}</b>
              </Button>)}
            </div>
            {review && <div className="es-block">
              <div>{text('fee')} · {money(review.quote.snapshot.service.finalYen)}</div>
              {review.quote.snapshot.freight.map((f,i)=><div key={f.source}>{text('freight')} {i+1} · {money(f.finalYen)}</div>)}
              <Button disabled={busy} aria-expanded={editing} onClick={()=>setEditing(!editing)}>{text(editing?'back':'fees')}</Button>
              {editing && <>
                {fee(review.quote.snapshot.service,text('fee'),true)}
                {review.quote.snapshot.freight.map((f,i)=>fee(f,text('freight')+' '+(i+1)))}
              </>}
            </div>}
          </>}
          {duplicate && <div className="es-block">{text('repeat')}
            <Button disabled={busy} aria-pressed={repeat} onClick={()=>setRepeat(!repeat)}>{text('done')}</Button>
          </div>}
          {!editing && <div className="es-actions">
            {problem && <small>{text(problem)}</small>}
            {review && unpaidPreview && <small>{text('choose')}</small>}
            {review || confirm ? <Button type="primary" disabled={busy || !!error || !!problem || unpaidPreview || (duplicate && !repeat)}
              onClick={()=>submit()}>{text(statement?'submit':'issue')}</Button>
              : <Button type="primary" disabled={busy || !!error || !!problem || (duplicate && !repeat)}
                onClick={()=>statement?setConfirm(true):void preview()}>{text('preview')}</Button>}
          </div>}
        </>}
      </>}
    </>}
  </section>;
}
