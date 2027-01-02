import {authorizedFetch} from '../api';
import type {Locale} from '../i18n';
import {validYen} from '../fees/FeeAdjustment';

export type Freight = {areaCode:string; version:number; yen:number|null};
export type Changes = Record<string,{text:string; version:number}>;
export type Draft = {changes:Changes; selected:string[]; amount:string};
export const blank = ():Draft=>({changes:{},selected:[],amount:''});
export const inputValue = (item:Freight,changes:Changes) =>
  changes[item.areaCode]?.text ?? String(item.yen ?? '');

export function edit(changes:Changes,item:Freight,text:string){
  const next={...changes};
  const {areaCode,version,yen}=item;
  if ((yen===null && text==='') || (validYen(text) && yen===Number(text))) delete next[areaCode];
  else next[areaCode]={text,version:changes[areaCode]?.version ?? version};
  return next;
}

export function batch(rows:Freight[],changes:Changes){
  const dirty=rows.filter(r=>changes[r.areaCode]);
  const conflicts=dirty.filter(r=>changes[r.areaCode].version!==r.version);
  const invalid=dirty.filter(r=>!validYen(changes[r.areaCode].text));
  const updates=invalid.length || conflicts.length || dirty.length!==Object.keys(changes).length ? [] :
    dirty.map(({areaCode,version})=>({areaCode,version,yen:Number(changes[areaCode].text)}));
  return {dirty,conflicts,invalid,updates};
}

export function validate(prefecture:string,codes:string[],data?:{prefecture:string;rows:Freight[]}){
  const expected=new Set(codes);
  if (data?.prefecture!==prefecture || !Array.isArray(data.rows) || data.rows.length!==codes.length ||
      data.rows.some(r=>!r || !expected.delete(r.areaCode) || !Number.isSafeInteger(r.version) || r.version<0 ||
       (r.version===0 ? r.yen!==null : !Number.isSafeInteger(r.yen) || r.yen===null || r.yen<0))) throw Error('fail');
  return data.rows;
}

export async function freight(prefecture:string,codes:string[],signal:AbortSignal,rows?:Freight[]){
  const url='/api/fees/freight';
  const response=rows
    ? await authorizedFetch(url,{signal,method:'PUT',body:JSON.stringify({prefecture,rows})},
        {withJsonContentType:true,includeCsrfToken:true})
    : await authorizedFetch(url+'?'+new URLSearchParams({prefecture}),{signal,cache:'no-store'});
  if(response.status===403)throw Error('denied');
  const result=await response.json();
  if(!response.ok)throw Error(result.errorCode==='INVALID_STATUS'?'stale':'fail');
  return validate(prefecture,codes,result.data);
}

const labels={
  help:['选择都道府县查看市区町村运费，市与辖区分别计价。','選擇都道府縣查看市區町村運費，市與轄區分別計價。','Choose a prefecture. Cities and wards have separate rates.','都道府県を選択してください。市と行政区は別料金です。'],
  all:['本县全选','本縣全選','Select prefecture','全域を選択'],
  unset:['未设','未設','Unset','未設定'],
  overwrite:['覆盖已有金额','覆蓋已有金額','Replace existing amounts','入力済みも上書き'],
  selected:['已选','已選','Selected','選択'],
  fill:['填入','填入','Fill','一括入力'],
  changed:['已改','已改','Changed','変更'],
  save:['保存修改','儲存修改','Save changes','変更を保存'],
  latest:['现价','現價','Latest','最新'],
  keep:['保留输入','保留輸入','Keep draft','入力を維持'],
  use:['用现价','用現價','Use latest','最新を使用'],
  check:['请核对价格变动','請核對價格變動','Review changed rates','変更された料金を確認'],
  amount:['填写统一金额','填寫統一金額','Enter an amount','一括入力する金額'],
  pick:['勾选地区后可统一填入','勾選地區後可統一填入','Select areas to fill together','地域を選択して一括入力'],
  protected:['已选金额受保护','已選金額受保護','Existing amounts protected','入力済みの金額を保護中'],
};
export const gridText=(locale:Locale)=>(key:keyof typeof labels)=>
  labels[key][{'zh-CN':0,'zh-TW':1,'en-US':2,'ja-JP':3}[locale]];
