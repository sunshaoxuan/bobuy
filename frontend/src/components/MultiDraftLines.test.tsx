import {fireEvent,render,screen,waitFor} from '@testing-library/react';
import {I18nProvider} from '../i18n';
import MultiDraftLines from './MultiDraftLines';
import type {Content,Line} from './multiDraftApi';
import type {ProductChoice} from './merchantProductLookup';

// Avoid the Ant Select CSS selector unsupported by jsdom. Keep the real confirmation dialog.
vi.mock('antd',async()=>({...await vi.importActual<typeof import('antd')>('antd'),Select:()=>null}));
vi.mock('./merchantProductLookup',()=>({lookupProducts:async()=>({items:[]})}));
vi.mock('./MerchantProductPicker',()=>({
  MerchantProductRow:({rowKey,onChoose}:{rowKey:string;onChoose:(p:ProductChoice)=>void})=>
    rowKey==='add'?null:<button onClick={()=>onChoose({id:'demo-strawberries',name:{'en-US':'Strawberries'},
      currency:'JPY',price:null,unit:null,packaging:'pack',specification:{'en-US':'large'}})}>Pick</button>
}));

function setup(productId:string|null) {
  localStorage.setItem('bobbuy_locale','en-US');
  const row:Line={draftLineId:'line',fragmentIds:['f'],productId,quantity:2,unit:'盒',spec:null,
    match:productId?'MATCHED':'UNMATCHED',pricing:'PENDING',unitPrice:null};
  const content:Content={source:'PASTE',currency:'JPY',fragments:[{fragmentId:'f',text:'草莓两盒'}],lines:[row]};
  const change=vi.fn();
  render(<I18nProvider><MultiDraftLines tripId={null} disabled={false} readonly={false} content={content}
    onChange={change} onCatalog={vi.fn()}/></I18nProvider>);
  fireEvent.click(screen.getByText('Pick'));
  return {row,change};
}

it('keeps the request unit on first link without substituting packaging',()=>{
  const {row,change}=setup(null);
  expect(change.mock.calls[0][0].lines).toEqual([{...row,productId:'demo-strawberries',match:'MATCHED',spec:'large'}]);
});

it('requires confirmation for unknown replacement units and accepts a corrected unit',async()=>{
  const {change}=setup('old');
  const ok=await screen.findByRole('button',{name:'Confirm unit'});
  expect(change).not.toHaveBeenCalled();
  const field=screen.getByRole('dialog').querySelector('input')!;
  expect(field).toHaveValue('盒');
  fireEvent.change(field,{target:{value:' '}});
  await waitFor(()=>expect(ok).toBeDisabled());
  fireEvent.change(field,{target:{value:'袋'}});
  await waitFor(()=>expect(ok).toBeEnabled());
  fireEvent.click(ok);
  await waitFor(()=>expect(change).toHaveBeenCalledOnce());
  expect(change.mock.calls[0][0].lines[0]).toMatchObject({quantity:2,unit:'袋',productId:'demo-strawberries'});
});
