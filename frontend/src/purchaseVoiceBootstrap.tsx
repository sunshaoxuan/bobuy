import PurchaseRequestRecorder from './components/PurchaseRequestRecorder';

const target = window as Window & {__bobuyPurchaseVoice?: typeof PurchaseRequestRecorder};
target.__bobuyPurchaseVoice = PurchaseRequestRecorder;
window.dispatchEvent(new Event('bobuy-purchase-voice'));
