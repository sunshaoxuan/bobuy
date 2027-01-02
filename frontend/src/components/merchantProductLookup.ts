import {authorizedFetch,type ProductBasis} from '../api';

export type ProductChoice = {
  merchantBasis?:Pick<ProductBasis,'mode'|'unit'>|null;
  id:string; name:Record<string,string>; number?:string|null; specification?:Record<string,string>|null;
  brand?:string|null; model?:string|null; packaging?:string|null; unit?:string|null;
  currency:string; price:number|null; image?:string|null; reason?:'disabled'|'currency'|null;
};
export type LookupScope = {tripId?:number;currency?:string};
type Page = {items:ProductChoice[];total:number;hasNext:boolean};

export async function lookupProducts({tripId,currency}:LookupScope, q:string, page:number, signal:AbortSignal, productId?:string) {
  const path = tripId == null ? '/api/merchant' : '/api/merchant/trips/'+tripId+'/customers';
  const params = new URLSearchParams({q,page:String(page)});
  if (currency) params.set('currency',currency);
  if (productId) params.set('productId',productId);
  const response = await authorizedFetch(path+'/product-lookup?'+params,{signal,cache:'no-store'});
  if (!response.ok) throw new Error();
  const {data} = await response.json() as {data:Page};
  if (!Array.isArray(data?.items)) throw new Error();
  return data;
}

export const labels = {
  'zh-CN': {
    continueAdding:'确认并继续',
    choose:'搜索全目录', link:'关联已有商品', change:'更换', detail:'商品详情', current:'当前',
    query:'名称、别名、货号或规格', clear:'清空', more:'加载更多', empty:'未找到商品，请换个关键词',
    disabled:'商品已停用或未上架', currency:'币种不符', unavailable:'当前档案不可用', price:'参考售价',
    before:'原选购', after:'新选购', confirm:'确认选择', back:'返回搜索', close:'关闭', unknown:'单位待核对',
    failed:'操作失败，请重试或刷新数据', check:'请核对数量和单位，数量不自动换算'
  },
  'zh-TW': {
    continueAdding:'確認並繼續',
    choose:'搜尋全目錄', link:'關聯已有商品', change:'更換', detail:'商品詳情', current:'目前',
    query:'名稱、別名、貨號或規格', clear:'清空', more:'載入更多', empty:'找不到商品，請更換關鍵字',
    disabled:'商品已停用或未上架', currency:'幣別不符', unavailable:'目前商品資料無法使用', price:'參考售價',
    before:'原選購', after:'新選購', confirm:'確認選擇', back:'返回搜尋', close:'關閉', unknown:'單位待核對',
    failed:'操作失敗，請重試或重新整理', check:'請核對數量和單位，數量不自動換算'
  },
  'en-US': {
    continueAdding:'Add and continue',
    choose:'Search full catalog', link:'Link existing product', change:'Replace', detail:'Product details', current:'Current',
    query:'Name, alias, item number or size', clear:'Clear', more:'Load more', empty:'No products found. Try another search.',
    disabled:'Disabled or unlisted', currency:'Currency mismatch', unavailable:'Product details unavailable', price:'Reference price',
    before:'Before', after:'After', confirm:'Confirm selection', back:'Back to search', close:'Close', unknown:'Check unit',
    failed:'Could not complete. Retry or refresh the data.', check:'Check the quantity and unit. Quantities stay unchanged.'
  },
  'ja-JP': {
    continueAdding:'確定して次へ',
    choose:'全商品を検索', link:'既存商品に紐付ける', change:'変更', detail:'商品詳細', current:'選択中',
    query:'商品名・別名・商品番号・規格', clear:'クリア', more:'さらに表示', empty:'該当する商品がありません。検索語を変更してください',
    disabled:'無効または未掲載の商品', currency:'通貨が異なります', unavailable:'現在の商品情報を利用できません', price:'参考販売価格',
    before:'変更前', after:'変更後', confirm:'選択を確定', back:'検索に戻る', close:'閉じる', unknown:'単位要確認',
    failed:'再試行するか、データを更新してください', check:'数量と単位をご確認ください。数量は自動換算されません'
  }
};
