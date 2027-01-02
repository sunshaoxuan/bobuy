import type {MerchantProfile} from '../api';

// Presentation only. The original keys continue to own every action.
export function letter(index:number):string {
  return (index>=26 ? letter(Math.floor(index/26)-1) : '')+String.fromCharCode(65+index%26);
}

type LabelProfile = Pick<MerchantProfile,'id'|'alias'> & Partial<Pick<MerchantProfile,'phone'|'accountId'>>;

export function customerLabels(profiles:readonly LabelProfile[],fallback:string,
    accounts:{customerId:number;name:string}[]=[]){
  const names=new Map<string,string>();
  const linked=new Set(profiles.map(p=>p.accountId));
  const groups=new Map<string,string[]>();
  const add=(id:string,name:string)=>{
    const keys=groups.get(name)??[];
    keys.push(id);
    groups.set(name,keys);
  };
  for(const p of profiles)add(p.id,p.alias?.trim()||fallback);
  for(const a of accounts)if(!linked.has(a.customerId))add('account:'+a.customerId,a.name?.trim()||fallback);
  const phones=new Map(profiles.map(p=>[p.id,p.phone?.replace(/\D/g,'')]));
  for(const [name,keys] of groups){
    // Keep the same profile suffix when the chooser also includes unlinked accounts.
    keys.sort((a,b)=>Number(a.startsWith('account:'))-Number(b.startsWith('account:')) ||
      (a<b?-1:a>b?1:0));
    const hints=keys.map(key=>phones.get(key)).map(n=>n&&n.length>4?'••••'+n.slice(-4):'');
    const counts=new Map<string,number>();
    for(const hint of hints)counts.set(hint,(counts.get(hint)??0)+1);
    keys.forEach((key,i)=>{
      const hint=hints[i];
      const suffix=hint && counts.get(hint)===1 ? hint : letter(i);
      names.set(key,keys.length===1?name:name+' · '+suffix);
    });
  }
  return names;
}
