import type {MerchantProfile} from '../api';
import type {Locale} from '../i18n';

type Customer = Pick<MerchantProfile,'id'|'alias'> & Partial<Pick<MerchantProfile,'phone'|'addresses'|'socials'>>;

// Keep only the Japanese municipality, never a street, building or apartment.
export function municipality(address:string) {
  return address.trim().match(/^(?:〒?\d{3}-?\d{4}\s*)?((?:東京都|北海道|京都府|大阪府|[一-龠ぁ-んァ-ヶ]{2,3}県)?[一-龠ぁ-んァ-ヶ]{1,8}?[市区町村])/)?.[1];
}

export function customerCaption(p:Customer) {
  const digits=p.phone?.replace(/\D/g,'');
  const handle=p.socials?.find(s=>s.handle?.length>=6)?.handle;
  const hint=digits && digits.length>=7?'•••• '+digits.slice(-4):
    p.addresses?.map(municipality).find(Boolean) || (handle?'•••'+handle.slice(-2):'');
  return [p.alias.trim(),hint].filter(Boolean).join(' · ');
}

export function customerLabels(rows:Customer[]) {
  const groups=new Map<string,Customer[]>();
  for(const p of rows) {
    const alias=p.alias.trim();
    if(!groups.has(alias))groups.set(alias,[]);
    groups.get(alias)!.push(p);
  }
  const labels=new Map<string,string>();
  for(const [alias,group] of groups) {
    const names=group.map(p=>group.length===1?alias:customerCaption(p));
    const duplicates=new Set(names).size!==names.length;
    group.forEach((p,i)=>labels.set(p.id,names[i]+(duplicates?' ('+(i+1)+')':'')));
  }
  return labels;
}

export function localTime(value:string,locale:Locale) {
  // A recorded wall time has no offset. Keep its clock fields even across DST gaps.
  if(/^\d{4}-\d\d-\d\d$/.test(value) && Number.isFinite(Date.parse(value)))
    return new Date(value).toLocaleDateString(locale,{dateStyle:'medium',timeZone:'UTC'});
  const wall=/^\d{4}-\d\d-\d\dT\d\d:\d\d(?::\d\d(?:\.\d+)?)?$/.test(value);
  const date=new Date(wall?value+'Z':value);
  if(!value || !Number.isFinite(date.getTime()))return '…';
  return date.toLocaleString(locale,{dateStyle:'medium',timeStyle:'short',timeZone:wall?'UTC':undefined});
}
