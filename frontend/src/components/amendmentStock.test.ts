import {expect,it} from 'vitest';
import type {TripView} from '../api';
import type {StockAccess} from './stockOrderApi';
import {amendmentScope} from './amendmentStock';

const row={lineId:2,productId:'milk',quantity:3,allocated:1,spec:'250 g',unit:'box',mode:'PIECE',shortage:0,purchaseRevision:4,priceCount:0};
const state={tripId:7,orderId:5,revision:3,profileId:'p',rows:[row]};
const target={orderId:5,lineId:2,orderRevision:3,revision:4};
const view={trip:{id:7},members:['p','q'],entries:[{profileId:'p',order:{id:5,tripId:7,orderRevision:3,
  lines:[{id:2,skuId:'milk',quantity:3}]}}]} as TripView;
const grant:StockAccess={owner:'1',tripId:7,entryProfiles:['p'],lines:[{tripId:7,profileId:'p',target,withdrawable:1,
  destinations:[],units:[{entry:{profileId:null,stock:{orderId:5,lineId:2,state:'ALLOCATED',allocationId:'a',
    unit:{stockUnitId:'b',revision:1},batchId:'batch',purchaseLineId:'purchase',ordinal:1,purchasedAt:'2027-01-01T00:00:00',
    item:{productId:'milk',spec:'250 g',unit:'box',currency:'JPY',mode:'PIECE'},piece:{originalCost:null}}},actions:['PUBLIC']}]}]};

it('requires current owner, trip, customer, order line and both revisions',()=>{
  expect(amendmentScope('1',state,row,view,grant)?.target).toEqual(target);
  expect(()=>amendmentScope('2',state,row,view,grant)).toThrow();
  for(const patch of [{tripId:8},{profileId:'q'},{orderId:6},{revision:2}])
    expect(amendmentScope('1',{...state,...patch},row,view,grant)).toBeUndefined();
  for(const patch of [{lineId:1},{purchaseRevision:3},{productId:'unknown'},{allocated:0}])
    expect(amendmentScope('1',state,{...row,...patch},view,grant)).toBeUndefined();
});
it('rejects missing actions, ambiguous grants and stock belonging to another customer',()=>{
  const scope=grant.lines[0],unit=scope.units[0];
  for(const lines of [[],[scope,scope],[{...scope,units:[{...unit,actions:[]}]}],
    [{...scope,units:[{...unit,entry:{...unit.entry,profileId:'q'}}]}]])
    expect(amendmentScope('1',state,row,view,{...grant,lines})).toBeUndefined();
});
