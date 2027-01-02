import {useEffect,useState} from 'react';
import type {OrderLine,TripView} from '../api';
import {stockRead} from './stockApi';
import type {LineScope,StockAccess,Target} from './stockOrderApi';

// UI only. The move and disposition endpoints still receive the original target.
export type DisplayScope=LineScope & {orderLine?:OrderLine;lastUnit?:boolean};
type DisplayAccess=Omit<StockAccess,'lines'> & {lines:DisplayScope[]};

const actions=new Set(['KEEP_FOR_CUSTOMER','RETURN_PUBLIC','RETURN_STORE','PUBLIC','TRANSFER','CORRECTION']);
const revision=(v:number)=>Number.isSafeInteger(v)&&v>=0;
const target=(t:Target)=>Number.isSafeInteger(t.orderId)&&Number.isSafeInteger(t.lineId)&&
  revision(t.orderRevision)&&revision(t.revision);

export function checkedAccess(data:StockAccess,owner:string,view:TripView):DisplayAccess {
  if(data.owner!==owner || data.tripId!==view.trip.id || !Array.isArray(data.entryProfiles) ||
     !Array.isArray(data.lines) || !data.entryProfiles.every(id=>view.members.includes(id)))
    throw new Error('Invalid stock access scope');
  for(const line of data.lines) {
    if(line.tripId!==data.tripId || !line.profileId || !target(line.target) || !revision(line.withdrawable) ||
       !Array.isArray(line.destinations) || !line.destinations.every(d=>d.profileId && target(d.target)) ||
       !Array.isArray(line.units) || !line.units.every(({entry,actions:allowed})=>{
         const s=entry.stock;
         return s.state==='ALLOCATED' && s.orderId===line.target.orderId && s.lineId===line.target.lineId &&
           !!s.unit.stockUnitId && revision(s.unit.revision) && !!s.allocationId && !!s.item && !!s.piece &&
           Array.isArray(allowed) && allowed.every(a=>actions.has(a));
       }))throw new Error('Invalid stock line access');
  }
  return {...data,lines:data.lines.flatMap(line=>{
    const entry=view.entries.find(({profileId,order})=>profileId===line.profileId &&
      order.tripId===data.tripId && order.id===line.target.orderId && order.orderRevision===line.target.orderRevision);
    const row=entry?.order.lines.find(row=>row.id===line.target.lineId);
    if(!entry || !row)return [];
    return [Number.isSafeInteger(row.quantity) && row.quantity>0?{...line,orderLine:row,
      lastUnit:row.quantity===1 && entry.order.lines.length===1}:line];
  })};
}

// Tie the grant to the exact trip snapshot, including the refresh following a write.
export function useStockAccess(owner:string|null,tripId:number,view?:TripView) {
  const [result,setResult]=useState<{view:TripView;owner:string;data:DisplayAccess}>();
  useEffect(()=>{
    let active=true;
    setResult(undefined);
    if(!owner || view?.trip.id!==tripId || (!view.members.length && !view.entries.length))return;
    stockRead<StockAccess>(owner,'/trips/'+tripId+'/access')
      .then(data=>{if(active)setResult({view,owner,data:checkedAccess(data,owner,view)});})
      .catch(()=>{if(active)setResult(undefined);});
    return ()=>{active=false;};
  },[view,tripId,owner]);
  return result && result.view===view && result.owner===owner && result.data.tripId===tripId?result.data:undefined;
}
