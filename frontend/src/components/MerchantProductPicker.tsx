import {choiceName} from './choiceName';
import {Button, Drawer, Input, type InputRef} from 'antd';
import {useEffect, useRef, useState, type ReactNode} from 'react';
import {localizedContent, useI18n, type Locale} from '../i18n';
import {ImageLightbox} from './ImageLightbox';
import {labels, lookupProducts, type LookupScope, type ProductChoice} from './merchantProductLookup';
import './merchantProductPicker.css';
import {basisConflict,basisLabels,readDraftBasis} from './draftBasis';
import {pricingLabels} from './draftPricing';

type Snapshot = {quantityUnit?:string; id?:string|null; name:string; description?:string; unit?:string|null};
type Props = LookupScope & {
  reviewBasis?:boolean;addLabel?:string;
  rowKey:string; current:Snapshot; quantity?:number; disabled?:boolean;
  candidates?:{productId:string; name:Record<string,string>; itemNumber?:string|null}[];
  onChoose?:(choice:ProductChoice)=>void|Promise<void>;
  children?:ReactNode;
};

function describe(p:ProductChoice, locale:Locale) {
  return [p.number===choiceName(p,locale)?null:p.number,p.brand,localizedContent(p.specification ?? {},locale),p.model,p.packaging,p.unit].filter(Boolean).join(' · ');
}

function ProductInfo({p,detail=false}:{p:ProductChoice;detail?:boolean}) {
  const {locale,t} = useI18n();
  const l = labels[locale];
  const [open,setOpen] = useState(false);
  const opener = useRef<HTMLButtonElement>(null);
  const name = choiceName(p,locale) || t('purchase.unnamed');
  return <span className="mp-info">
    {detail && p.image && <><button type="button" ref={opener} onClick={()=>setOpen(true)}><img src={p.image} alt={name}/></button>
      {open && <ImageLightbox open pictures={[{id:p.id,url:p.image}]} index={0} name={name}
        onClose={()=>setOpen(false)} onIndexChange={()=>{}} returnFocus={opener}/>}</>}
    <strong>{name}</strong><span>{describe(p,locale)}</span>
    <span>{p.price == null ? p.currency : l.price+' · '+p.currency+' '+p.price}</span>
    {p.reason && <b>{l[p.reason]}</b>}
  </span>;
}

// Key each editing session by owner, row and version. Only the caller can persist the selection.
export function MerchantProductRow(props:Props) {
  return <Row key={JSON.stringify([props.rowKey,props.tripId,props.currency,props.current.id])} {...props}/>;
}

type Mode = {detail:true}|{detail:false;candidate?:string};
function Row(props:Props) {
  const {current,disabled,onChoose,candidates,children} = props;
  const {locale} = useI18n();
  const l = labels[locale];
  const [mode,setMode] = useState<Mode>();
  const opener = useRef<HTMLElement|null>(null);
  function show(next:Mode) {
    opener.current = document.activeElement as HTMLElement;
    setMode(next);
  }
  return <div className="mp-row">
    {current.id ? <Button type="text" className="mp-title" disabled={disabled} onClick={()=>show({detail:true})}>
      <span>{current.name}{current.description && <small>{current.description}</small>}</span>
    </Button> : current.name && <strong>{current.name}</strong>}
    {!current.id && onChoose && candidates?.map(c=><Button key={c.productId} disabled={disabled}
      onClick={()=>show({detail:false,candidate:c.productId})}>
      {[choiceName({id:c.productId,name:c.name},locale),c.itemNumber].filter(Boolean).join(' · ')}</Button>)}
    {onChoose && <Button disabled={disabled} type={current.id?'text':'default'} onClick={()=>show({detail:false})}>
      {current.id ? l.change : current.name ? l.link : props.addLabel??l.choose}</Button>}
    {children}
    {mode && <Picker {...props} mode={mode} close={()=>{
      setMode(undefined);
      opener.current?.focus({preventScroll:true});
    }}/>}
  </div>;
}

function Picker({addLabel,reviewBasis,current,mode,tripId,currency,quantity,onChoose,disabled,close}:Props & {mode:Mode;close:()=>void}) {
  const {locale,t} = useI18n();
  const l = labels[locale];
  const input = useRef<InputRef>(null);
  const list = useRef<HTMLDivElement>(null);
  const scrollTop = useRef(0);
  const [q,setQ] = useState(current.name);
  const [composing,setComposing] = useState(false);
  const [target,setTarget] = useState(mode.detail ? current.id! : mode.candidate);
  const [items,setItems] = useState<ProductChoice[]>([]);
  const [more,setMore] = useState(false);
  const [page,setPage] = useState(0);
  const [attempt,retry] = useState(0);
  const [loading,setLoading] = useState(true);
  const [failed,setFailed] = useState(false);
  const [original,setOriginal] = useState<ProductChoice>();
  useEffect(()=>{
    if (!current.id || mode.detail || current.unit) return;
    const controller = new AbortController();
    lookupProducts({tripId,currency},'',0,controller.signal,current.id)
      .then(result=>{if (!controller.signal.aborted) setOriginal(result.items[0]);})
      .catch(()=>{ /* Keep the snapshot and explicit unknown unit. */ });
    return ()=>controller.abort();
  },[current.id,current.unit,mode.detail,tripId,currency]);
  const oldUnit = current.unit || original?.unit;
  const [preview,setPreview] = useState<ProductChoice>();
  const [review,setReview]=useState<{source:ProductChoice;choice?:ProductChoice}>();
  useEffect(()=>{
    if(!reviewBasis || !preview)return;
    let active=true;
    readDraftBasis(preview).then(choice=>{
      if(active)setReview({source:preview,choice});
    }).catch(()=>{if(active)setReview({source:preview});});
    return ()=>{active=false;};
  },[preview,reviewBasis]);
  const currentReview=review?.source===preview?review:undefined;
  const reviewed=reviewBasis?currentReview?.choice:preview;
  const basis=reviewed?.merchantBasis;
  const conflict=reviewed && basisConflict(reviewed,currency);
  const [saving,setSaving] = useState(false);
  const [saveFailed,setSaveFailed] = useState(false);
  const [height,setHeight] = useState(window.visualViewport?.height ?? window.innerHeight);
  const [bottom,setBottom] = useState(0);
  useEffect(()=>{
    const viewport = window.visualViewport;
    function adjust() {
      setHeight(viewport?.height ?? window.innerHeight);
      setBottom(viewport ? Math.max(0,window.innerHeight-viewport.height-viewport.offsetTop) : 0);
    }
    viewport?.addEventListener('resize',adjust);
    viewport?.addEventListener('scroll',adjust);
    return ()=>{
      viewport?.removeEventListener('resize',adjust);
      viewport?.removeEventListener('scroll',adjust);
    };
  },[]);
  useEffect(()=>{
    if (composing) return;
    const controller = new AbortController();
    const {signal} = controller;
    setLoading(true);
    setFailed(false);
    const timer = window.setTimeout(()=>{
      lookupProducts({tripId,currency},target?'':q,page,signal,target).then(result=>{
        if (signal.aborted) return;
        setItems(previous=>page ? [...previous,...result.items] : result.items);
        setMore(result.hasNext);
        if (target && !mode.detail) setPreview(result.items[0]);
      }).catch(()=>{if (!signal.aborted) setFailed(true);})
        .finally(()=>{if (!signal.aborted) setLoading(false);});
    },target ? 0 : 220);
    return ()=>{controller.abort();window.clearTimeout(timer);};
  },[q,composing,page,tripId,currency,attempt,target,mode.detail]);

  function search(value:string) {
    if (q===value && !target && !composing) return;
    setQ(value);setTarget(undefined);setPage(0);setMore(false);setItems([]);setFailed(false);setLoading(true);
    if (list.current) list.current.scrollTop=0;
  }
  function back() {
    setPreview(undefined);setReview(undefined);setSaveFailed(false);
    if (target) search(q);
    requestAnimationFrame(()=>{
      if (list.current) list.current.scrollTop=scrollTop.current;
      input.current?.focus({preventScroll:true});
    });
  }
  async function confirm(p:ProductChoice,moreItems=false) {
    if (saving || disabled || !onChoose || p.reason || current.id===p.id) return;
    setSaving(true);setSaveFailed(false);
    try {
      await onChoose(p);
      if(moreItems){setSaving(false);back();}
      else close();
    }
    catch { setSaveFailed(true);setSaving(false); }
  }
  const snapshot = <div className="mp-summary"><b>{current.name}</b> {current.description || (original && describe(original,locale))}
    {quantity!=null && <div>× {quantity} {current.quantityUnit || oldUnit || (mode.detail ? '' : l.unknown)}</div>}</div>;
  const status = failed ? <div role="alert">{l.failed} <Button onClick={()=>retry(n=>n+1)}>{t('tripNav.retry')}</Button></div>
    : loading ? <div role="status">{t('browse.loading')}</div>
    : !items.length ? <p role="status">{target ? l.unavailable : l.empty}</p> : null;
  return <Drawer placement="bottom" rootClassName="mp-drawer" open height={Math.min(height*0.94,740)}
    styles={{wrapper:{bottom},body:{padding:0},header:{padding:'8px 16px'}}}
    title={mode.detail ? l.detail : l.choose} closable={false} keyboard={!saving} maskClosable={!saving}
    extra={<Button disabled={saving} onClick={close}>{l.close}</Button>} onClose={close}
    afterOpenChange={open=>{if (open) input.current?.focus({cursor:'all',preventScroll:true});}}>
    <div className="mp-panel">
      {mode.detail ? <div className="mp-scroll">{snapshot}{status}
        {items[0] && <ProductInfo p={items[0]} detail/>}</div>
      : preview ? <>
        <div className="mp-scroll">
          {current.name && <><h3>{l.before}</h3>{snapshot}</>}
          <h3>{l.after}</h3><ProductInfo p={preview} detail/>
          {reviewBasis && (!reviewed ? currentReview ? <p role="alert">{l.failed}</p> :
            <p role="status">{t('browse.loading')}</p> : <>
              <p>{basis?[basis.mode==='PER_100G'?pricingLabels[locale].weight:pricingLabels[locale].piece,basis.unit].join(' · '):basisLabels[locale].unknown}</p>
              {conflict && <p role="alert">{basisLabels[locale].conflict}</p>}
            </>)}
          {quantity!=null && <p>× {quantity} {basis?.mode==='PER_100G'?pricingLabels[locale].packages:preview.unit || l.unknown}</p>}
          {current.name && oldUnit!==preview.unit && <p>{l.check}</p>}
          {saveFailed && <p role="alert">{l.failed}</p>}
        </div>
        <div className="mp-actions mp-confirm"><Button disabled={saving} onClick={back}>{l.back}</Button>
          {addLabel && reviewed && !preview.reason && !conflict &&
            <Button disabled={disabled||saving} onClick={()=>void confirm(reviewed,true)}>{l.continueAdding}</Button>}
          {!preview.reason && reviewed && !conflict && <Button type="primary" loading={saving} disabled={disabled} onClick={()=>void confirm(reviewed)}>{l.confirm}</Button>}</div>
      </> : target ? <>{status}<Button onClick={back}>{l.back}</Button></> : <>
        {current.name && snapshot}
        <div className="mp-actions"><Input ref={input} aria-label={l.query} value={q} placeholder={l.query} maxLength={400}
          onCompositionStart={()=>setComposing(true)} onCompositionEnd={e=>{setComposing(false);search(e.currentTarget.value);}}
          onKeyDown={e=>{if(e.key==='Enter')e.preventDefault();}}
          onChange={e=>search(e.target.value)}/>
          <Button onClick={()=>{search('');input.current?.focus();}} disabled={!q}>{l.clear}</Button></div>
        <div className="mp-scroll" ref={list}>
          {items.map(p=><button type="button" key={p.id} className="mp-option" disabled={!!p.reason || p.id===current.id}
            onClick={()=>{scrollTop.current=list.current?.scrollTop ?? 0;setPreview(p);}}><ProductInfo p={p}/>{p.id===current.id && <b>{l.current}</b>}</button>)}
          {status}
          {more && !loading && !failed && <Button block onClick={()=>setPage(n=>n+1)}>{l.more}</Button>}
        </div>
      </>}
    </div>
  </Drawer>;
}

export function MerchantProductField({value,onChange,onPick,quantity,...scope}:LookupScope & {
  value?:string;onChange?:(value:string)=>void;onPick?:(p:ProductChoice)=>void;quantity?:number;
}) {
  const {locale} = useI18n();
  const [product,setProduct] = useState<ProductChoice>();
  const selected = product?.id===value ? product : undefined;
  return <MerchantProductRow {...scope} rowKey="field" quantity={quantity}
    current={selected ? {id:value,name:choiceName(selected,locale),description:describe(selected,locale),unit:selected.unit} : {name:''}}
    onChoose={p=>{setProduct(p);onChange?.(p.id);onPick?.(p);}}/>;
}
