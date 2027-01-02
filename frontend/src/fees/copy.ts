import type { Locale } from '../i18n';

const rows = {
  defaultFreight: ['全店默认运费','全店預設運費','Default delivery fees','店舗の標準配送料'],
  geoHelp: ['展开都道府县，选择市区町村查看全店默认运费。市和辖区分别设置。','展開都道府縣，選擇市區町村查看全店預設運費。市與轄區分別設定。','Open a prefecture to view default delivery fees. Cities and their wards have separate rates.','都道府県を開いて市区町村の標準配送料を確認できます。市と行政区は個別に設定します。'],
  title: ['费用约定','費用約定','Fee agreements','料金設定'],
  service: ['代购服务费','代購服務費','Service fee','代行手数料'],
  freight: ['区域运费','區域運費','Delivery fee','地域別配送料'],
  area: ['请选择配送区域','請選擇配送區域','Select the delivery area','配送地域を選択'],
  pref: ['都道府县','都道府縣','Prefecture','都道府県'],
  city: ['市区町村','市區町村','Municipality','市区町村'],
  base: ['全店默认','全店預設','Shop default','店舗の標準料金'],
  customer: ['客户约定','客戶約定','Customer rate','顧客別料金'],
  current: ['当前适用','目前適用','Current rate','適用中'],
  missing: ['待补费用','待補費用','Rate needed','料金未設定'],
  inherited: ['沿用默认','沿用預設','Use shop default','標準料金を適用'],
  reset: ['恢复默认','恢復預設','Restore default','標準に戻す'],
  edit: ['修改客户约定','修改客戶約定','Edit customer rate','顧客別料金を変更'],
  editBase: ['修改全店默认','修改全店預設','Edit shop default','店舗の標準料金を変更'],
  save: ['保存为该客户约定','儲存為該客戶約定','Save for this customer','この顧客に保存'],
  saveBase: ['保存为全店默认','儲存為全店預設','Save as shop default','店舗の標準料金として保存'],
  scope: ['影响所有沿用此默认值的客户','影響所有沿用此預設值的客戶','Applies to all customers using this default','標準料金を利用する全顧客に適用されます'],
  PER_PACKAGE: ['按件','按件','Per package','包装ごと'],
  FREE: ['免收','免收','Free','無料'],
  PERCENT: ['按比例','按比例','Percentage','定率'],
  percent: ['商品金额比例 (%)','商品金額比例 (%)','Share of goods (%)','商品金額の割合 (%)'],
  yen: ['金额 (¥)','金額 (¥)','Amount (¥)','金額 (¥)'],
  invalid: ['请输入非负整数日元','請輸入非負整數日圓','Enter whole yen, zero or more','0以上の整数を入力してください'],
  decimal: ['请输入非负比例，整数和小数各最多六位','請輸入非負比例，整數和小數各最多六位','Enter a nonnegative rate with up to six digits on each side of the decimal point','0以上で整数部と小数部が各6桁以内の割合を入力'],
  fail: ['操作失败，请刷新核对','操作失敗，請重新整理核對','Request failed. Refresh to check the rate.','処理に失敗しました。再読み込みしてください'],
  stale: ['费率已变，请刷新后核对输入','費率已變，請重新整理後核對輸入','Rate changed. Refresh and review your input.','料金が更新されました。再読み込みして入力を確認してください'],
  denied: ['无操作权限','無操作權限','Access denied','権限がありません'],
  reload: ['刷新','重新整理','Refresh','再読み込み'],
  close: ['关闭','關閉','Close','閉じる'],
  cancel: ['取消','取消','Cancel','キャンセル'],
  saved: ['已保存','已儲存','Saved','保存しました'],
  once: ['仅本次调整','僅本次調整','This bill only','今回のみ変更'],
  apply: ['应用本次金额','套用本次金額','Apply once','今回のみ適用'],
  remove: ['撤销本次调整','撤銷本次調整','Remove adjustment','今回の変更を取り消す'],
};
export function copy(locale: Locale) {
  const index = {'zh-CN':0,'zh-TW':1,'en-US':2,'ja-JP':3}[locale];
  return (key: keyof typeof rows) => rows[key][index];
}
