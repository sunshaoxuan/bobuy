import {authorizedFetch, type ProcurementDeficitItemResponse} from '../api';

export type PickupRow = Pick<ProcurementDeficitItemResponse,
  'skuId'|'itemName'|'snapshots'|'isTemporary'|'visibilityStatus'> & {
  key:string; version:string; required:number; purchased:number; remaining:number
};
export type PickupBoard = {tripId:number;legacy:boolean;writable:boolean;rows:PickupRow[]};
type Change = Pick<PickupRow,'key'|'version'|'purchased'>;

export class PickupConflict extends Error {}

export async function pickupRequest(tripId:number, change?:Change):Promise<PickupBoard> {
  const response=await authorizedFetch('/api/procurement/'+tripId+'/pickup',
    change ? {method:'PUT',body:JSON.stringify(change)} : {cache:'no-store'},
    change ? {withJsonContentType:true,includeCsrfToken:true,retryOnUnauthorized:false} : undefined);
  if(response.status===409) throw new PickupConflict();
  const {data,errorCode}=await response.json();
  if(errorCode==='INVALID_STATUS') throw new PickupConflict();
  const board:PickupBoard=data;
  if(!response.ok || errorCode || board?.tripId!==tripId || typeof board.legacy!=='boolean'
    || typeof board.writable!=='boolean' || !Array.isArray(board.rows)
    || (!board.legacy && (board.writable || board.rows.length))
    || board.rows.some(row=>!row.key || !row.version || ![row.required,row.purchased,row.remaining].every(Number.isSafeInteger)
      || row.purchased<0 || row.remaining<0 || row.remaining!==row.required-row.purchased)
    || new Set(board.rows.map(row=>row.key)).size!==board.rows.length
    || (change && board.rows.find(row=>row.key===change.key)?.purchased!==change.purchased)) throw Error();
  return board;
}
