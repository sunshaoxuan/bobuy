import type {Order} from '../api';
import {productSummary} from '../displayLabels';
import {useI18n} from '../i18n';
import {choiceName} from './choiceName';
import {linePrice,pricingLabels} from './draftPricing';
import {labels,type ProductChoice} from './merchantProductLookup';
import type {Content,SubmissionResult} from './multiDraftApi';

type Props={
  content:Content;catalog:Record<string,ProductChoice>;
  result?:SubmissionResult;order?:Order;
};

export default function OrderItemSummary({content,catalog,result,order}:Props){
  const {locale,t}=useI18n();
  const price=pricingLabels[locale];
  const {currency}=content;
  return <>{content.lines.map((line,i)=>{
    const item=line.productId?catalog[line.productId]:undefined;
    const weighted=line.priceMode==='PER_100G';
    const lineId=result?.lineIds[line.draftLineId];
    const snapshot=lineId!=null && order?.id===result?.orderId
      ? order?.lines?.find(row=>row.id===lineId && row.skuId===line.productId) : undefined;
    const name=productSummary(snapshot,snapshot?.names?.[locale])||choiceName(item,locale)||t('purchase.unnamed');
    let amount=linePrice(line,currency,locale);
    if(line.pricing==='DEFAULT'){
      const basis=weighted?price.weight:price.piece;
      const quote=item && !item.reason && item.currency===currency && item.unit===line.unit &&
        (!item.merchantBasis || (item.merchantBasis.unit===line.unit && item.merchantBasis.mode===(line.priceMode??'PIECE')))
        ? item.price:null;
      if(!weighted && snapshot && (snapshot.currency??order?.currency??currency)===currency &&
          Number.isFinite(snapshot.unitPrice) && snapshot.unitPrice>0){
        amount=basis+' · '+currency+' '+snapshot.unitPrice;
      }else if(quote!=null && Number.isFinite(quote) && quote>0){
        amount=basis+' · '+labels[locale].price+' '+currency+' '+quote;
      }else amount=basis+' · '+price.pending;
    }
    return <div className="md-item-summary" key={line.draftLineId}>
      <strong>{i+1}. {name}</strong>
      <div>{line.spec} × {line.quantity} {weighted?price.packages:line.unit}</div>
      <div>{amount}</div>
    </div>;
  })}</>;
}
