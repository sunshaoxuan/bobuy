import type {Locale} from '../i18n';

const words = {
  required:['订单','訂單','注文','Ordered'],
  purchased:['已拿','已拿','仕入済','Picked up'],
  remaining:['待购','待購','残り','Left'],
  amount:['本次拿几件','本次拿幾件','今回の数量','Qty this time'],
  all:['拿齐','拿齊','残り全部','Take all'],
  review:['登记','登記','確認','Review'],
  done:['已拿齐','已拿齊','完了','Complete'],
  confirm:['确认登记','確認登記','登録する','Confirm'],
  cancel:['取消','取消','キャンセル','Cancel'],
  check:['本次登记为已购 {n} 件','本次登記為已購 {n} 件','今回の仕入数は {n} 点です','Record {n} as purchased now'],
  impact:['将用于核票和账款核对。','將用於核票和帳款核對。','レシートと請求額の照合に使います。','Used to check receipts and balances.'],
  invalid:['请输入 1 至 {n} 的整数','請輸入 1 至 {n} 的整數','1～{n} の整数を入力してください','Enter a whole number from 1 to {n}'],
  empty:['暂无待购商品','暫無待購商品','仕入商品はありません','No items to pick up'],
  read:['本行程仅供查看','本行程僅供查看','この日程は閲覧のみです','This trip is read-only'],
  open:['按商品登记实购','按商品登記實購','商品別に仕入を登録','Record purchases by item'],
  reload:['读取最新数量','讀取最新數量','最新の数量を取得','Load latest figures'],
  uncertain:['登记结果未确认，请先读取最新数量，避免重复登记。','登記結果未確認，請先讀取最新數量，避免重複登記。','登録結果が不明です。再登録の前に最新の数量を確認してください。','Result unknown. Load the latest figures before recording again.'],
  stale:['清单已更新，请核对已拿和待购数量。','清單已更新，請核對已拿和待購數量。','リストが更新されました。仕入済と残りを確認してください。','List updated. Check the purchased and remaining quantities.'],
  checked:['已核对，继续','已核對，繼續','確認して続行','Checked, continue'],
  clear:['清除输入','清除輸入','入力を消去','Clear entry'],
  previous:['上次输入 {n} 件','上次輸入 {n} 件','前回の入力は {n} 点','Previous entry {n}'],
  saved:['已登记 {n} 件','已登記 {n} 件','{n} 点を登録しました','Recorded {n}'],
  unavailable:['数量有变，请先读取最新清单。','數量有變，請先讀取最新清單。','数量が変更されました。最新リストを取得してください。','Quantities changed. Load the latest list.']
} as const;

export function pickupLabels(locale:Locale) {
  const index = {'zh-CN':0,'zh-TW':1,'ja-JP':2,'en-US':3}[locale];
  return (key:keyof typeof words, n?:number|string)=>words[key][index].replace('{n}',String(n));
}
