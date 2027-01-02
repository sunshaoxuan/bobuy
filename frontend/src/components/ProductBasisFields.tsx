import React from 'react';
import {Button,Input,Select} from 'antd';
import type {ProductBasis} from '../api';
import {useI18n} from '../i18n';
import './productBasis.css';

export function basisError(value:ProductBasis|null|undefined,currencies:Record<string,number>){
  if(!value)return '';
  const unit=value.unit.trim();
  const normalized=unit.normalize('NFKC').replace(/\s+/g,'').toLowerCase();
  if(value.mode==='PER_100G'?!['100g','100g当たり','每100克','每百克','100克','per100g'].includes(normalized)
      :/(kg|克|斤|グラム|キロ|[0-9]g|^g$)/.test(normalized))return 'basis.invalidUnit';
  const cost=String(value.referenceCost??'');
  if(!unit||unit!==value.unit||unit.length>80)return 'basis.invalidUnit';
  if(cost && (!/^\d+(\.\d+)?$/.test(cost)||Number(cost)<=0||Number(cost)>1e9||
      (cost.split('.')[1]??'').replace(/0+$/,'').length>currencies[value.currency]))return 'basis.invalidCost';
  return '';
}

type Props={value?:ProductBasis|null;onChange?:(value:ProductBasis)=>void;
  currencies:Record<string,number>;disabled?:boolean; saleUnit?:string};
export default function ProductBasisFields({value,onChange,currencies,disabled,saleUnit}:Props){
  const {t}=useI18n();
  const error=basisError(value,currencies);
  const choose=(mode:ProductBasis['mode'])=>{
    if(mode===value?.mode)return;
    onChange?.({mode,unit:mode==='PIECE'?saleUnit??'':'100g',referenceCost:null,
      revision:value?.revision??0,currency:value?.currency??'JPY'});
  };
  return <section className="product-basis" aria-label={t('basis.title')}>
    <strong>{t('basis.title')}</strong>
    <div className="basis-modes">{(['PIECE','PER_100G'] as const).map(mode=>
      <Button key={mode} disabled={disabled} aria-pressed={value?.mode===mode}
        onClick={()=>choose(mode)}>{t('basis.'+mode)}</Button>)}</div>
    {value&&<div className="basis-fields">
      <label>{t('basis.unit')}<Input maxLength={80} disabled={disabled}
        value={value.unit} onChange={e=>onChange?.({...value,unit:e.target.value,referenceCost:null})}/></label>
      <label>{t('basis.currency')}<Select aria-label={t('basis.currency')} disabled={disabled}
        options={Object.keys(currencies).map(code=>({label:code,value:code}))} value={value.currency}
        onChange={currency=>onChange?.({...value,currency,referenceCost:null})}/></label>
      <label className="basis-cost">{t('basis.cost')}<Input inputMode="decimal" disabled={disabled}
        value={value.referenceCost??''} onChange={e=>onChange?.({...value,referenceCost:e.target.value||null})}/></label>
    </div>}
    <small>{t('basis.help')}</small>
    {error&&<div role="alert">{t(error)}</div>}
  </section>;
}
