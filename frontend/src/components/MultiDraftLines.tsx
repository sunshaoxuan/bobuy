import {choiceName} from './choiceName';
import {Button,Input,InputNumber,Modal,Select} from 'antd';
import {useEffect,useRef,useState} from 'react';
import {localizedContent,useI18n} from '../i18n';
import {MerchantProductRow} from './MerchantProductPicker';
import {lookupProducts,type ProductChoice} from './merchantProductLookup';
import type {Content,Line} from './multiDraftApi';
import {submissionLabels} from './submissionLabels';
import {pricingLabels,draftCounts} from './draftPricing';
import {basisConflict,basisLabels,readDraftBasis} from './draftBasis';
import {PricingCounts} from './PricingCounts';
import {multiLabels} from './multiDraftLabels';

type Props={
  pieceOnly?:boolean;content:Content; tripId:number|null; disabled:boolean; readonly:boolean;
  onChange:(content:Content)=>void;onCatalog:(products:Record<string,ProductChoice>)=>void;
};

// Keep source, unassigned fragments and stable identifiers intact across all input modes.
export default function MultiDraftLines({pieceOnly,content,tripId,disabled,readonly,onChange,onCatalog}:Props) {
  const {locale,t}=useI18n();
  const l=multiLabels[locale];
  const labels=submissionLabels[locale];
  const price=pricingLabels[locale];
  const previous=useRef(new Map<string,number>());
  const counts=draftCounts(content.lines);
  const [modal,holder]=Modal.useModal();
  const {lines,fragments,currency}=content;
  const scope={reviewBasis:true,tripId:tripId??undefined,currency};
  const [products,setProducts]=useState<Record<string,ProductChoice>>({});
  useEffect(()=>onCatalog(products),[products,onCatalog]);
  useEffect(()=>{
    const controller=new AbortController();
    for (const id of new Set(lines.map(row=>row.productId))) {
      if (!id || products[id]) continue;
      lookupProducts(scope,'',0,controller.signal,id).then(async ({items})=>{
        const item=items.find(p=>p.id===id);
        if (!item || controller.signal.aborted) return;
        const choice=readonly?item:await readDraftBasis(item).catch(()=>item);
        if (!controller.signal.aborted) setProducts(prev=>({...prev,[id]:choice}));
      }).catch(()=>{/* Retain the recorded spec and product id if catalog access fails. */});
    }
    return ()=>controller.abort();
  },[tripId,currency,lines.map(row=>row.productId).join('|')]);

  async function choose(p:ProductChoice,line?:Line) {
    const mode=p.merchantBasis?.mode;
    const catalogUnit=p.unit?.trim()?p.unit:undefined;
    const checkUnit=!!line?.productId && !catalogUnit;
    const manual=line?.pricing==='MANUAL' && line.unitPrice!=null;
    let unit=catalogUnit??line?.unit??'';
    if (line && (checkUnit || manual)) {
      const prompt=modal.confirm({
        title:checkUnit?labels.checkUnit:labels.manual,className:'md-submit',
        content:<div className="md-stack">
          <strong>{choiceName(p,locale)||t('purchase.unnamed')} · × {line.quantity} {mode==='PER_100G'?price.packages+' · '+price.weight:catalogUnit}</strong>
          {checkUnit && <Input aria-label={t('pricing.unit')} placeholder={t('pricing.unit')}
            defaultValue={unit} onChange={event=>{
              unit=event.target.value.trim();
              prompt.update({okButtonProps:{disabled:!unit}});
            }}/>}
          {manual && <span>{checkUnit && labels.manual} {currency} {line.unitPrice} · {line.priceMode==='PER_100G'?price.weight:price.piece}</span>}
        </div>,
        okButtonProps:{disabled:checkUnit && !unit.trim()},
        okText:manual?labels.keep:labels.confirmUnit,cancelText:t('common.cancel')
      });
      if (!await prompt) return;
    }
    setProducts(prev=>({...prev,[p.id]:p}));
    const quoted=p.price!=null && p.price>0 && p.currency===currency && !!catalogUnit;
    const next:Line={
      draftLineId:crypto.randomUUID(),fragmentIds:[],quantity:1,
      unitPrice:null,...line,productId:p.id,match:'MATCHED',unit,
      pricing:line && line.pricing!=='DEFAULT'?line.pricing:quoted?'DEFAULT':'PENDING',
      spec:localizedContent(p.specification??{},locale)||null
    };
    if(pieceOnly)next.pricing=manual?'MANUAL':'PENDING';
    if(mode)next.priceMode=mode;
    else if(line?.productId && !manual)delete next.priceMode;
    onChange({...content,lines:line?lines.map(row=>row===line?next:row):[...lines,next]});
  }

  return <>{holder}
    {fragments.length>0 && <div className="md-source"><b>{l.original}</b>
      {fragments.map(f=><div key={f.fragmentId}>{f.text}</div>)}</div>}
    <div className={lines.length?"md-bar":"md-bar md-empty"}><strong>{l.lines} · {lines.length}</strong>
      {!readonly && <MerchantProductRow {...scope} addLabel={l.add} rowKey="add" current={{name:''}} disabled={disabled} onChoose={p=>choose(p)}/>}
    </div>
    {!!(counts.giftCount||counts.pendingCount||counts.missingWeightCount) && <PricingCounts counts={counts}/>}
    {lines.map((row,index)=>{
      const weighted=row.priceMode==='PER_100G';
      const rateLabel=weighted?price.rate:l.manual;
      const quantityLabel=weighted?price.packages:t('orders.form.quantity.label');
      const item=row.productId?products[row.productId]:undefined;
      const spec=localizedContent(item?.specification??{},locale);
      const catalogUnit=item?.unit?.trim()?item.unit:undefined;
      const basis=item?.merchantBasis;
      const conflict=item && basisConflict(item,currency);
      const mismatch=item && (!row.spec?.trim() || !Object.values(item.specification??{}).includes(row.spec) ||
        (catalogUnit && row.unit!==catalogUnit) || (basis && basis.mode!==(row.priceMode??'PIECE')));
      const original=fragments.filter(f=>row.fragmentIds.includes(f.fragmentId)).map(f=>f.text).join(' · ');
      const name=item?choiceName(item,locale)||l.review:original||row.spec||l.review;
      const patch=(fields:Partial<Line>)=>onChange({...content,lines:lines.map(r=>r===row?{...row,...fields}:r)});
      async function changeBasis(mode:Line['priceMode'],fields:Partial<Line>={}){
        if(row.pricing==='MANUAL' && row.unitPrice!=null){
          const keep=await modal.confirm({className:'md-submit',title:price.check,
            content:currency+' '+row.unitPrice+' · '+(weighted?price.weight:price.piece)+' → '+(mode==='PER_100G'?price.weight:price.piece)+' · '+(fields.unit??row.unit),
            okText:price.keep,cancelText:t('common.cancel')});
          if(!keep)return;
        }
        patch({...fields,priceMode:mode});
      }
      const priceKey=JSON.stringify([row.draftLineId,row.productId,row.unit,weighted]);
      function changePricing(pricing:Line['pricing']){
        if(row.pricing==='MANUAL' && row.unitPrice!=null)previous.current.set(priceKey,row.unitPrice);
        patch({pricing,unitPrice:pricing==='MANUAL'?previous.current.get(priceKey)??null:null,
          giftReason:pricing==='GIFT'?'':undefined});
      }
      return <section className="md-line" key={row.draftLineId} aria-label={l.lines+' '+(index+1)}>
        {original && row.productId && <small>{original}</small>}
        <MerchantProductRow {...scope} current={{id:row.productId,name,quantityUnit:weighted?price.packages:undefined,description:[item?.number===name?null:item?.number,row.spec,row.unit].filter(Boolean).join(' · '),unit:row.unit}}
          rowKey={row.draftLineId} quantity={row.quantity} disabled={disabled && !readonly}
          onChoose={readonly?undefined:p=>choose(p,row)}>
          <div className="md-packages">{weighted && <span>{price.packages}</span>}
            <InputNumber aria-label={quantityLabel} disabled={disabled} min={1} max={99}
              value={row.quantity||null} onChange={v=>patch({quantity:v??0})}/>
          </div>
        </MerchantProductRow>
        {!readonly && item && !catalogUnit && row.unit.trim() && <small>{labels.inputUnit}</small>}
        {!readonly && item?.merchantBasis===null && <small>{basisLabels[locale].unknown}</small>}
        {!readonly && conflict && <strong>{basisLabels[locale].conflict}</strong>}
        {!pieceOnly && !readonly && mismatch && !conflict && <div className="md-stack">
          <span>{labels.spec}</span>
          {spec.trim() && <Button disabled={disabled}
            onClick={()=>changeBasis(basis?.mode??row.priceMode,{spec,unit:catalogUnit??row.unit})}>
            {[labels.correct,spec,catalogUnit,basis && (basis.mode==='PER_100G'?price.weight:price.piece)].filter(Boolean).join(' · ')}</Button>}
        </div>}
        {row.match!=='MATCHED' && <strong>{l.review}</strong>}
        <div className="md-fields">
          {(!row.unit || !catalogUnit) && <Input placeholder={t('pricing.unit')} aria-label={t('pricing.unit')}
            value={row.unit} disabled={disabled} onChange={e=>patch({unit:e.target.value})}/>}
          {!pieceOnly && <><Select aria-label={price.mode} disabled={disabled || !!basis} placeholder={price.mode} value={row.priceMode??(basis===null?undefined:'PIECE')}
            options={[{value:'PIECE',label:price.piece},{value:'PER_100G',label:price.weight}]}
            onChange={mode=>changeBasis(mode)}/>
          <Select aria-label={t('orders.form.unit_price.label')} disabled={disabled} value={row.pricing}
            options={[{value:'DEFAULT',label:l.auto},{value:'PENDING',label:l.pending},{value:'MANUAL',label:l.manual},{value:'GIFT',label:price.gift}]}
            onChange={changePricing}/></>}
          {!readonly && <Button type="text" disabled={disabled} onClick={()=>onChange({...content,lines:lines.filter(r=>r!==row)})}>{l.remove}</Button>}
        </div>
        {pieceOnly && weighted && <strong>{price.disabled}</strong>}
        {(pieceOnly||row.pricing==='MANUAL') && <label className="md-rate">{rateLabel}
          <InputNumber prefix={currency} aria-label={rateLabel} disabled={disabled}
            value={row.unitPrice} onChange={unitPrice=>patch({unitPrice,...(pieceOnly?{pricing:unitPrice==null?'PENDING':'MANUAL'}:{})})}/></label>}
        {row.pricing==='GIFT' && <label className="md-gift">{price.reason}
          <Input.TextArea rows={2} maxLength={500} disabled={disabled} value={row.giftReason??''}
            onChange={e=>patch({giftReason:e.target.value})}/></label>}
      </section>;
    })}
  </>;
}
