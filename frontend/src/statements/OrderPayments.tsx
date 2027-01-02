import { createContext, useContext, useEffect, useState, type ReactNode } from 'react';
import { Tag, Typography } from 'antd';
import type { Order, Trip } from '../api';
import { useUserRole } from '../context/UserRoleContext';
import { useI18n } from '../i18n';
import { loadSummary, type Summary } from '../procurementSummary/api';
import { labels, type Label } from '../procurementSummary/labels';
import { copy } from './labels';

type Scope = { data?:Summary; refresh:()=>void };
const Payments = createContext<Scope|null>(null);
export const useOrderPayments = ()=>useContext(Payments);

type Props = {trip?:Trip;orders:Order[];children:ReactNode};
export function OrderPayments({trip,orders,children}:Props) {
  if (import.meta.env.VITE_PROCUREMENT_SUMMARY!=='true' || !trip ||
      !orders.some(o=>o.tripId===trip.id && o.merchantCustomerAlias)) return <>{children}</>;
  return <Merchant trip={trip} orders={orders}>{children}</Merchant>;
}

function Merchant({trip,orders,children}:Props & {trip:Trip}) {
  const {user,isMerchant,isAuthenticated,loading}=useUserRole();
  if (!user || loading || !isAuthenticated || !isMerchant || user.id!==trip.agentId) return <>{children}</>;
  return <Batch key={user.id+'/'+trip.id} trip={trip} orders={orders}>{children}</Batch>;
}

function Batch({trip,orders,children}:Props & {trip:Trip}) {
  const [data,setData]=useState<Summary>();
  const [version,setVersion]=useState(0);
  const {agentId:merchantId,id}=trip;
  useEffect(()=>{
    const controller=new AbortController();
    setData(undefined);
    loadSummary({merchantId,tripIds:[id],profileId:null},controller.signal).then(result=>{
      if (!controller.signal.aborted) setData(result);
    }).catch(()=>{ /* An unavailable summary must never become an unpaid order. */ });
    return ()=>controller.abort();
  },[merchantId,id,orders,version]);
  return <Payments.Provider value={{data,refresh:()=>{setData(undefined);setVersion(v=>v+1);}}}>
    {children}
  </Payments.Provider>;
}

// A share describes membership, not a proportional payment. Never allocate a customer's
// receipt to an individual order or infer payment from the legacy header.
export function collection(data:Summary,id:number):Label[]|null {
  const rows=data.lines.filter(l=>l.orderId===id);
  const bills=data.statements.bills.filter(b=>b.shares.some(s=>s.orderId===id));
  if (!rows.length || rows.some(l=>!Array.isArray(l.allocated))) return ['check'];
  if (!bills.length && rows.every(l=>l.shortage==null && !l.allocated.length)) return null;
  const owner=rows[0].profileId;
  if (!owner || rows.some(l=>l.profileId!==owner) || bills.some(b=>b.profileId!==owner)) return ['check'];
  const lines=rows.filter(l=>!l.gift);
  if (!lines.length) return ['gift'];
  const covered=new Set(bills.flatMap(b=>b.shares.filter(s=>s.orderId===id).map(s=>s.allocationId)));
  const incomplete=lines.some(l=>l.shortage==null || l.allocated.length+l.shortage!==l.ordered ||
    l.allocated.some(a=>!covered.has(a) || data.statements.unbilledAllocations.includes(a)));
  if (!bills.length) return ['unbilled'];
  const states=new Set<Label>();
  if (incomplete) states.add('partialCoverage');
  for (const bill of bills) {
    if (bill.state==='CROSS_TRIP') states.add('CROSS_TRIP');
    else if (bill.carriedForward) states.add('carried');
    else if (['UNPAID','PARTIAL','SETTLED','OVERPAID'].includes(bill.state)) states.add(bill.state as Label);
    else states.add('check');
  }
  if (states.size>1 && states.delete('SETTLED')) states.add('somePaid');
  return [...states];
}

export function OrderPaymentStatus({order}:{order:Order}) {
  const {locale,t}=useI18n();
  const text=labels(locale);
  const scope=useOrderPayments();
  const states=scope && order.merchantCustomerAlias
    ? scope.data ? collection(scope.data,order.id) : ['check' as const] : null;
  return <div style={{display:'flex',justifyContent:'space-between',alignItems:'center',marginBottom:12,
    flexWrap:'wrap',gap:8}}>
    <Typography.Text type="secondary">{states ? text('bills') :
      scope ? copy(locale)('legacyPayment') : t('orders.header.payment_status')}</Typography.Text>
    <Tag color="blue" style={{maxWidth:'100%',whiteSpace:'normal',overflowWrap:'anywhere'}}>
      {states ? states.map(text).join(' · ') : scope && !order.paymentStatus
        ? text('check') : t(`enum.payment_status.${order.paymentStatus ?? 'UNPAID'}`)}
    </Tag>
  </div>;
}
