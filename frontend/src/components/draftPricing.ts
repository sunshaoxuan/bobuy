import type {Line} from './multiDraftApi';
import type {Locale} from '../i18n';
import {multiLabels} from './multiDraftLabels';

export const pricingLabels={
  'zh-CN':{
    mode:'计价方式',piece:'按件',weight:'每 100 克',packages:'包数',rate:'百克费率',gift:'赠送',reason:'请填写赠送原因（最多 500 字）',
    weighing:'待称重',incomplete:'金额未完整',failed:'计价统计暂不可用',check:'请核对手动价。切换计价方式将保留数值，不自动换算。',
    keep:'确认沿用',disabled:'此计价方式暂不能提交。',trip:'行程录单',pending:'待价',price:'请填写正整数日元金额，最高 10 亿。'
  },
  'zh-TW':{
    mode:'計價方式',piece:'按件',weight:'每 100 克',packages:'包數',rate:'百克費率',gift:'贈送',reason:'請填寫贈送原因（最多 500 字）',
    weighing:'待稱重',incomplete:'金額未完整',failed:'計價統計暫時無法使用',check:'請核對手動價。切換計價方式會保留數值，不自動換算。',
    keep:'確認沿用',disabled:'此計價方式暫時無法提交。',trip:'行程錄單',pending:'待定價',price:'請輸入正整數日圓金額，最高 10 億。'
  },
  'en-US':{
    mode:'Pricing basis',piece:'Per item',weight:'Per 100 g',packages:'Packages',rate:'Rate per 100 g',gift:'Gift',reason:'Enter a gift reason (up to 500 characters)',
    weighing:'Awaiting weight',incomplete:'Amount incomplete',failed:'Pricing counts unavailable',check:'Check the manual price. Changing the basis keeps the number without converting it.',
    keep:'Keep this value',disabled:'This pricing basis cannot be submitted yet.',trip:'Trip draft orders',pending:'Unpriced',price:'Enter whole yen from 1 to 1,000,000,000.'
  },
  'ja-JP':{
    mode:'価格の単位',piece:'個数単価',weight:'100g 単価',packages:'パック数',rate:'100g 単価',gift:'無償提供',reason:'無償提供の理由を入力（500文字以内）',
    weighing:'計量待ち',incomplete:'金額未確定',failed:'価格集計を取得できません',check:'手動単価をご確認ください。単位を変更しても金額は自動換算されません。',
    keep:'金額を維持',disabled:'この価格設定ではまだ登録できません。',trip:'行程の登録分',pending:'価格未定',price:'1円から10億円までの整数を入力してください。'
  }
};

export type Counts={pendingCount:number;missingWeightCount:number;giftCount:number};
export type TripPricing=Counts & {tripId:number;orders:(Counts & {orderId:number})[]};

export function draftCounts(lines:Line[]):Counts {
  const totals={pendingCount:0,missingWeightCount:0,giftCount:0};
  for(const row of lines){
    if(row.pricing==='GIFT')totals.giftCount+=row.quantity;
    else if(row.pricing==='PENDING')totals.pendingCount+=row.quantity;
    else if(row.priceMode==='PER_100G')totals.missingWeightCount+=row.quantity;
  }
  return totals;
}

export function pricingIssue(lines:Line[],currency:string,locale:Locale){
  const l=pricingLabels[locale];
  for(const row of lines){
    if(row.pricing==='GIFT' && (!row.giftReason?.trim() || row.giftReason.length>500))return l.reason;
    if(row.pricing==='MANUAL' && currency==='JPY' && (row.unitPrice==null || !Number.isInteger(row.unitPrice)
      || row.unitPrice<=0 || row.unitPrice>1_000_000_000))return l.price;
  }
  return '';
}

export function linePrice(row:Line,currency:string,locale:Locale){
  const l=pricingLabels[locale];
  const basis=row.priceMode==='PER_100G'?l.weight:l.piece;
  const value=row.pricing==='GIFT'?l.gift+' · '+row.giftReason:row.pricing==='PENDING'?l.pending:
    row.pricing==='MANUAL'?currency+' '+row.unitPrice:multiLabels[locale].auto;
  return basis+' · '+value;
}

export const draftOrdersChanged=new EventTarget();
