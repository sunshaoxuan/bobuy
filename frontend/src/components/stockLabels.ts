import type {Locale} from '../i18n';
const words={
  list:['留货清单','留貨清單','Held stock','取り置き一覧'],
  transfer:['已买，转留货','已買，轉留貨','Move to stock','購入済み・取り置き'],
  buy:['登记实购','登記實購','Record purchase','購入を記録'],
  new:['独立囤货','獨立囤貨','Buy for stock','在庫を追加'],
  existing:['用已有公用货','用已有公用貨','Use shared stock','共用在庫から選ぶ'],
  shared:['公用','公用','Shared','共用'],
  reserved:['专属','專屬','Reserved','専用'],
  assign:['调整归属','調整歸屬','Reassign','割当変更'],
  warning:['改给其他人后，原客户关联请购恢复待买。','改給其他人後，原客戶關聯請購恢復待買。','Reassignment reopens the original customer’s linked request.','変更すると元の顧客の依頼は購入待ちに戻ります。'],
  purchased:['实购时间（本地）','實購時間（本地）','Purchased (local time)','購入日時（現地）'],
  cost:['每件实付（未知留空）','每件實付（未知留空）','Cost per unit (blank if unknown)','単価（不明なら空欄）'],
  weight:['逐包称重','逐包稱重','By weight','重量別'],
  piece:['按件','按件','By unit','個数別'],
  trace:['逐件追溯','逐件追溯','Trace unit','履歴'],
  batch:['批次','批次','Batch','ロット'],
  line:['采购行','採購行','Purchase line','仕入明細'],
  planned:['拟匹配','擬匹配','To match','割当予定'],
  order:['按选择顺序分配','按選擇順序分配','Allocate in selection order','選択順に割当'],
  remaining:['未落实','未落實','Unfilled','未確保'],
  check:['请核对商品规格、单位、实购时间、数量和金额','請核對商品規格、單位、實購時間、數量和金額','Check size, unit, time, quantity and cost','規格・単位・日時・数量・金額をご確認ください'],
  same:['请选择同商品、同单位','請選擇同商品、同單位','Select the same product and unit','同じ商品と単位を選択してください'],
  ADD:['选入订单','選入訂單','Add to order','注文に追加'],
  KEEP_FOR_CUSTOMER:['移回专属','移回專屬','Return to customer stock','専用に戻す'],
  RETURN_PUBLIC:['移回公用','移回公用','Return to shared stock','共用に戻す'],
  back:['返回','返回','Back','戻る'],
  unit:['实物','實物','Unit','現物'],
  restored:['已恢复待买','已恢復待買','Request reopened','購入待ちに復帰']
};
export function stockLabels(locale:Locale) {
  const index={'zh-CN':0,'zh-TW':1,'en-US':2,'ja-JP':3}[locale];
  return (key:keyof typeof words)=>words[key][index];
}
