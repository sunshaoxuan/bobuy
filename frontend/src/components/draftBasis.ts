import {productCatalogApi} from '../api';
import type {ProductChoice} from './merchantProductLookup';

export const basisLabels={
  'zh-CN':{unknown:'主档未设置计价方式，请核对。',conflict:'主档与销售报价不符，请核对单位及币种。'},
  'zh-TW':{unknown:'主檔未設定計價方式，請核對。',conflict:'主檔與銷售報價不符，請核對單位及幣別。'},
  'en-US':{unknown:'No pricing basis on file. Check the basis.',conflict:'Catalog and sale differ. Check the unit and currency.'},
  'ja-JP':{unknown:'価格の単位が未設定です。ご確認ください。',conflict:'商品設定と販売条件が異なります。単位と通貨をご確認ください。'}
};

// The lookup unit is the sale unit. Cost and its currency never enter the draft.
export async function readDraftBasis(product:ProductChoice):Promise<ProductChoice>{
  const {value}=await productCatalogApi.get(product.id);
  if(value.productId!==product.id)throw new Error('Product mismatch');
  const basis=value.merchantBasis;
  return {...product,merchantBasis:basis?{mode:basis.mode,unit:basis.unit}:null};
}

export function basisConflict(product:ProductChoice,currency?:string){
  const basis=product.merchantBasis;
  return !!basis && (!basis.unit?.trim() || basis.unit!==product.unit ||
    !['PIECE','PER_100G'].includes(basis.mode) || product.currency!=='JPY' ||
    (!!currency && product.currency!==currency) || !!product.reason);
}
