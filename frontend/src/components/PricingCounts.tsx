import {useI18n} from '../i18n';
import {pricingLabels,type Counts} from './draftPricing';
import './draftPricing.css';

export function PricingCounts({counts,trip=false,hideZero=false}:{counts:Counts;trip?:boolean;hideZero?:boolean}){
  const {locale}=useI18n();
  const l=pricingLabels[locale];
  const items = [
    {label:l.pending, value:counts.pendingCount},
    {label:l.weighing, value:counts.missingWeightCount},
    {label:l.gift, value:counts.giftCount}
  ].filter(item=>!hideZero || item.value>0);
  if (!items.length) return null;
  return <div className="draft-counts">
    {trip && <strong>{l.trip}</strong>}
    {items.map(item=><span key={item.label}>{item.label} {item.value}</span>)}
  </div>;
}
