import {useI18n} from '../i18n';
import {pricingLabels,type Counts} from './draftPricing';
import './draftPricing.css';

export function PricingCounts({counts,trip=false}:{counts:Counts;trip?:boolean}){
  const {locale}=useI18n();
  const l=pricingLabels[locale];
  return <div className="draft-counts">
    {trip && <strong>{l.trip}</strong>}
    <span>{l.pending} {counts.pendingCount}</span>
    <span>{l.weighing} {counts.missingWeightCount}</span>
    <span>{l.gift} {counts.giftCount}</span>
  </div>;
}
