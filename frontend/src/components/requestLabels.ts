import type {Locale} from '../i18n';

const rows = {
  required:['请补充','請補充','Required','入力してください'],
  title:['请购清单','請購清單','Request list','購入依頼一覧'],
  add:['快速登记','快速登記','New request','新規登録'],
  save:['登记请购','登記請購','Save request','依頼を登録'],
  all:['全部客户','全部客戶','All customers','すべての顧客'],
  none:['无客户','無客戶','No customer','顧客指定なし'],
  customer:['客户（可选）','客戶（可選）','Customer (optional)','顧客（任意）'],
  evidence:['手录依据或原文','手錄依據或原文','Source note or original text','手入力の根拠・原文'],
  time:['原请购时间','原請購時間','Requested','依頼日時'],
  optional:['未知可留空','未知可留空','Leave blank if unknown','不明なら空欄'],
  unknown:['原请购时间未知','原請購時間未知','Original request time unknown','依頼日時不明'],
  recorded:['记录时间','記錄時間','Recorded','登録日時'],
  source:['来源与历史','來源與歷史','Source and history','出典と履歴'],
  message:['消息','訊息','Message','メッセージ'],
  order:['订单行','訂單行','Order line','注文明細'],
  manual:['手录','手錄','Manual entry','手入力'],
  reason:['原因（必填）','原因（必填）','Reason (required)','理由（必須）'],
  selected:['已选','已選','Selected','選択中'],
  select:['选择','選擇','Select','選択'],
  clear:['清除选择','清除選擇','Clear selection','選択解除'],
  confirm:['确认','確認','Confirm','確定'],
  refresh:['刷新','重新整理','Refresh','更新'],
  check:['核对并重试','核對並重試','Check and retry','確認して再試行'],
  conflict:['记录已变化，请刷新后重新核对所选件。','記錄已變化，請重新整理後核對所選件。','Requests changed. Refresh and review your selection.','変更があります。更新して選択内容をご確認ください。'],
  invalid:['未保存，请核对商品、数量、单位和输入。','未儲存，請核對商品、數量、單位和輸入。','Not saved. Check product, quantity, unit and inputs.','未保存です。商品、数量、単位と入力をご確認ください。'],
  failed:['读取失败','讀取失敗','Could not load','読み込み失敗'],
  receipt:['已保存','已儲存','Saved','保存済み'],
  op:['操作号','操作號','Operation ID','操作番号'],
  actor:['操作人','操作人','Operator','担当者'],
  PENDING:['待买','待買','Pending','購入待ち'],
  ACTIVE:['接续中','接續中','In progress','対応中'],
  CANCELLED:['已取消','已取消','Cancelled','取消済み'],
  FULFILLED:['已落实','已落實','Fulfilled','確保済み'],
  CREATE:['登记','登記','Registered','登録'],
  WITHDRAW:['移回请购','移回請購','Returned from order','注文から戻す'],
  FULFILL:['落实','落實','Fulfilled','確保'],
  RELEASE:['解除关联','解除關聯','Released','解除'],
  START:['接续','接續','Start','対応開始'],
  SHORTAGE:['缺货留单','缺貨留單','Out of stock · keep pending','欠品で購入待ちに戻す'],
  RETURN:['撤销接续','撤銷接續','Undo start','対応を取り消す'],
  CANCEL:['取消请购','取消請購','Cancel request','依頼を取り消す']
} as const;

const index = {'zh-CN':0,'zh-TW':1,'en-US':2,'ja-JP':3} as const;
export function requestLabels(locale:Locale) {
  return (key:keyof typeof rows)=>rows[key][index[locale]];
}
