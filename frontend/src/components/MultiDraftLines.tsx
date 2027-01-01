import {Button,Input,InputNumber,Modal,Select} from 'antd';
import {useEffect,useState} from 'react';
import {localizedContent,useI18n} from '../i18n';
import {MerchantProductRow} from './MerchantProductPicker';
import {lookupProducts,type ProductChoice} from './merchantProductLookup';
import type {Content,Line} from './multiDraftApi';
import {submissionLabels} from './submissionLabels';
import {multiLabels} from './multiDraftLabels';

type Props={
  content:Content; tripId:number|null; disabled:boolean; readonly:boolean;
  onChange:(content:Content)=>void;onCatalog:(products:Record<string,ProductChoice>)=>void;
};

// Keep source, unassigned fragments and stable identifiers intact across all input modes.
export default function MultiDraftLines({content,tripId,disabled,readonly,onChange,onCatalog}:Props) {
  const {locale,t}=useI18n();
  const l=multiLabels[locale];
  const labels=submissionLabels[locale];
  const [modal,holder]=Modal.useModal();
  const {lines,fragments,currency}=content;
  const scope={tripId:tripId??undefined,currency};
  const [products,setProducts]=useState<Record<string,ProductChoice>>({});
  useEffect(()=>onCatalog(products),[products,onCatalog]);
  useEffect(()=>{
    const controller=new AbortController();
    for (const id of new Set(lines.map(row=>row.productId))) {
      if (!id || products[id]) continue;
      lookupProducts(scope,'',0,controller.signal,id).then(({items})=>{
        const item=items.find(p=>p.id===id);
        if (item && !controller.signal.aborted) setProducts(prev=>({...prev,[id]:item}));
      }).catch(()=>{/* Retain the recorded spec and product id if catalog access fails. */});
    }
    return ()=>controller.abort();
  },[tripId,currency,lines.map(row=>row.productId).join('|')]);

  async function choose(p:ProductChoice,line?:Line) {
    const catalogUnit=p.unit?.trim()?p.unit:undefined;
    const checkUnit=!!line?.productId && !catalogUnit;
    const manual=line?.pricing==='MANUAL' && line.unitPrice!=null;
    let unit=catalogUnit??line?.unit??'';
    if (line && (checkUnit || manual)) {
      const prompt=modal.confirm({
        title:checkUnit?labels.checkUnit:labels.manual,className:'md-submit',
        content:<div className="md-stack">
          <strong>{localizedContent(p.name,locale)} · × {line.quantity} {catalogUnit}</strong>
          {checkUnit && <Input aria-label={t('pricing.unit')} placeholder={t('pricing.unit')}
            defaultValue={unit} onChange={event=>{
              unit=event.target.value.trim();
              prompt.update({okButtonProps:{disabled:!unit}});
            }}/>}
          {manual && <span>{checkUnit && labels.manual} {currency} {line.unitPrice}</span>}
        </div>,
        okButtonProps:{disabled:checkUnit && !unit.trim()},
        okText:manual?labels.keep:labels.confirmUnit,cancelText:t('common.cancel')
      });
      if (!await prompt) return;
    }
    setProducts(prev=>({...prev,[p.id]:p}));
    const next:Line={
      draftLineId:crypto.randomUUID(),fragmentIds:[],quantity:1,pricing:p.price==null?'PENDING':'DEFAULT',
      unitPrice:null,...line,productId:p.id,match:'MATCHED',unit,
      spec:localizedContent(p.specification??{},locale)||null
    };
    onChange({...content,lines:line?lines.map(row=>row===line?next:row):[...lines,next]});
  }

  return <>{holder}
    {fragments.length>0 && <div className="md-source"><b>{l.original}</b>
      {fragments.map(f=><div key={f.fragmentId}>{f.text}</div>)}</div>}
    <div className="md-bar"><strong>{l.lines} · {lines.length}</strong>
      {!readonly && <MerchantProductRow {...scope} rowKey="add" current={{name:''}} disabled={disabled} onChoose={p=>choose(p)}/>}
    </div>
    {lines.map((row,index)=>{
      const item=row.productId?products[row.productId]:undefined;
      const spec=localizedContent(item?.specification??{},locale);
      const catalogUnit=item?.unit?.trim()?item.unit:undefined;
      const mismatch=item && (!row.spec?.trim() || !Object.values(item.specification??{}).includes(row.spec) ||
        (catalogUnit && row.unit!==catalogUnit));
      const original=fragments.filter(f=>row.fragmentIds.includes(f.fragmentId)).map(f=>f.text).join(' · ');
      const name=item?localizedContent(item.name,locale):row.productId||original||row.spec||l.review;
      const patch=(fields:Partial<Line>)=>onChange({...content,lines:lines.map(r=>r===row?{...row,...fields}:r)});
      return <section className="md-line" key={row.draftLineId} aria-label={l.lines+' '+(index+1)}>
        {original && row.productId && <small>{original}</small>}
        <MerchantProductRow {...scope} current={{id:row.productId,name,description:[item?.number,row.spec,row.unit].filter(Boolean).join(' · '),unit:row.unit}}
          rowKey={row.draftLineId} quantity={row.quantity} disabled={disabled && !readonly}
          onChoose={readonly?undefined:p=>choose(p,row)}>
          <InputNumber aria-label={t('orders.form.quantity.label')} disabled={disabled} min={1} max={99}
            value={row.quantity||null} onChange={v=>patch({quantity:v??0})}/>
        </MerchantProductRow>
        {!readonly && item && !catalogUnit && row.unit.trim() && <small>{labels.inputUnit}</small>}
        {!readonly && mismatch && <div className="md-stack">
          <span>{labels.spec}</span>
          {spec.trim() && <Button disabled={disabled}
            onClick={()=>patch({spec,unit:catalogUnit??row.unit})}>{[labels.correct,spec,catalogUnit].filter(Boolean).join(' · ')}</Button>}
        </div>}
        {row.match!=='MATCHED' && <strong>{l.review}</strong>}
        <div className="md-fields">
          {(!row.unit || !catalogUnit) && <Input placeholder={t('pricing.unit')} aria-label={t('pricing.unit')}
            value={row.unit} disabled={disabled} onChange={e=>patch({unit:e.target.value})}/>}
          <Select aria-label={t('orders.form.unit_price.label')} disabled={disabled} value={row.pricing}
            options={[{value:'DEFAULT',label:l.auto},{value:'PENDING',label:l.pending},{value:'MANUAL',label:l.manual}]}
            onChange={pricing=>patch({pricing,unitPrice:null})}/>
          {row.pricing==='MANUAL' && <InputNumber prefix={currency} aria-label={l.manual} disabled={disabled}
            value={row.unitPrice} onChange={unitPrice=>patch({unitPrice})}/>}
          {!readonly && <Button type="text" disabled={disabled} onClick={()=>onChange({...content,lines:lines.filter(r=>r!==row)})}>{l.remove}</Button>}
        </div>
      </section>;
    })}
  </>;
}
