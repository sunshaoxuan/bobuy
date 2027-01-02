import {localizedContent,type Locale} from '../i18n';
import {productSummary} from '../displayLabels';
import type {ProductChoice} from './merchantProductLookup';

export function choiceName(choice:Pick<ProductChoice,'id'|'name'|'number'>|undefined,locale:Locale){
  if(!choice)return '';
  return productSummary({skuId:choice.id,itemName:localizedContent(choice.name,locale),itemNumber:choice.number});
}
