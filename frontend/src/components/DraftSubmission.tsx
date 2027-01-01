import {Button,Input,Modal} from 'antd';
import {useEffect,useRef,useState} from 'react';
import type {ProductChoice} from './merchantProductLookup';
import {localizedContent,useI18n} from '../i18n';
import {capability,DraftError,submission,submitOrder,type Capability,type Content,type Submission,
  type SubmissionResult,type Summary} from './multiDraftApi';
import {multiLabels} from './multiDraftLabels';
import {linePrice,pricingLabels,draftOrdersChanged} from './draftPricing';
import {submissionLabels} from './submissionLabels';

type Props={
  catalog:Record<string,ProductChoice>;loading:boolean;owner:string|null;base:Summary;content:Content;reviewing:boolean;review:(open:boolean)=>void;
  reload:()=>void;complete:(result:SubmissionResult)=>void;
};

export function OrderReceipt({result,content}:{result:SubmissionResult;content:Content}) {
  const {locale}=useI18n();
  const l=submissionLabels[locale];
  return <div className="md-stack md-receipt" role="status">
    <strong>{l.order} #{result.orderId}</strong>
    <div>{result.businessId}</div>
    <div>{l.draft} · {result.draftId} · v{result.revision}</div>
    <strong>{l.mapping}</strong>
    {content.lines.map((line,i)=><div key={line.draftLineId}>
      <b>{i+1}. {line.spec} × {line.quantity} {line.priceMode==='PER_100G'?pricingLabels[locale].packages:line.unit}</b>
      <div>{line.draftLineId} → {result.lineIds[line.draftLineId]}</div>
    </div>)}
    <div>{l.next} · {result.nextActions.map(action=>action==='CONFIRM_ORDER'?l.confirm:action).join(' · ')}</div>
  </div>;
}

export default function DraftSubmission({catalog,loading,owner,base,content,reviewing,review,reload,complete}:Props) {
  const {locale,t}=useI18n();
  const l=submissionLabels[locale];
  const m=multiLabels[locale];
  const [gate,setGate]=useState<Capability>();
  const [attempt,retry]=useState(0);
  const [error,setError]=useState<DraftError>();
  const [entries,setEntries]=useState<Record<string,{text:string;reason:string}>>({});
  const [pending,setPending]=useState<Submission>();
  const [busy,setBusy]=useState(false);
  const flight=useRef(false);
  const {draftId,revision}=base;
  const linked=new Set(content.lines.flatMap(line=>line.fragmentIds));
  const unused=content.fragments.filter(f=>!linked.has(f.fragmentId));
  const reasons=Object.fromEntries(unused.map(({fragmentId:id,text})=>[id,entries[id]?.text===text?entries[id].reason:'']));
  const missing=unused.some(f=>!reasons[f.fragmentId]?.trim());
  const blocked=error?.state==='conflict'||error?.state==='forbidden';

  useEffect(()=>{
    let active=true;
    setGate(undefined);setError(undefined);
    capability(owner,base).then(value=>{
      if (active && value.draftId===draftId && value.revision===revision) setGate(value);
    }).catch(e=>{if(active)setError(e instanceof DraftError?e:new DraftError('unsaved'));});
    return ()=>{active=false;};
  },[owner,base,attempt]);

  async function submit() {
    if (loading || !gate?.allowed || gate.revision!==revision || missing || flight.current || blocked) return;
    flight.current=true;setBusy(true);setError(undefined);
    try {
      const op=pending??submission(base,content,reasons);
      setPending(op);
      const result=await submitOrder(owner,op,!!pending);
      complete(result);
      draftOrdersChanged.dispatchEvent(new CustomEvent('created',{detail:base.tripId}));
    } catch(e) {
      const failure=e instanceof DraftError?e:new DraftError('pending');
      setError(failure);
      if (failure.state!=='pending') setPending(undefined);
    } finally {flight.current=false;setBusy(false);}
  }

  function message(code?:string) {
    switch (code) {
      case 'DRAFT_BASIS_MISMATCH':return l.spec;
      case 'DRAFT_PRICING_DISABLED':return pricingLabels[locale].disabled;
      case 'DRAFT_PRICE_PENDING':return content.lines.some(row=>row.pricing==='PENDING')?pricingLabels[locale].disabled:l.price;
      case 'DRAFT_PRICE_INVALID':return l.price;
      case 'DRAFT_UNMATCHED':return m.review;
      case 'DRAFT_FRAGMENT_REQUIRED':return l.required;
      case 'DRAFT_SUBMISSION_DISABLED':case 'DRAFT_TRIP_REQUIRED':return l.closed;
      default:return error?.state==='conflict'?m.conflict:error?.state==='forbidden'?t('operation.forbidden'):
        error?.state==='pending'?l.pending:l.failed;
    }
  }
  if (loading || (gate && gate.revision!==revision)) return null;
  if (!gate && !error) return null;
  if (!reviewing && error) return <div role="alert">{blocked?message(error.code):m.failed}
    {error.state!=='forbidden' && <Button onClick={()=>blocked?reload():retry(n=>n+1)}>{blocked?l.reload:t('tripNav.retry')}</Button>}
  </div>;
  if (gate?.allowed!==true) return !gate?.reason || gate.reason==='DRAFT_SUBMISSION_DISABLED' ||
    gate.reason==='DRAFT_TRIP_REQUIRED'?null:<span>{message(gate.reason)}</span>;
  return <>
    <Button type="primary" onClick={()=>review(true)}>{l.review}</Button>
    <Modal open={reviewing} rootClassName="md-submit" title={l.review+' · v'+revision} closable={false}
      maskClosable={false} keyboard={false} footer={null}>
      <div className="md-stack">
        {content.lines.map((line,i)=><div key={line.draftLineId}>
          {i+1}. {localizedContent(catalog[line.productId!]?.name??{},locale)||line.productId} · {line.spec} × {line.quantity} {line.priceMode==='PER_100G'?pricingLabels[locale].packages:line.unit} · {linePrice(line,content.currency,locale)}
        </div>)}
        {unused.length>0 && <strong>{l.unused}</strong>}
        {unused.map(({fragmentId,text})=><label key={fragmentId}>{text}
          <Input.TextArea value={reasons[fragmentId]} maxLength={500} rows={2} placeholder={l.reason}
            disabled={busy||!!pending||blocked} onChange={e=>setEntries({...entries,[fragmentId]:{text,reason:e.target.value}})}/>
        </label>)}
        {missing && <span>{l.required}</span>}
        {error && <div role="alert">{message(error.code)}</div>}
        <div className="md-bar">
          {!pending && <Button disabled={busy} onClick={()=>review(false)}>{t('common.cancel')}</Button>}
          {error?.state==='conflict' && <Button onClick={()=>{review(false);reload();}}>{l.reload}</Button>}
          {!blocked && <Button type="primary" disabled={missing} loading={busy} onClick={()=>void submit()}>
            {pending&&!busy?l.retry:l.submit}</Button>}
        </div>
      </div>
    </Modal>
  </>;
}
