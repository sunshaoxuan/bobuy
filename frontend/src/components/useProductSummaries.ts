import {useEffect,useState} from 'react';
import {localizedContent,useI18n} from '../i18n';
import {productSummary} from '../displayLabels';
import {lookupProducts,type ProductChoice} from './merchantProductLookup';
import type {Entry} from './stockApi';

export function useProductSummaries(rows:readonly ({productId:string}|Entry)[]) {
  const {locale}=useI18n();
  const [products,setProducts]=useState<Map<string,ProductChoice>>(new Map());
  // Fetch each distinct catalog identity once per page, with bounded concurrency.
  useEffect(()=>{
    const controller=new AbortController();
    const ids=[...new Set(rows.map(r=>'stock' in r?r.stock.item.productId:r.productId))].filter(id=>!products.has(id));
    async function worker() {
      while (ids.length && !controller.signal.aborted) {
        const id=ids.shift()!;
        try {
          const page=await lookupProducts({},'',0,controller.signal,id);
          const p=page.items.find(item=>item.id===id);
          if (p && !controller.signal.aborted) setProducts(old=>new Map(old).set(id,p));
        } catch { /* Keep the recorded specification and unit when the catalog is unavailable. */ }
      }
    }
    for(let n=0;n<4;n++) void worker();
    return ()=>controller.abort();
  },[rows]);

  return new Map(Array.from(products,([id,p])=>{
    const name=productSummary({skuId:id},localizedContent(p.name,locale));
    return [id,[name,name!==p.number && p.number].filter(Boolean).join(' · ')] as const;
  }));
}
