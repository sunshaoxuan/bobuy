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
    accounts:{2:'B'},members:['profile'],bookable:true,categories:{a:{id:'tea',name:{}},b:{id:'tea',name:{}}},
    entries:[entry(1,1,[line]),entry(2,2,[{...line,quantity:3,specifications:{type:'green',size:'S'}}]),
      entry(3,1,[{...line,skuId:'b'},{...line,specifications:{size:'L'}},{...line,saleUnit:'kg'}]),cancelled,
      {editable:false,order:{...cancelled.order,id:5,status:'NEW',tripId:2}}]
  };
  const groups = () => tripGroups(view,[{id:'profile',profileNumber:'C1',alias:'A',phone:null,addresses:[],socials:[],accountId:1}]);
  const {people,categories} = groups();
  expect(people.size).toBe(2);
  expect(people.get('user-2')?.name).toBe('B · #2');
  expect(people.get('profile')!.orders).toHaveLength(3);
  const tea = categories.get('tea')!;
  expect([...tea.totals]).toEqual([['box',9],['kg',2]]);
  expect([...tea.items.values()].map(item => item.total)).toEqual([5,2,2,2]);
  expect([...Array.from(tea.items.values())[0].customers.values()]).toEqual([2,3]);
  view.entries[1].order.lines[0].quantity = 1;
  expect([...groups().categories.get('tea')!.items.values()][0].total).toBe(3);
});
