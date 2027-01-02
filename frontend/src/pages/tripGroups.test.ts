import { expect, it } from 'vitest';
import { tripGroups } from './tripGroups';
import type { OrderLine, TripView } from '../api';

it('keeps trip membership and order history while summing only active quantities per SKU, specification and unit', () => {
  const line:OrderLine = {skuId:'a',itemName:'Tea',unitPrice:10,quantity:2,saleUnit:'box',specifications:{size:'S',type:'green'}};
  const entry = (id:number,customerId:number,lines:OrderLine[]) => ({
    editable:true,order:{id,customerId,tripId:1,status:'NEW',businessId:String(id),totalAmount:0,lines}
  });
  const cancelled = entry(4,1,[line]);
  cancelled.order.status = 'CANCELLED';
  const view:TripView = {
    trip:{id:1,agentId:1,status:'PUBLISHED',deliveryArea:'A',deliveryDate:'',executionDate:''},
    accounts:{20888:'B'},members:['profile'],bookable:true,categories:{a:{id:'tea',name:{}},b:{id:'tea',name:{}}},
    entries:[entry(1,1,[line]),entry(2,20888,[{...line,quantity:3,specifications:{type:'green',size:'S'}}]),
      entry(3,1,[{...line,skuId:'b'},{...line,specifications:{size:'L'}},{...line,saleUnit:'kg'}]),cancelled,
      {editable:false,order:{...cancelled.order,id:5,status:'NEW',tripId:2}}]
  };
  const groups = () => tripGroups(view,[{id:'profile',profileNumber:'C1',alias:'A',phone:null,addresses:[],socials:[],accountId:1}]);
  const {people,categories} = groups();
  expect(people.size).toBe(2);
  expect(people.get('user-20888')?.name).toBe('B');
  expect(people.get('profile')!.orders).toHaveLength(3);
  const tea = categories.get('tea')!;
  expect([...tea.totals]).toEqual([['box',9],['kg',2]]);
  expect([...tea.items.values()].map(item => item.total)).toEqual([5,2,2,2]);
  expect([...Array.from(tea.items.values())[0].customers.values()]).toEqual([2,3]);
  view.entries[1].order.lines[0].quantity = 1;
  expect([...groups().categories.get('tea')!.items.values()][0].total).toBe(3);
});

it('separates a linked profile display key from the trip order customer in either row order', () => {
  const profile = {id:'p',profileNumber:'C1',alias:'A',phone:null,addresses:[],socials:[],accountId:7};
  const account = {editable:true,order:{id:1,customerId:7,tripId:2,status:'NEW',businessId:'account',totalAmount:0,lines:[]}};
  const direct = {editable:true,profileId:'p',order:{...account.order,id:2,businessId:'profile',customerId:null}};
  const group = (entries:TripView['entries'],members:string[] = []) => {
    const {people} = tripGroups({
      trip:{id:2,agentId:1,status:'IN_PROGRESS',deliveryArea:'A',deliveryDate:'',executionDate:''},
      entries,members,bookable:true,categories:{}
    },[profile]);
    expect(people.size).toBe(1);
    return people.get('p')!;
  };
  expect(group([account]).createAs).toEqual({accountId:7});
  expect(group([account],['p']).createAs).toEqual({profileId:'p'});
  for (const entries of [[account,direct],[direct,account]]) {
    const person = group(entries);
    expect(person.createAs).toEqual({profileId:'p'});
    expect(person.orders).toEqual(entries);
    expect(person.orders.find(e => e.order.id===1)?.profileId).toBeUndefined();
  }
});

it('distinguishes identical aliases without exposing keys, full phone or profile numbers',()=>{
  const profiles=['first','second','third'].map((id,i)=>({id,profileNumber:'C'+i,alias:'Lin',
    addresses:[],socials:[],phone:i===0?'090-5555-1234':null}));
  const {people}=tripGroups({accounts:{7:'Lin'},members:profiles.map(p=>p.id),entries:[],categories:{},bookable:true,
    trip:{id:1,agentId:1,status:'PUBLISHED',deliveryArea:'A',deliveryDate:'',executionDate:''}},profiles);
  expect([...people.values()].map(p=>p.name)).toEqual(['Lin · ••••1234','Lin · B','Lin · C']);
  for(const p of profiles)expect(people.get(p.id)?.createAs).toEqual({profileId:p.id});
});
