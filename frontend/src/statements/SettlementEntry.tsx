import { lazy, Suspense } from 'react';
import type { MerchantProfile, Order, Trip } from '../api';

export type Entry = {profile: MerchantProfile} | {order: Order; trip?: Trip; label?: string};
const Launch = lazy(()=>import('./SettlementHost').then(m=>({default:m.SettlementEntry})));

export default function SettlementEntry(entry:Entry) {
  if (import.meta.env.VITE_PROCUREMENT_SUMMARY !== 'true') return null;
  return <Suspense fallback={null}><Launch {...entry}/></Suspense>;
}
