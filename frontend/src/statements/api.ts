import { authorizedFetch } from '../api';

// E2 provides one row per physical allocation, including explicitly blocked rows.
export type Candidate = {
  orderId: number; allocationId: string; name: string; purchaseDate: string;
  finalYen: number | null; eligible: boolean; billed?: boolean;
  blockedBy?: 'gift' | 'cancelled' | 'unassigned' | 'currency' | 'pick' | 'delivery';
};
export type Candidates = { profileId: string; merchantId: number; currency: 'JPY'; rows: Candidate[] };
export type Method = 'CASH' | 'BANK_TRANSFER' | 'OTHER';
export type Payment = { sourceId: string; kind: 'RECEIVE'; method: Method; tenderYen: number; changeYen: number };
export type Reversal = Omit<Payment,'kind'> & {kind:'REVERSAL';originalLedgerId:number;reason:string};
export type Draft = {
  items: Pick<Candidate, 'orderId'|'allocationId'>[]; serviceOverride: number | null;
  freightOverrides: Record<string, number>; applyYen: number | null; payment: Payment | null;
};
type Balance = { version: number; yen: number };
export type Fee = { source: string; originalYen: number | null; finalYen: number };
type Snapshot = {
  profileId: string; merchantId: number; currency: 'JPY'; previous: Balance;
  shares: {target: Draft['items'][number]; yen: number; name: string}[];
  service: Fee; freight: Fee[]; goodsYen: number;
  amounts: { opening: number; total: number; creditUsed: number; debtAdded: number; due: number; net: number; closing: number };
};
export type Preview = { snapshot: Snapshot; token: string };
export type Detail = { statementId: string; snapshot: Snapshot; received: number; outstanding: number;
  current: Balance; carriedForward: boolean; payments: {netYen: number; occurredAt: string; ledgerId:number; originalLedgerId:number|null;
    method:Method; kind:string; reason?:string}[] };
export type Receipt = { profile: string; operationId: string; statementId: string; balance: Balance };
export type Pending = { operation: string; body:
  { profile: string; draft: Draft; token: string } |
  { profile: string; statementId: string; version: number; payment: Payment | Reversal }
};

export const yen = (n: unknown): n is number => Number.isSafeInteger(n) && Number(n) >= 0;
export const parseYen = (s: string) => /^\d+$/.test(s) && yen(Number(s)) ? Number(s) : null;
export const available = (row: Candidate) => row.eligible === true && !!row.allocationId
  && Number.isSafeInteger(row.orderId) && row.orderId > 0 && yen(row.finalYen) && row.finalYen > 0;
export function verify(s: Snapshot, merchant: number, profile: string) {
  const a = s.amounts;
  if (s.profileId !== profile || s.merchantId !== merchant || s.currency !== 'JPY'
      || !yen(s.previous.version) || s.previous.yen !== a.opening || !Number.isSafeInteger(a.opening)
      || !Number.isSafeInteger(a.closing) || ![a.total,a.due,a.net,a.creditUsed,a.debtAdded,s.goodsYen].every(yen)
      || !s.shares.length || !s.shares.every(r => yen(r.yen) && r.yen > 0)
      || ![s.service,...s.freight].every(f => f.source && yen(f.finalYen))
      || s.shares.reduce((n,r) => n+r.yen,0) !== s.goodsYen
      || s.freight.reduce((n,f) => n+f.finalYen,s.goodsYen+s.service.finalYen) !== a.total
      || a.total+a.debtAdded-a.creditUsed !== a.due || a.opening+a.net-a.total !== a.closing) throw Error('evidence');
}

export class Failure extends Error {
  constructor(public status: number, public code?: string) { super(code); }
}
export async function request<T>(path: string, body?: unknown): Promise<T> {
  const response = await authorizedFetch('/api/merchant/statements/' + path,
    body ? {method:'POST',body:JSON.stringify(body)} : {cache:'no-store'},
    {withJsonContentType:!!body,includeCsrfToken:!!body});
  const result = await response.json();
  if (!response.ok) throw new Failure(response.status,result.code ?? result.errorCode);
  if (result.status !== 'success' || !result.data) throw Error('response');
  return result.data;
}
