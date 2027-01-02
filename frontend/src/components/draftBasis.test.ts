import {expect,it,vi} from 'vitest';
import {productCatalogApi} from '../api';
import {basisConflict,readDraftBasis} from './draftBasis';

vi.mock('../api',()=>({productCatalogApi:{get:vi.fn()}}));
const product={id:'p',name:{},price:420,unit:'100g',currency:'JPY'};
const get=vi.mocked(productCatalogApi.get);
function catalog(merchantBasis?:object,productId='p'){
  get.mockResolvedValueOnce({value:{productId,merchantBasis}} as Awaited<ReturnType<typeof productCatalogApi.get>>);
}

it.each([['PIECE','box'],['PER_100G','100g']])('matches %s to the sale independently of reference cost',async(mode,unit)=>{
  catalog({mode,unit,currency:'USD',referenceCost:3});
  const choice=await readDraftBasis({...product,unit});
  expect(choice).toEqual({...product,unit,merchantBasis:{mode,unit}});
  expect(basisConflict(choice,'JPY')).toBe(false);
  expect(basisConflict(choice,'USD')).toBe(true);
  expect(basisConflict({...choice,unit:'kg'},'JPY')).toBe(true);
  expect(basisConflict({...choice,unit:null},'JPY')).toBe(true);
});
it('does not derive a basis from a legacy unit or accept another product’s response',async()=>{
  catalog();
  expect((await readDraftBasis(product)).merchantBasis).toBeNull();
  catalog(undefined,'other');
  await expect(readDraftBasis(product)).rejects.toThrow();
});
