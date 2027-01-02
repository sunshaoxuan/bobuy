import {Button,Input} from 'antd';
import {useState} from 'react';
import {api,storefrontApi,type Order} from '../api';
import {productSummary} from '../displayLabels';
import {useI18n} from '../i18n';
import {clientLabels} from './clientLabels';

export type OrderChoice={order:Order;customer:string;items:string;date:string};

export function RequestOrders({busy,selected,choose}:{busy:boolean;selected?:OrderChoice;choose:(o?:OrderChoice)=>void}) {
 const {locale,t}=useI18n();
 const l=clientLabels[locale];
 const [rows,setRows]=useState<OrderChoice[]>();
 const [loading,setLoading]=useState(false);
 const [failed,setFailed]=useState(false);
 const [query,setQuery]=useState('');
 async function load(){
  choose(undefined);setLoading(true);setFailed(false);
  try{
   const [orders,trips,customers]=await Promise.all([api.orders(),api.trips(),storefrontApi.customers()]);
   const names=new Map(customers.map(c=>[c.customerId,c.name]));
   const dates=new Map(trips.map(trip=>[trip.id,[trip.deliveryDate,trip.deliveryArea].filter(Boolean).join(' · ')]));
   setRows(orders.flatMap(order=>{
    if(!order.customerId||!order.tripId||!Number.isSafeInteger(order.id)||order.id<=0)return [];
    const customer=order.merchantCustomerAlias?.trim()||names.get(order.customerId)?.trim();
    const date=dates.get(order.tripId);
    const items=order.lines.flatMap(line=>{
     const name=productSummary(line,line.names?.[locale]);
     return name?[[name,line.specifications?.[locale]||line.spec,'× '+line.quantity].filter(Boolean).join(' ')]:[];
    }).join(' · ');
    return customer&&date&&items?[{order,customer,date,items}]:[];
   }));
  }catch{setFailed(true);}
  finally{setLoading(false);}
 }
 const ambiguous=(row:OrderChoice)=>rows?.some(other=>other.customer===row.customer&&other.date===row.date&&
   other.items===row.items&&other.order.customerId!==row.order.customerId);
 const filtered=rows?.filter(r=>[r.customer,r.items,r.date].join(' ').toLowerCase().includes(query.trim().toLowerCase()));
 return <>
  <Button disabled={busy} loading={loading} aria-expanded={!!rows} onClick={()=>{
   if(rows){setRows(undefined);setQuery('');choose(undefined);}else void load();
  }}>{rows?t('common.cancel'):l.order}</Button>
  {failed&&<span role="alert">{t('adminA.unknown')}</span>}
  {rows&&<>
   {!!rows.length&&<Input disabled={busy} placeholder={l.order} aria-label={l.order} value={query}
     onChange={e=>{setQuery(e.target.value);choose(undefined);}}/>}
   {!filtered?.length?<span>{t('adminA.empty')}</span>:<div className="request-order-list" role="group" aria-label={l.order}>
    {filtered.map(row=><button key={row.order.id} type="button" disabled={busy||ambiguous(row)} aria-pressed={selected===row}
      onClick={()=>choose(row)}><strong>{row.customer}</strong><span>{row.date}</span><span>{row.items}</span>{ambiguous(row)&&<span>{t('adminA.unknown')}</span>}</button>)}
   </div>}
  </>}
 </>;
}
