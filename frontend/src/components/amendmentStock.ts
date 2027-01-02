import {merchantWorkflows,tripCustomers,type TripView} from '../api';
import {currentOwner} from '../merchantOperation';
import type {Row,Snapshot} from './amendmentApi';
import {stockRead} from './stockApi';
import type {StockAccess,Target} from './stockOrderApi';
import {checkedAccess} from './useStockAccess';

export function targetLine(view:TripView,target:Target,profileId?:string) {
  const entries=view.entries.filter(e=>e.order.id===target.orderId);
  if(entries.length!==1)return;
  const {order,profileId:customer}=entries[0];
  if(!customer || (profileId && customer!==profileId) || order.tripId!==view.trip.id ||
     order.orderRevision!==target.orderRevision)return;
  return order.lines.find(l=>l.id===target.lineId);
}

export function amendmentScope(owner:string,state:Snapshot,row:Row,view:TripView,data:StockAccess) {
  const {tripId,orderId,profileId,revision}=state;
  if(view.trip.id!==tripId||!view.members.includes(profileId)||!row.allocated)return;
  const matches=checkedAccess(data,owner,view).lines.filter(s=>
    s.target.orderId===orderId && s.target.lineId===row.lineId);
  if(matches.length!==1)return;
  const scope=matches[0];
  const line=targetLine(view,scope.target,profileId);
  if(scope.profileId!==profileId || scope.target.orderRevision!==revision ||
     scope.target.revision!==row.purchaseRevision || line?.skuId!==row.productId ||
     line.quantity!==row.quantity || scope.units.length!==row.allocated ||
     !scope.units.some(u=>u.actions.length) || scope.units.some(({entry})=>
       (entry.profileId!=null && entry.profileId!==profileId) || entry.stock.item.productId!==row.productId))return;
  const destinations=scope.destinations.filter(d=>targetLine(view,d.target,d.profileId)?.skuId===row.productId);
  return {...scope,destinations};
}

export async function loadAmendmentStock(owner:string,state:Snapshot,row:Row) {
  const {tripId,profileId}=state;
  const [view,profiles,data]=await Promise.all([tripCustomers(tripId).view(),merchantWorkflows.profiles(),
    stockRead<StockAccess>(owner,'/trips/'+tripId+'/access')]);
  const scope=amendmentScope(owner,state,row,view,data);
  if(!scope || currentOwner()!==owner || !profiles.some(p=>p.id===profileId))return;
  return {view,profiles,session:{tripId,profileId,scope}};
}
