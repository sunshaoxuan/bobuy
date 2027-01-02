import { productSummary } from '../displayLabels';
import type { MerchantProfile, OrderLine, TripEntry, TripView } from '../api';

type OrderCustomer = {profileId:string} | {accountId:number};
export type Person = { key:string; name:string; createAs?:OrderCustomer; orders:TripEntry[] };
type ProductGroup = { line:OrderLine; unit:string; total:number; customers:Map<Person,number> };
type CategoryGroup = { name:Record<string,string>; totals:Map<string,number>; items:Map<string,ProductGroup> };

export function tripGroups(view:TripView, profiles:MerchantProfile[]) {
  const people = new Map<string,Person>();
  const categories = new Map<string,CategoryGroup>();
  const linked = new Map<number,string>();
  for (const profile of profiles) {
    if (profile.accountId != null) linked.set(profile.accountId, profile.id);
    if (view.members.includes(profile.id)) {
      people.set(profile.id,{key:profile.id,name:profile.alias+' · '+profile.profileNumber,createAs:{profileId:profile.id},orders:[]});
    }
  }
  for (const entry of view.entries) {
    const {order} = entry;
    if (order.tripId !== view.trip.id || order.held) continue;
    const accountId = order.customerId ?? undefined;
    const displayProfileId = entry.profileId ?? (accountId != null ? linked.get(accountId) : undefined);
    const key = displayProfileId ?? (accountId != null ? 'user-'+accountId : 'order-'+order.id);
    const profile = profiles.find(p => p.id === displayProfileId);
    const account = accountId == null ? undefined : view.accounts?.[accountId];
    if (!people.has(key)) people.set(key,{
      key, orders:[],
      name:profile ? profile.alias+' · '+profile.profileNumber :
        [account || order.merchantCustomerAlias || productSummary(order.lines[0]), String(people.size+1)].filter(Boolean).join(' · ')
    });
    const person = people.get(key)!;
    // A link groups orders for display. Only membership or a real profile order
    // can take precedence over an account order, regardless of row order.
    if (entry.profileId) person.createAs = {profileId:entry.profileId};
    else if (accountId != null) person.createAs ??= {accountId};
    person.orders.push(entry);
    if (order.status === 'CANCELLED') continue;
    for (const [index,line] of order.lines.entries()) {
      const label = view.categories[line.skuId];
      const categoryId = label?.id ?? '';
      if (!categories.has(categoryId)) categories.set(categoryId,{name:label?.name ?? {},totals:new Map(),items:new Map()});
      const category = categories.get(categoryId)!;
      const unit = line.saleUnit || line.spec || '';
      const identity = JSON.stringify([line.skuId || [order.id,index],line.spec,unit,line.model,line.packaging,
        Object.entries(line.specifications ?? {}).sort(([a],[b]) => a < b ? -1 : a > b ? 1 : 0)]);
      if (!category.items.has(identity)) category.items.set(identity,{line,unit,total:0,customers:new Map()});
      const group = category.items.get(identity)!;
      group.total += line.quantity;
      group.customers.set(person,(group.customers.get(person) ?? 0)+line.quantity);
      category.totals.set(unit,(category.totals.get(unit) ?? 0)+line.quantity);
    }
  }
  return {people,categories};
}
