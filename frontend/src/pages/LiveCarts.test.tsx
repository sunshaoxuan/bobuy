import {fireEvent,render,screen,waitFor} from '@testing-library/react';
import {I18nProvider} from '../i18n';
import LiveCarts from './LiveCarts';

const mocks=vi.hoisted(()=>({orders:vi.fn(),trips:vi.fn(),customers:vi.fn(),authorizedFetch:vi.fn(),parseOrderText:vi.fn(),merchantChanges:vi.fn(),merchantAdd:vi.fn(),merchantAddForTarget:vi.fn(),merchantTemporary:vi.fn(),merchantDismiss:vi.fn(),merchantLink:vi.fn()}));
vi.mock('../api',()=>({storefrontApi:mocks,liveCartApi:mocks,api:mocks,authorizedFetch:mocks.authorizedFetch}));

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
 const order={id:3000,tripId:2,customerId:77,merchantCustomerAlias:"Nina",orderRevision:4,lines:[{itemName:'Milk',quantity:2}]};
 mocks.orders.mockResolvedValue([order,{...order,id:3001,customerId:78,merchantCustomerAlias:'Lee'}]);
 mocks.customers.mockResolvedValue([]);
 mocks.trips.mockResolvedValue([{id:2,deliveryDate:'2027-02-01',deliveryArea:'Tokyo'}]);
 mocks.authorizedFetch.mockResolvedValueOnce({ok:true,json:async()=>({data:{...order,customerId:78}})})
   .mockResolvedValue({ok:true,json:async()=>({data:order})});
 fireEvent.click(screen.getByText('Find customer by order'));
 const pick=await screen.findByRole('button',{name:/Nina.*2027-02-01.*Milk/});
 expect(pick).toHaveAttribute('aria-pressed','false');
 expect(screen.queryByText('Check order customer')).toBeNull();
 fireEvent.click(pick);
 fireEvent.click(screen.getByText('Check order customer'));
 await screen.findByText(/Unable to verify/);
 expect(screen.queryByText("Add to that order's customer cart")).toBeNull();
 fireEvent.change(screen.getByRole('textbox',{name:'Original request'}),{target:{value:'Milk'}});
 fireEvent.click(screen.getByRole('button',{name:"Check order customer"}));
 expect(await screen.findByText(/Customer · Nina/)).toBeInTheDocument();
 fireEvent.click(screen.getByRole('button',{name:/Lee/}));
 expect(screen.queryByText("Add to that order's customer cart")).toBeNull();
 expect(mocks.merchantAddForTarget).not.toHaveBeenCalled();
 fireEvent.click(pick);
 fireEvent.click(screen.getByText('Check order customer'));
 fireEvent.click(await screen.findByRole('button',{name:"Add to that order's customer cart"}));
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
 fireEvent.click(screen.getByText('Lin · 2'));
 fireEvent.click(add);
 expect(await screen.findByText(/Unable to verify/)).toBeVisible();
 expect(input).toHaveValue('Milk');
 expect(mocks.merchantAdd).toHaveBeenCalledWith(8,expect.objectContaining({expectedVersion:2}));
});

it('replaces only the second row after checking its quantity, keeps the original on error and ignores stale results',async()=>{
 const lines=[1,2].map(id=>({id,productId:'a'+id,productName:{'zh-CN':'牛肉'+id},itemNumber:'98109',
  originalRequest:'原文'+id,quantity:id,currency:'JPY'}));
 const cart={id:3,version:4,customerName:'陈',openLines:lines};
 mocks.merchantChanges.mockResolvedValue({changes:[cart]});
 const product={id:'p',name:{'zh-CN':'牛肋条'},number:'1495250',unit:'包',currency:'JPY',price:900};
 const result=(name:string)=>({ok:true,json:async()=>({data:{items:[{...product,name:{'zh-CN':name}}]}})});
 let late!:(response:unknown)=>void;
 mocks.authorizedFetch.mockImplementation((url:string)=>{
  const params=new URL(url,'http://test').searchParams;
  if(params.has('productId'))return Promise.resolve({ok:true,json:async()=>({data:{items:[{...product,unit:'箱'}]}})});
  if(params.get('q')==='牛肉2')return new Promise(resolve=>{late=resolve;});
  return Promise.resolve(result('牛肋条'));
 });
 mocks.merchantLink.mockRejectedValueOnce(new Error()).mockResolvedValueOnce({...cart,version:5,openLines:[
  lines[0],{...lines[1],productId:product.id,productName:product.name,itemNumber:product.number}]});
 render(<I18nProvider><LiveCarts/></I18nProvider>);
 fireEvent.click(await screen.findByText('陈'));
 fireEvent.click(screen.getAllByText('更换')[1]);
 const input=await screen.findByRole('textbox',{name:/别名/});
 expect(input).toHaveValue('牛肉2');
 await waitFor(()=>expect(late).toBeDefined());
 fireEvent.change(input,{target:{value:'１４９５２５０'}});
 const option=await screen.findByText('牛肋条');
 late(result('旧结果'));
 fireEvent.click(option);
 expect(await screen.findByText('× 2 箱')).toBeVisible();
 expect(screen.getByText('× 2 包')).toBeVisible();
 fireEvent.click(screen.getByText('返回搜索'));
 expect(screen.queryByText('旧结果')).toBeNull();
 expect(screen.getByRole('textbox',{name:/别名/})).toHaveValue('１４９５２５０');
 fireEvent.click(screen.getByText('牛肋条'));
 expect(mocks.merchantLink).not.toHaveBeenCalled();
 fireEvent.click(screen.getByText('确认选择'));
 expect(await screen.findByRole('alert')).toBeVisible();
 expect(screen.getByText('原文2')).toBeInTheDocument();
 fireEvent.click(screen.getByText('确认选择'));
 await waitFor(()=>expect(screen.queryByRole('dialog')).toBeNull());
 expect(mocks.merchantLink).toHaveBeenLastCalledWith(3,2,'p',4);
 const [first,second]=screen.getAllByRole('article');
 expect(first).toHaveTextContent('牛肉1');
 expect(second).toHaveTextContent('牛肋条');
});

it('drops the old lookup when switching customer and waits for IME completion',async()=>{
 const line={id:12,originalRequest:'牛肉',requestedName:'牛肉',quantity:3,currency:'JPY'};
 mocks.merchantChanges.mockResolvedValue({changes:[1,2].map(id=>({id,customerName:'林',openLines:[line]}))});
 mocks.authorizedFetch.mockImplementation(()=>new Promise(()=>{}));
 render(<I18nProvider><LiveCarts/></I18nProvider>);
 fireEvent.click(await screen.findByText('林 · 1'));
 fireEvent.click(screen.getByText('关联已有商品'));
 const input=screen.getByRole('textbox',{name:/别名/});
 fireEvent.compositionStart(input);
 fireEvent.change(input,{target:{value:'ni'}});
 await new Promise(resolve=>setTimeout(resolve,260));
 expect(mocks.authorizedFetch).not.toHaveBeenCalled();
 fireEvent.compositionEnd(input,{target:{value:'牛'}});
 await waitFor(()=>expect(mocks.authorizedFetch).toHaveBeenCalledTimes(1));
 const signal=mocks.authorizedFetch.mock.calls[0][1].signal;
 fireEvent.click(screen.getByText('林 · 2'));
 expect(signal.aborted).toBe(true);
 expect(screen.queryByRole('dialog')).toBeNull();
 expect(mocks.merchantLink).not.toHaveBeenCalled();
});

it('distinguishes repeat orders by visible creation time and blocks unresolved order keys',async()=>{
 const base={tripId:2,customerId:77,merchantCustomerAlias:'林',orderRevision:4,lines:[{itemName:'牛奶',quantity:2}]};
 const orders=['08:00:00.001','08:00:00.002','09:30:15','11:00:00',null,null].map((time,i)=>({
  ...base,id:83000+i,createdAt:time?'2027-01-02T'+time:null
 }));
 mocks.orders.mockResolvedValue([...orders,{...orders[0],id:84000,merchantCustomerAlias:'陈'}]);
 mocks.customers.mockResolvedValue([]);
 mocks.trips.mockResolvedValue([{id:2,deliveryDate:'2027-01-03',deliveryArea:'東京'}]);
 mocks.authorizedFetch.mockResolvedValue({ok:true,json:async()=>({data:orders[2]})});
 render(<I18nProvider><LiveCarts/></I18nProvider>);
 fireEvent.click(screen.getByText('按订单查找顾客'));
 const blocked=await screen.findAllByRole('button',{name:/无法区分/});
 expect(blocked).toHaveLength(4);
 for(const button of blocked){expect(button).toBeDisabled();fireEvent.click(button);}
 expect(screen.queryByText('核对订单顾客')).toBeNull();
 expect(screen.getByRole('button',{name:/陈.*牛奶/})).not.toHaveTextContent('下单时间');
 expect(screen.getByRole('button',{name:/11:00:00/})).toBeEnabled();
 fireEvent.click(screen.getByRole('button',{name:/09:30:15/}));
 expect(mocks.authorizedFetch).not.toHaveBeenCalled();
 fireEvent.click(screen.getByText('核对订单顾客'));
 await screen.findByText('顾客 · 林');
 expect(screen.getAllByText(/下单时间.*09:30:15/)).toHaveLength(2);
 expect(mocks.authorizedFetch).toHaveBeenCalledWith('/api/orders/83002',{cache:'no-store'});
 expect(mocks.merchantAddForTarget).not.toHaveBeenCalled();
});
