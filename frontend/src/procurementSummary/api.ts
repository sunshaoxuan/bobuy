import {customerLabels} from '../components/merchantDisplay';
import { authorizedFetch, type MerchantProfile } from '../api';
import type { Locale } from '../i18n';

import type { Candidates } from '../statements/api';
export type { Candidates } from '../statements/api';

type Amount = number | null;
export type Settlement = {
  merchantId: number; profileId: string; name: string; locale: Locale; statementId?: string;
  loadCandidates: (profile: string) => Promise<Candidates>;
  onRecorded: (receipt: { profile: string; statementId: string }) => void;
};
export type OpenSettlement = (props: Settlement) => void;
export type Scope = { merchantId: number; tripIds: number[]; profileId: string | null };
export type Bill = {
  statementId: string; profileId: string; issuedAt: string; state: string; carriedForward: boolean;
  goods: number; fees: Amount; due: Amount; received: Amount; outstanding: Amount; creditUsed: Amount; debtAdded: Amount;
  shares: {tripId:number; orderId:number; lineId:number; allocationId:string; yen:number}[];
  payments: {ledgerId:number; occurredAt:string; netYen:number; originalLedgerId:number|null}[];
};
type Quantities = Record<'ordered'|'cancelled'|'allocated'|'picked'|'bought'|'reserved'|'shortage'|'delivered', Amount>;
export type Summary = Scope & {
  asOf: string; drafts: number;
  recordings: {currency:string; state:string; known:number; pendingLines:number}[];
  lines: {orderId:number; tripId:number|null; profileId:string|null; lineId:number|null; currency:string;
    state:string; shortage?:number|null; ordered:number; picked?:number; delivered?:number|null; unit:string|null; recorded:Amount; gift:boolean; allocated:string[]}[];
  quantities: Record<string,Quantities>;
  pendingRequests: {unit:string; orderId:number|null}[];
  storePaid: {currency:string; known:Amount; pending:number}[];
  purchases: {stockId:string; receiptId:string|null; tripId:number|null; currency:string; paid:Amount}[];
  tickets: {receiptId:string; tripId:number; currency:string; paid:Amount; personal:Amount}[];
  statements: {
    currency:'JPY'; goods:number; fees:Amount; received:Amount; outstanding:Amount;
    credit:Amount; debt:Amount; bills:Bill[]; unsettled:string[]; ordersWithoutStatement:number[];
    unbilledAllocations:string[];
  };
};

export class ReadFailure extends Error {
  constructor(readonly denied = false) { super('Summary unavailable'); }
}
async function read<T>(path:string, signal?:AbortSignal):Promise<T> {
  const response = await authorizedFetch('/api/merchant/'+path, {signal,cache:'no-store'}, {retryOnUnauthorized:false});
  if (!response.ok) throw new ReadFailure([401,403].includes(response.status));
  const payload = await response.json();
  if (payload?.status !== 'success' || payload.data == null) throw new ReadFailure();
  return payload.data;
}

export async function profileNames(signal:AbortSignal) {
  const rows = await read<MerchantProfile[]>('customer-profiles',signal);
  return customerLabels(rows);
}

export async function loadCandidates(merchant:number, profile:string, signal?:AbortSignal,
    bills:Bill[] = [], lines:Summary['lines'] = []) {
  const data = await read<Candidates>('statements/'+encodeURIComponent(profile)+'/candidates',signal);
  if (data.merchantId !== merchant || data.profileId !== profile) throw new ReadFailure(true);
  // A blocked candidate alone does not prove billing. Only trust shares in this customer's statements.
  const billed = new Map<string,number>();
  for (const bill of bills) {
    if (bill.profileId!==profile || !bill.statementId) continue;
    for (const share of bill.shares) billed.set(share.allocationId,share.orderId);
  }
  const evidence = new Map<string,Summary['lines'][number]>();
  for (const line of lines) {
    if (line.profileId!==profile || !Array.isArray(line.allocated)) continue;
    for (const id of line.allocated) evidence.set(id,line);
  }
  const ids = new Set<string>();
  if (data.currency !== 'JPY' || !Array.isArray(data.rows)) throw new ReadFailure();
  for (const row of data.rows) {
    if (!Number.isSafeInteger(row.orderId) || row.orderId <= 0 || !row.allocationId || ids.has(row.allocationId)
        || typeof row.name !== 'string' || typeof row.purchaseDate !== 'string' || typeof row.eligible !== 'boolean'
        || (row.finalYen !== null && (!Number.isSafeInteger(row.finalYen) || row.finalYen < 0))
        || (row.eligible && !row.finalYen)) throw new ReadFailure();
    ids.add(row.allocationId);
    delete row.blockedBy;
    if (billed.get(row.allocationId)===row.orderId) {
      row.billed = true;
      row.eligible = false;
      continue;
    }
    delete row.billed;
    const line = evidence.get(row.allocationId);
    if (row.eligible || !line || line.orderId!==row.orderId) continue;
    // Nonzero line totals do not identify the particular picked or delivered piece.
    if (line.gift) row.blockedBy = 'gift';
    else if (line.state==='CANCELLED') row.blockedBy = 'cancelled';
    else if (line.tripId===null) row.blockedBy = 'unassigned';
    else if (line.currency && line.currency!=='JPY') row.blockedBy = 'currency';
    else if (line.picked===0) row.blockedBy = 'pick';
    else if (line.delivered===0) row.blockedBy = 'delivery';
  }
  return data;
}

export async function loadSummary(scope:Scope, signal:AbortSignal) {
  const params = new URLSearchParams();
  if (scope.tripIds.length) params.set('tripIds',scope.tripIds.join(','));
  if (scope.profileId) params.set('profileId',scope.profileId);
  if (!params.toString()) throw new ReadFailure();
  const data = await read<Summary>('procurement/summary?'+params,signal);
  if (data.merchantId !== scope.merchantId || data.profileId !== scope.profileId ||
      !Array.isArray(data.tripIds) || data.tripIds.length !== scope.tripIds.length ||
      !scope.tripIds.every(id => data.tripIds.includes(id))) throw new ReadFailure(true);
  const s = data.statements;
  if (!s || s.currency !== 'JPY' || !data.quantities || !Number.isFinite(Date.parse(data.asOf)) ||
      ![data.lines,data.recordings,data.storePaid,data.purchases,data.tickets,data.pendingRequests,
        s.bills,s.unsettled,s.ordersWithoutStatement,s.unbilledAllocations].every(Array.isArray)) throw new ReadFailure();
  const trip = (id:number|null) => !scope.tripIds.length || (id !== null && scope.tripIds.includes(id));
  const profile = (id:string|null) => !scope.profileId || id === scope.profileId;
  if (data.lines.some(l => !trip(l.tripId) || !profile(l.profileId)) ||
      data.tickets.some(t => !trip(t.tripId) || !!scope.profileId) || data.purchases.some(p => !trip(p.tripId)) ||
      s.bills.some(b => !profile(b.profileId) || !Array.isArray(b.payments) ||
        !Array.isArray(b.shares) || b.shares.some(a => !trip(a.tripId)))) throw new ReadFailure(true);
  return data;
}
