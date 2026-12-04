import type {Locale} from './i18n';

const copy: Record<Locale, Record<string, string>> = {
  'zh-CN': {
    disclosure: '录音只会在你点发送后上传转写。转写结果可以再改，确认后才加入请购。',
    start: '录音',
    stop: '停止',
    send: '发送转写',
    cancel: '取消录音',
    sending: '正在转写',
    unsupported: '这个浏览器不能在站内录音，可以直接打字或使用系统听写。',
    format: '当前浏览器没有可用的录音格式。',
    failed: '转写没有完成，录音还在，可以再发送一次。',
    size: '录音太长或太大，请缩短后再录。',
    permission: '没有获得麦克风权限，可以直接输入文字。'
  },
  'zh-TW': {
    disclosure: '錄音只會在你點發送後上傳轉寫。轉寫結果可以再改，確認後才加入請購。',
    start: '錄音',
    stop: '停止',
    send: '發送轉寫',
    cancel: '取消錄音',
    sending: '正在轉寫',
    unsupported: '這個瀏覽器不能在站內錄音，可以直接打字或使用系統聽寫。',
    format: '目前瀏覽器沒有可用的錄音格式。',
    failed: '轉寫沒有完成，錄音還在，可以再發送一次。',
    size: '錄音太長或太大，請縮短後再錄。',
    permission: '沒有取得麥克風權限，可以直接輸入文字。'
  },
  'en-US': {
    disclosure: 'Audio is uploaded only after you send it for transcription. You can edit the text before adding it.',
    start: 'Record',
    stop: 'Stop',
    send: 'Send for transcription',
    cancel: 'Cancel recording',
    sending: 'Transcribing',
    unsupported: 'This browser cannot record here. Type the request or use system dictation.',
    format: 'This browser has no supported recording format.',
    failed: 'Transcription did not finish. The recording is still here and can be sent again.',
    size: 'The recording is too long or too large. Record a shorter clip.',
    permission: 'Microphone access was not granted. You can type the request instead.'
  },
  'ja-JP': {
    disclosure: '音声は「送信して文字にする」を押した後だけアップロードされます。追加前に文字を直せます。',
    start: '録音',
    stop: '停止',
    send: '送信して文字にする',
    cancel: '録音を取り消す',
    sending: '文字にしています',
    unsupported: 'このブラウザでは録音できません。入力するか、システムの音声入力を使ってください。',
    format: 'このブラウザで使える録音形式がありません。',
    failed: '文字化できませんでした。録音は残っているので、もう一度送信できます。',
    size: '録音が長すぎるか大きすぎます。短く録り直してください。',
    permission: 'マイクが許可されませんでした。文字で入力できます。'
  }
};

export function voiceText(locale: Locale) {
  return copy[locale] ?? copy['zh-CN'];
}
