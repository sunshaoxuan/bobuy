import {fireEvent,render,screen,waitFor} from '@testing-library/react';
import {I18nProvider} from '../i18n';
import LiveCarts from './LiveCarts';

const mocks=vi.hoisted(()=>({authorizedFetch:vi.fn(),parseOrderText:vi.fn(),merchantChanges:vi.fn(),merchantAdd:vi.fn(),merchantAddForTarget:vi.fn(),merchantTemporary:vi.fn(),merchantDismiss:vi.fn(),merchantLink:vi.fn()}));
vi.mock('../api',()=>({liveCartApi:mocks,api:mocks,authorizedFetch:mocks.authorizedFetch}));

beforeEach(()=>{vi.resetAllMocks();localStorage.setItem('bobbuy_locale','zh-CN');mocks.merchantChanges.mockResolvedValue({changes:[{id:4,merchantId:1,version:1,customerName:'林小姐',openLines:[{id:8,productId:null,quantity:1,unitPrice:null,currency:'JPY',ready:false,settlementId:null,version:0,productName:{},originalRequest:'猕猴桃',requestedName:'猕猴桃',candidates:[{productId:'kiwi',name:{'zh-CN':'绿心猕猴桃'}}]}],openTotal:{amount:0,unpricedLineCount:1}}],version:1});});

it('lets the buyer match, leave, or handle a placeholder without showing internal codes',async()=>{
 mocks.merchantTemporary.mockResolvedValue({id:4,merchantId:1,version:2,customerName:'林小姐',openLines:[{id:8,productId:null,quantity:1,unitPrice:null,currency:'JPY',ready:false,settlementId:null,version:1,productName:{},originalRequest:'猕猴桃',requestedName:'猕猴桃',temporary:true}],openTotal:{amount:0,unpricedLineCount:1}});
 render(<I18nProvider><LiveCarts/></I18nProvider>);
 expect(await screen.findByRole('button',{name:/林小姐/})).toBeInTheDocument();
 fireEvent.click(screen.getByRole('button',{name:/林小姐/}));
 expect(screen.getByText('请选择商品')).toBeInTheDocument();
 fireEvent.click(screen.getByRole('button',{name:'现场临时处理'}));
 expect(await screen.findByText('现场临时处理')).toBeInTheDocument();
 expect(screen.queryByText('TEMPORARY')).not.toBeInTheDocument();
 expect(mocks.merchantTemporary).toHaveBeenCalledWith(4,8,1);
});

it('appends by order without sending the revision of the selected cart',async()=>{
 localStorage.setItem('bobbuy_locale','en-US');
 mocks.merchantAddForTarget.mockResolvedValue({cart:{id:9,customerId:77,merchantId:1,version:7,customerName:'Order customer',openLines:[]},alreadyPresent:[]});
 render(<I18nProvider><LiveCarts/></I18nProvider>);
 expect(await screen.findByRole('button',{name:/林小姐/})).toHaveAttribute('aria-pressed','false');
 mocks.authorizedFetch.mockResolvedValue({ok:true,json:async()=>({data:{id:3000,tripId:2,customerId:77}})});
 fireEvent.change(screen.getByRole('textbox',{name:'Order number'}),{target:{value:'3000'}});
 fireEvent.change(screen.getByRole('textbox',{name:'Original request'}),{target:{value:'Milk'}});
 fireEvent.click(screen.getByRole('button',{name:"Check order customer"}));
 expect(await screen.findByText(/#77/)).toBeInTheDocument();
 fireEvent.click(screen.getByRole('button',{name:"Add to that order's customer cart"}));
 await waitFor(()=>expect(mocks.merchantAddForTarget).toHaveBeenCalledWith({operationId:expect.any(String),orderId:3000,text:'Milk',recognize:true}));
 expect(await screen.findByRole('button',{name:/Order customer/})).toHaveAttribute('aria-pressed','true');
});

it.each(['empty','failed'])('previews without order or write when carts are %s',async state=>{
 localStorage.setItem('bobbuy_locale','en-US');
 if(state==='failed')mocks.merchantChanges.mockRejectedValue(new Error());
 else mocks.merchantChanges.mockResolvedValue({changes:[]});
 mocks.parseOrderText.mockResolvedValue({items:[{matchedName:'Milk',quantity:2}]});
 render(<I18nProvider><LiveCarts/></I18nProvider>);
 fireEvent.change(screen.getByRole('textbox',{name:'Original request'}),{target:{value:'Milk'}});
 fireEvent.click(screen.getByText('Preview only'));
 expect(await screen.findByText('Milk × 2')).toBeVisible();
 expect(mocks.merchantAdd).not.toHaveBeenCalled();
 expect(mocks.merchantAddForTarget).not.toHaveBeenCalled();
 expect(screen.queryByText('Reload')!==null).toBe(state==='failed');
});

it('requires an explicit cart, keeps text on failure and never substitutes the first cart',async()=>{
 localStorage.setItem('bobbuy_locale','en-US');
 mocks.merchantChanges.mockResolvedValue({changes:[4,8].map(id=>({id,version:2,customerName:'Lin',openLines:[]}))});
 mocks.merchantAdd.mockRejectedValue(new Error());
 render(<I18nProvider><LiveCarts/></I18nProvider>);
 const input=screen.getByRole('textbox',{name:'Original request'});
 fireEvent.change(input,{target:{value:'Milk'}});
 const add=await screen.findByText('Recognize and add to selected cart');
 expect(add.closest('button')).toBeDisabled();
 fireEvent.click(screen.getByText('Lin #8'));
 fireEvent.click(add);
 expect(await screen.findByText(/Unable to verify/)).toBeVisible();
 expect(input).toHaveValue('Milk');
 expect(mocks.merchantAdd).toHaveBeenCalledWith(8,expect.objectContaining({expectedVersion:2}));
});
