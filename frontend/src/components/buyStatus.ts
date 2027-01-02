import type {Locale} from '../i18n';

// Service values stay in the request. Only these captions are shown in the workspace.
const column = {'zh-CN':0,'zh-TW':1,'ja-JP':2,'en-US':3} as const;
const captions = {
  unknown:['待核实','待核實','要確認','Unconfirmed'],
  choose:['选择小票','選擇收據','レシートを選択','Choose receipts'],
  chooseOne:['选择凭证','選擇憑證','領収書を選択','Choose receipt'],
  check:['请按原始小票核对品名、数量与金额。','請依收據核對品名、數量與金額。','レシートの品名、数量、金額をご確認ください。','Check items, quantities and amounts against the receipt.'],
  fallback:['识别未完成，以下内容来自订单，请对照小票核实。','辨識未完成，以下內容來自訂單，請依收據核實。','読み取れなかったため、注文内容を表示しています。レシートと照合してください。','Receipt unreadable. Check the order details below against the original.'],
  readFailed:['图片读取失败，请重新选择','圖片讀取失敗，請重新選擇','画像を読み込めません。選び直してください。','Could not read the image. Choose it again.'],
  ocr:['图片识别','圖片辨識','画像の読み取り','Image review'],
  PENDING:['待处理','待處理','処理待ち','Pending'],
  RECOGNIZED:['已识别','已辨識','読み取り済み','Recognized'],
  REVIEWED:['已复核','已複核','確認済み','Reviewed'],
  FAILED_RECOGNITION:['未能识别','未能辨識','読み取り失敗','Not recognized'],
  FAILED_SOURCE_GOVERNANCE:['来源待核实','來源待核實','出典要確認','Check source'],
  NOT_UPLOADED:['未上传','未上傳','未登録','No image'],
  CRITICAL:['紧急','緊急','緊急','Urgent'],
  HIGH:['高','高','高','High'],
  MEDIUM:['中','中','中','Medium'],
  LOW:['低','低','低','Low'],
  PURCHASER:['采购员','採購員','仕入担当','Purchaser'],
  PROMOTER:['推广员','推廣員','販促担当','Promoter'],
  MOCK:['模拟查询','模擬查詢','模擬追跡','Simulated tracking'],
  TRACK17:['17TRACK','17TRACK','17TRACK','17TRACK'],
  IN_TRANSIT:['运输中','運送中','輸送中','In transit'],
  EXCEPTION:['运输异常','運送異常','配送トラブル','Delivery issue'],
  DELIVERED:['已送达','已送達','配達済み','Delivered'],
  simulated:['暂无实时物流信息，当前为模拟查询。','暫無即時物流資訊，目前為模擬查詢。','現在は模擬追跡です。実際の配送情報は取得できません。','Live tracking unavailable. Showing simulated tracking.'],
  arrived:['已送达，已发出结算提醒','已送達，已發出結算提醒','配達完了、精算通知済み','Delivered. Settlement reminder sent.']
} as const;

const shared: Record<string,string> = {
  READY_FOR_REVIEW:'auditEntry.READY_FOR_REVIEW',RECONCILED:'auditEntry.RECONCILED',
  PENDING_MANUAL_REVIEW:'auditEntry.PENDING_MANUAL_REVIEW',PENDING_REVIEW:'procurement.receipt_pending_review_hint',
  DOMESTIC:'procurement.channel_domestic', INTERNATIONAL:'procurement.channel_international',
  CASH:'procurement.payment_method_cash', BANK_TRANSFER:'procurement.payment_method_transfer',
  OTHER:'procurement.payment_method_other',ALIPAY:'enum.payment_method.ALIPAY',WECHAT:'enum.payment_method.WECHAT'
};
export function buyDisplay(locale:Locale,t:(key:string)=>string){
  const label=(key:keyof typeof captions)=>captions[key][column[locale]];
  function status(code?:string) {
    if (!code) return label('unknown');
    if (Object.prototype.hasOwnProperty.call(shared,code)) return t(shared[code]);
    if (/^[A-Z][A-Z0-9_]*$/.test(code) && Object.prototype.hasOwnProperty.call(captions,code)) return label(code as keyof typeof captions);
    return label('unknown');
  }
  function translated(prefix:string,value:string) {
    const key=prefix+'.'+value;
    const text=t(key);
    return text===key ? label('unknown') : text;
  }
  function trackingNote(value?:string) {
    switch(value) {
      case '17track gateway reserved, using mock fallback': return label('simulated');
      case 'Package delivered, settlement reminder triggered': return label('arrived');
      case 'Package exception detected': return label('EXCEPTION');
      case 'Package in transit': return label('IN_TRANSIT');
      case 'Pending': return label('PENDING');
      case 'Delivered': return label('DELIVERED');
      default: return value ? status(value) : '';
    }
  }
  return {label,status,translated,trackingNote};
}
