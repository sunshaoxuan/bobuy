import{act,fireEvent,render,screen,waitFor}from'@testing-library/react';
import{MemoryRouter}from'react-router-dom';
import{I18nProvider,translate}from'../i18n';
import{cartStorageKey,commitDraft,emptyCart,readDraft}from'../cart';
import{installCartLocks}from'../test/cartLock';
import Storefront from'./Storefront';
import type {LiveCart} from '../api';
import {injectAccountCapabilitiesForTests,resetAccountCapabilitiesForTests} from'../accountCapabilities';
const mocks=vi.hoisted(()=>({checkout:vi.fn(),profile:vi.fn(),saveProfile:vi.fn(),productSales:vi.fn(),trips:vi.fn(),activeTrips:vi.fn(),liveCustomer:vi.fn(),importDraft:vi.fn(),remove:vi.fn(),role:{user:{id:7,name:'A',email:'a@example.com',emailVerified:false,roles:['CUSTOMER']},isCustomer:true,isAuthenticated:true,loading:false,logout:vi.fn()}}));
vi.mock('../api',()=>({
 api:{customerTrips:vi.fn()},recommendationApi:{nodes:vi.fn().mockResolvedValue([])},storefrontApi:mocks,
 liveCartApi:{customer:mocks.liveCustomer,importDraft:mocks.importDraft,remove:mocks.remove},supportApi:{mine:async()=>({buyerUnread:0})},
 memoryApi:{mine:async()=>[]}
}));
vi.mock('../context/UserRoleContext',()=>({useUserRole:()=>mocks.role}));
// Same narrow Select adapter as StorefrontContext: JSDOM cannot parse AntD's selector.
// Address Form, buttons, Storefront/cart hooks and all checkout assertions remain real.
vi.mock('antd',async()=>{const actual=await vi.importActual<typeof import('antd')>('antd');return{...actual,Select:({id,value,onChange,options,'aria-label':label}:{id:string;value:number;onChange:(id:number)=>void;options:{value:number;label:string}[];'aria-label':string})=><select id={id} aria-label={label} value={value} onChange={event=>onChange(Number(event.target.value))}>{options.map(option=><option key={option.value} value={option.value}>{option.label}</option>)}</select>};});
const address={contactName:'Buyer',countryRegion:'Japan',city:'Tokyo',addressLine:'Street'};
const product={id:'p',merchantId:1,name:{'en-US':'Product'},description:{},brand:'',price:12,currency:'JPY',categoryId:'',images:[],priceRevision:1,priceToken:'q1'};
const carts=new Map<number,LiveCart>();
function seed(id=7,qty=2,version=1){const cart:LiveCart={id,version,merchantId:1,openLines:qty?[{id:id*10,productId:'p',productName:product.name,quantity:qty,unitPrice:12,currency:'JPY',ready:false,settlementId:null,version:0}]:[],openTotal:{amount:qty*12,unpricedLineCount:0}};carts.set(id,cart);return cart;}
const quantity=()=>carts.get(7)?.openLines[0]?.quantity;
function tree(){return<I18nProvider><MemoryRouter initialEntries={['/checkout']}><Storefront/></MemoryRouter></I18nProvider>;}
const submit=()=>screen.getByRole('button',{name:/^Submit order/});
beforeEach(()=>{vi.resetAllMocks();localStorage.clear();installCartLocks();localStorage.setItem('bobbuy_locale','en-US');injectAccountCapabilitiesForTests({status:'ready',capabilities:{registrationOpen:false,passwordResetAvailable:false,emailVerificationRequired:false}});mocks.role.user={id:7,name:'A',email:'a@example.com',emailVerified:false,roles:['CUSTOMER']};mocks.role.loading=false;mocks.role.isAuthenticated=true;
 mocks.trips.mockResolvedValue([{id:11,merchantId:1,merchantName:'Shop',deliveryArea:'Area',deliveryDate:'2026-11-10'}]);mocks.activeTrips.mockResolvedValue([]);mocks.productSales.mockResolvedValue([product]);mocks.profile.mockImplementation(async()=>({id:mocks.role.user.id,defaultAddress:address}));mocks.saveProfile.mockImplementation(async(body)=>({id:mocks.role.user.id,defaultAddress:body.defaultAddress}));carts.clear();seed();mocks.liveCustomer.mockImplementation(async()=>[carts.get(mocks.role.user.id)!]);
});
it('synchronously blocks double submit and retries an uncertain result with the identical key and payload',async()=>{
 let reject!:(error:Error)=>void;mocks.checkout.mockImplementationOnce(()=>new Promise((_ok,no)=>{reject=no;})).mockImplementation(async()=>{seed(7,0,2);return {orderId:99,total:24,currency:'JPY'};});
 render(tree());await waitFor(()=>expect(submit()).toBeEnabled());const button=submit();act(()=>{fireEvent.click(button);fireEvent.click(button);});await waitFor(()=>expect(mocks.checkout).toHaveBeenCalledTimes(1));
 const first=structuredClone(mocks.checkout.mock.calls[0][0]);expect(first.liveCart).toEqual({id:7,version:1});await act(async()=>reject(Error('Network uncertain')));await screen.findByText('Network uncertain');
 await act(async()=>{window.dispatchEvent(new Event('focus'));});expect(mocks.checkout).toHaveBeenCalledTimes(1);expect(screen.getByText('Network uncertain')).toBeInTheDocument();
 await waitFor(()=>expect(submit()).toBeEnabled());fireEvent.click(submit());await waitFor(()=>expect(mocks.checkout).toHaveBeenCalledTimes(2));expect(mocks.checkout.mock.calls[1][0]).toEqual(first);expect(await screen.findByText('Order submitted')).toBeInTheDocument();expect(screen.getByText('Reference total: JPY ¥24')).toBeInTheDocument();expect(screen.queryByText(/^Total:|^Final total:|^Actual total:/)).not.toBeInTheDocument();expect(readDraft('user:7').cart.items).toEqual({});
});
it('keeps server additions made by another device after the order was accepted',async()=>{
 let finish!:(value:unknown)=>void;mocks.checkout.mockImplementation(()=>new Promise(ok=>{finish=ok;}));render(tree());await waitFor(()=>expect(submit()).toBeEnabled());fireEvent.click(submit());await waitFor(()=>expect(mocks.checkout).toHaveBeenCalledTimes(1));
 expect(screen.getByRole('button',{name:'Increase Product'})).toBeDisabled();seed(7,3,3);
 await act(async()=>finish({orderId:99,total:24,currency:'JPY'}));await screen.findByText('Your earlier selection was submitted. Your current cart has been kept.');expect(screen.getByLabelText('Quantity for Product')).toHaveTextContent('3');
});
it('ignores A late success after switch to B and leaves both drafts private and intact',async()=>{
 let finish!:(value:unknown)=>void;mocks.checkout.mockImplementation(()=>new Promise(ok=>{finish=ok;}));seed(8,5);const view=render(tree());await waitFor(()=>expect(submit()).toBeEnabled());fireEvent.click(submit());await waitFor(()=>expect(mocks.checkout).toHaveBeenCalledTimes(1));
 mocks.role.user={id:8,name:'B',email:'b@example.com',emailVerified:false,roles:['CUSTOMER']};view.rerender(tree());await waitFor(()=>expect(screen.getByLabelText('Quantity for Product')).toHaveTextContent('5'));
 await act(async()=>finish({orderId:99,total:24,currency:'JPY'}));expect(screen.queryByText(/Order submitted/)).not.toBeInTheDocument();expect(screen.getByLabelText('Quantity for Product')).toHaveTextContent('5');
});
it('reloads the canonical cart when checkout sees a version conflict',async()=>{
 render(tree());await waitFor(()=>expect(submit()).toBeEnabled());seed(7,8,2);mocks.checkout.mockRejectedValueOnce(Error('The cart was just updated. Try again.'));fireEvent.click(submit());await screen.findByText(/The cart was just updated/);await waitFor(()=>expect(screen.getByLabelText('Quantity for Product')).toHaveTextContent('8'));expect(mocks.checkout.mock.calls[0][0].liveCart).toEqual({id:7,version:1});
});
it('completes only required delivery fields inline, keeps cart, and waits for a successful profile save',async()=>{
 mocks.profile.mockResolvedValue({id:7,defaultAddress:null});render(tree());await screen.findByLabelText('Contact name');expect(submit()).toBeDisabled();
 for(const[label,value]of [['Contact name','Buyer'],['Country or region','Japan'],['City','Tokyo'],['Street address','Street']])fireEvent.change(screen.getByLabelText(label),{target:{value}});
 fireEvent.click(screen.getByRole('button',{name:'Save address and return to order'}));await waitFor(()=>expect(submit()).toBeEnabled());expect(mocks.saveProfile).toHaveBeenCalledWith({defaultAddress:{...address,phone:null,postalCode:null}});expect(quantity()).toBe(2);expect(localStorage.getItem(cartStorageKey('user:7'))).not.toContain('Tokyo');
});
it('failed delivery save keeps cart and cannot submit an order',async()=>{
 mocks.profile.mockResolvedValue({id:7,defaultAddress:address});mocks.saveProfile.mockRejectedValue(Error('Save failed'));render(tree());await waitFor(()=>expect(submit()).toBeEnabled());fireEvent.click(screen.getByRole('button',{name:'Delivery address (optional)'}));fireEvent.click(screen.getByRole('button',{name:'Save address and return to order'}));await screen.findByText('Save failed');expect(submit()).toBeDisabled();expect(quantity()).toBe(2);expect(mocks.checkout).not.toHaveBeenCalled();
});
it('requires explicit price review rather than repricing during quantity adjustment',async()=>{
 mocks.productSales.mockResolvedValue([{...product,price:15,priceRevision:2,priceToken:'q2'}]);render(tree());await screen.findByRole('button',{name:'Review and update cart prices'});
 expect(carts.get(7)?.openLines[0].unitPrice).toBe(12);expect(submit()).toBeDisabled();
 fireEvent.click(screen.getByRole('button',{name:'Review and update cart prices'}));await waitFor(()=>expect(submit()).toBeEnabled());expect(carts.get(7)?.openLines[0].unitPrice).toBe(12);expect(mocks.checkout).not.toHaveBeenCalled();
});
it('ignores late checkout response after unmount',async()=>{
 let finish!:(value:unknown)=>void;mocks.checkout.mockImplementation(()=>new Promise(ok=>{finish=ok;}));const view=render(tree());await waitFor(()=>expect(submit()).toBeEnabled());fireEvent.click(submit());await waitFor(()=>expect(mocks.checkout).toHaveBeenCalledTimes(1));view.unmount();await act(async()=>finish({orderId:99,total:24,currency:'JPY'}));expect(quantity()).toBe(2);
});
it('does not accept a response after token rotation even before the auth rerender',async()=>{
 localStorage.setItem('bobbuy_access_token','test-old');let finish!:(value:unknown)=>void;mocks.checkout.mockImplementation(()=>new Promise(ok=>{finish=ok;}));render(tree());await waitFor(()=>expect(submit()).toBeEnabled());fireEvent.click(submit());await waitFor(()=>expect(mocks.checkout).toHaveBeenCalledTimes(1));
 localStorage.setItem('bobbuy_access_token','test-new');await act(async()=>finish({orderId:99,total:24,currency:'JPY'}));expect(quantity()).toBe(2);expect(screen.queryByText(/Order submitted/)).not.toBeInTheDocument();
});
it.each([['en-US','Keep account cart'],['zh-CN','保留账号购物车'],['zh-TW','保留帳號購物車'],['ja-JP','アカウントのカートを残す']])('offers the explicit guest/account choice in %s without an automatic merge',async(locale,keep)=>{
 localStorage.setItem('bobbuy_locale',locale);commitDraft('guest','',{...emptyCart(),tripId:11,items:{p:3}});render(tree());const choice=await screen.findByRole('button',{name:keep});expect(quantity()).toBe(2);fireEvent.click(choice);await waitFor(()=>expect(screen.queryByRole('button',{name:keep})).not.toBeInTheDocument());expect(quantity()).toBe(2);expect(readDraft('guest').cart.items.p).toBe(3);expect(mocks.checkout).not.toHaveBeenCalled();
});
it('runtime capability replaces the legacy hint and blocks an unverified checkout without changing the cart',async()=>{
 injectAccountCapabilitiesForTests({status:'ready',capabilities:{registrationOpen:false,passwordResetAvailable:false,emailVerificationRequired:true}});
 render(tree());await screen.findByText('Verify your email to submit this order');expect(screen.queryByText('You can submit an order for approval before verifying your email.')).not.toBeInTheDocument();expect(submit()).toBeDisabled();fireEvent.click(submit());expect(mocks.checkout).not.toHaveBeenCalled();expect(quantity()).toBe(2);
});
it('keeps an unavailable-trip draft after refusal, then imports once when a same-shop trip is chosen',async()=>{
 const saved=commitDraft('user:7','',{...emptyCart(),tripId:10,items:{p:3}});
 const replacement={id:11,merchantId:1,merchantName:'Shop',deliveryArea:'Area',deliveryDate:'2026-11-10'};
 mocks.trips.mockResolvedValue([replacement,{...replacement,id:12,merchantId:2,deliveryArea:'Foreign area'}]);
 const rejection=translate('en-US','purchase.err.CART_DRAFT_TRIP_INVALID');
 mocks.importDraft.mockRejectedValueOnce(Error(rejection)).mockImplementationOnce(async()=>seed(7,3,2));
 render(<I18nProvider><MemoryRouter initialEntries={['/cart']}><Storefront/></MemoryRouter></I18nProvider>);
 const choose=()=>screen.getByRole('button',{name:translate('en-US','store.choose_trip')});
 await waitFor(()=>expect(choose()).toBeEnabled());
 fireEvent.click(choose());fireEvent.click(await screen.findByRole('button',{name:/Foreign area/}));
 await screen.findByText(rejection);
 expect(readDraft('user:7')).toEqual(saved);
 expect(mocks.importDraft).toHaveBeenNthCalledWith(1,{merchantId:2,sourceTripId:10,targetTripId:12,expectedVersion:0,items:{p:3}});
 await waitFor(()=>expect(choose()).toBeEnabled());
 fireEvent.click(choose());fireEvent.click((await screen.findByText('Area',{exact:true})).closest('button')!);
 await waitFor(()=>expect(readDraft('user:7').cart).toMatchObject({tripId:11,items:{}}));
 expect(mocks.importDraft).toHaveBeenNthCalledWith(2,{merchantId:1,sourceTripId:10,targetTripId:11,expectedVersion:1,items:{p:3}});
 expect(mocks.importDraft).toHaveBeenCalledTimes(2);
 expect(await screen.findByLabelText('Quantity for Product')).toHaveTextContent('3');
});
it('lets a customer remove the incompatible line from an existing mixed cart and then check out',async()=>{
 const second={...product,id:'usd',currency:'USD',name:{'en-US':'Dollar item'}};
 const cart=carts.get(7)!;cart.openLines.push({...cart.openLines[0],id:71,productId:'usd',productName:second.name,currency:'USD',quantity:1});
 mocks.productSales.mockResolvedValue([product,second]);
 mocks.remove.mockImplementation(async()=>seed(7,2,2));
 render(tree());
 await screen.findByText(translate('en-US','purchase.err.CART_MIXED_CURRENCY'));
 expect(submit()).toBeDisabled();
 fireEvent.click(await screen.findByRole('button',{name:'Decrease Dollar item'}));
 await waitFor(()=>expect(submit()).toBeEnabled());
 expect(mocks.remove).toHaveBeenCalledWith(7,71,1);
});
afterEach(()=>{resetAccountCapabilitiesForTests();});
