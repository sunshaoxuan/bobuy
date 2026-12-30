import {act,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {MemoryRouter,useLocation,useNavigate} from 'react-router-dom';
import {I18nProvider,translate} from '../i18n';
import {cartStorageKey,commitDraft,readDraft} from '../cart';
import {installCartLocks} from '../test/cartLock';
import Storefront from './Storefront';
import {injectAccountCapabilitiesForTests} from '../accountCapabilities';
import type {StoreProduct} from '../api';
import {ReadRequestError} from '../readRecovery';
import {storefrontFeatures} from '../storefrontFeatures';
const mocks=vi.hoisted(()=>({trips:vi.fn(),activeTrips:vi.fn(),products:vi.fn(),productSales:vi.fn(),nodes:vi.fn(),privateTrips:vi.fn(),profile:vi.fn(),catalogProps:vi.fn(),recommendationProps:vi.fn(),liveCustomer:vi.fn(),liveAdd:vi.fn(),role:{user:{id:7,name:'Fixture',roles:['CUSTOMER']},isCustomer:true,isAuthenticated:true,loading:false,logout:vi.fn()}}));
vi.mock('../api',()=>({
 api:{customerTrips:mocks.privateTrips},storefrontApi:mocks,recommendationApi:mocks,
 liveCartApi:{customer:mocks.liveCustomer,add:mocks.liveAdd},supportApi:{mine:vi.fn().mockResolvedValue({buyerUnread:0})},
 memoryApi:{mine:vi.fn().mockResolvedValue([])}
}));
vi.mock('../storefrontFeatures',()=>({storefrontFeatures:{trips:true,dealsBulletin:true}}));vi.mock('../context/UserRoleContext',()=>({useUserRole:()=>mocks.role}));
vi.mock('./PublicRecommendations',()=>({default:(props:{purchasePending:boolean;onDetail:(product:StoreProduct)=>void;onSales:(products:StoreProduct[])=>void})=>{mocks.recommendationProps(props);return <><h1>Recommendations fixture</h1><output data-testid="eligibility">{String(props.purchasePending)}</output></>;}}));
vi.mock('./PublicProductCatalog',()=>({default:(props:{merchantId?:number;purchasePending:boolean;onAdd:(product:StoreProduct)=>void;canBuy:(product:StoreProduct)=>boolean})=>{mocks.catalogProps(props);return <><h1>Catalog fixture</h1><output data-testid="scope">{props.merchantId??'all'}</output><output data-testid="eligibility">{String(props.purchasePending)}</output></>;}}));
vi.mock('antd',async()=>{const actual=await vi.importActual<typeof import('antd')>('antd');return {...actual,Select:({id,value,onChange,options,'aria-label':label}:{id:string;value:number;onChange:(id:number)=>void;options:{value:number;label:string}[];'aria-label':string})=><select id={id} aria-label={label} value={value} onChange={event=>onChange(Number(event.target.value))}>{options.map(option=><option key={option.value} value={option.value}>{option.label}</option>)}</select>};});
beforeEach(()=>{installCartLocks();vi.clearAllMocks();localStorage.clear();localStorage.setItem('bobbuy_locale','en-US');injectAccountCapabilitiesForTests({status:'ready',capabilities:{registrationOpen:true,passwordResetAvailable:false,emailVerificationRequired:false}});mocks.trips.mockResolvedValue([{id:11,merchantId:1,merchantName:'Shop',deliveryArea:'Area',deliveryDate:'2026-11-10'}]);mocks.activeTrips.mockImplementation(()=>mocks.trips());mocks.nodes.mockResolvedValue([]);mocks.privateTrips.mockResolvedValue([{agentId:4}]);mocks.profile.mockResolvedValue({id:7,defaultAddress:null});mocks.productSales.mockResolvedValue([]);mocks.liveCustomer.mockResolvedValue([]);});
it('recovers only failed trip metadata after foreground events and preserves the current route and cart',async()=>{
 mocks.activeTrips.mockRejectedValueOnce(new ReadRequestError('metadata offline',true)).mockResolvedValue([]);mount('/products?node=1');await screen.findByText('metadata offline');const before=readDraft('user:7').cart;
 const tripCalls=mocks.trips.mock.calls.length;act(()=>{window.dispatchEvent(new Event('online'));window.dispatchEvent(new Event('focus'));document.dispatchEvent(new Event('visibilitychange'));});await waitFor(()=>expect(mocks.activeTrips).toHaveBeenCalledTimes(2));await waitFor(()=>expect(screen.queryByText('metadata offline')).not.toBeInTheDocument());expect(mocks.trips).toHaveBeenCalledTimes(tripCalls);expect(readDraft('user:7').cart).toEqual(before);expect(screen.getByTestId('route').textContent).toBe('/products?node=1');
});
function Probe(){const location=useLocation(),navigate=useNavigate();return <><output data-testid="route">{location.pathname+location.search}</output><button onClick={()=>navigate(-1)}>Back</button><button onClick={()=>navigate(1)}>Forward</button></>;}
function mount(path:string){return render(<I18nProvider><MemoryRouter initialEntries={[path]}><Probe/><Storefront/></MemoryRouter></I18nProvider>);}
it.each(['/account','/login/?node=1'])('hides the menu and node context on %s without changing the catalog preference',async path=>{
 localStorage.setItem('bobbuy_store_navigation_desktop','expanded');
 mocks.role.isAuthenticated=false;
 try {
  const view=mount(path);
  await screen.findByRole('heading',{name:translate('en-US','store.create_account')});
  expect(view.container.querySelector('.browse-context')).toBeNull();
  expect(view.container.querySelector('.shopping-sidebar')).toBeNull();
  expect(localStorage.getItem('bobbuy_store_navigation_desktop')).toBe('expanded');
  expect(mocks.nodes).not.toHaveBeenCalled();
  fireEvent.click(view.container.querySelector('.browse-header-brand')!);
  await screen.findByRole('heading',{name:'Catalog fixture'});
  expect(view.container.querySelector('.shopping-sidebar')).toBeInTheDocument();
  expect(view.container.querySelector('.browse-menu-toggle')).toHaveAttribute('aria-expanded','true');
 } finally {mocks.role.isAuthenticated=true;}
});
it('keeps the home-linked brand in a separate header container while the remembered menu opens and closes',async()=>{
 localStorage.setItem('bobbuy_store_navigation_desktop','expanded');
 const view=mount('/products?node=1');
 const brandHeader=view.container.querySelector('.store-brand-header')!;
 const brand=brandHeader.querySelector<HTMLAnchorElement>('.browse-header-brand')!;
 expect(brand).toHaveAttribute('href','/?node=1');
 expect(brand.querySelector('.brand-lockup')).toBeVisible();
 await waitFor(()=>expect(document.querySelector('.shopping-sidebar .browse-links')).toBeInTheDocument());
 expect(document.querySelector('.shopping-sidebar .brand-lockup')).toBeNull();
 expect(brandHeader.contains(document.querySelector('.shopping-sidebar'))).toBe(false);
 fireEvent.click(screen.getAllByRole('button',{name:'Collapse navigation menu'})[0]);
 await waitFor(()=>expect(document.querySelector('.shopping-sidebar .browse-links')).not.toBeInTheDocument());
 expect(brand.querySelector('.brand-lockup')).toBeVisible();
 expect(localStorage.getItem('bobbuy_store_navigation_desktop')).toBe('collapsed');
});
it('hides the whole trip page after retry exhaustion and recovers the failed read on reconnect',async()=>{
 mocks.activeTrips.mockResolvedValue([]);mocks.trips.mockRejectedValueOnce(new ReadRequestError('trip read failed',true)).mockResolvedValue([{id:11,merchantId:1,merchantName:'Shop',deliveryArea:'Recovered area',deliveryDate:'2026-11-10'}]);
 const view=mount('/trips');await waitFor(()=>expect(mocks.trips).toHaveBeenCalledTimes(1));
 expect(view.container.querySelector('.ant-spin')).toBeNull();
 expect(view.container.querySelector('.browse-trip-page')).toBeNull();expect(view.container.querySelector('.ant-empty')).toBeNull();
 expect(screen.queryByRole('alert')).not.toBeInTheDocument();expect(screen.queryByRole('button',{name:'Retry'})).not.toBeInTheDocument();
 expect(mocks.trips).toHaveBeenCalledTimes(1);
 act(()=>window.dispatchEvent(new Event('online')));
 await screen.findByRole('heading',{name:'Recovered area'});
 expect(view.container.querySelector('.ant-spin')).toBeNull();expect(mocks.trips).toHaveBeenCalledTimes(2);
 expect(screen.queryByText('trip read failed')).not.toBeInTheDocument();
});
it('keeps pending reads loading until retries settle and preserves real business errors',async()=>{
 let fail!:(error:Error)=>void;mocks.activeTrips.mockResolvedValue([]);mocks.trips.mockImplementation(()=>new Promise((_resolve,reject)=>{fail=reject;}));
 const view=mount('/trips');expect(view.container.querySelector('.ant-spin')).not.toBeNull();expect(view.container.querySelector('.ant-empty')).toBeNull();
 await act(async()=>fail(new Error('access denied')));
 await screen.findByText('access denied');expect(view.container.querySelector('.ant-spin')).toBeNull();expect(view.container.querySelector('.ant-empty')).toBeNull();
});
it('shows the bookable spinner only while its read is pending, independently of active trips',async()=>{
 let finish!:(value:unknown)=>void;mocks.trips.mockImplementation(()=>new Promise(resolve=>{finish=resolve;}));mocks.activeTrips.mockResolvedValue([]);
 const view=mount('/trips');expect(view.container.querySelector('.ant-spin')).not.toBeNull();
 await act(async()=>{});expect(view.container.querySelector('.ant-spin')).not.toBeNull();
 await act(async()=>finish([]));await waitFor(()=>expect(view.container.querySelector('.ant-spin')).toBeNull());
 expect(view.container.querySelector('.browse-trip-page')).toBeNull();expect(view.container.querySelector('.ant-empty')).toBeNull();
});
it.each(['','?node=7&query=milk&source=email','?query=milk%20tea&source=email&source=share'])('preserves the full home query string when redirecting to products: %s',async search=>{
 mount('/'+search);
 await screen.findByRole('heading',{name:'Catalog fixture'});
 expect(screen.getByTestId('route').textContent).toBe('/products'+search);
});
it('keeps brand, account and category access on a phone, including orders and billing',async()=>{
 const width=window.innerWidth;
 Object.defineProperty(window,'innerWidth',{configurable:true,writable:true,value:390});
 try {
  const view=mount('/products?node=7');
  await screen.findByRole('heading',{name:'Catalog fixture'});
  const header=view.container.querySelector('.mobile-shopping-header')!;
  const brand=header.querySelector<HTMLAnchorElement>('.store-brand-header .browse-header-brand')!;
  expect(brand).toHaveAttribute('href','/?node=7');
  expect(brand.querySelector('.brand-lockup')).toBeVisible();
  expect(header.contains(document.querySelector('.shopping-sidebar'))).toBe(false);
  const account=screen.getByRole('link',{name:'My account'});
  expect(account).toHaveAttribute('href','/account?node=7');
  expect(header.querySelector('.store-header-actions')?.contains(account)).toBe(true);
  expect(view.container.querySelector('.browse-mobile-shortcuts a[href="/account?node=7"]')).toBeNull();
  const menu=header.querySelector('.browse-menu-toggle')!;
  fireEvent.click(menu);
  await waitFor(()=>expect(document.querySelector('.browse-drawer .browse-links')).toBeInTheDocument());
  expect(menu).toHaveAttribute('aria-expanded','true');
  fireEvent.click(account);
  await screen.findByRole('heading',{name:'Me'});
  expect(screen.getByRole('link',{name:/My orders/})).toHaveAttribute('href','/client/orders');
  expect(screen.getByRole('link',{name:'My bills'})).toHaveAttribute('href','/client/billing');
 } finally {Object.defineProperty(window,'innerWidth',{configurable:true,writable:true,value:width});}
});
it.each(['zh-CN','zh-TW','en-US','ja-JP'] as const)('lands / on product picks and keeps the sole account entry in the header in %s',async locale=>{
 const features=storefrontFeatures as {trips:boolean;dealsBulletin:boolean};features.dealsBulletin=false;
 try {localStorage.setItem('bobbuy_locale',locale);mocks.trips.mockImplementation(()=>new Promise(()=>{}));mocks.activeTrips.mockImplementation(()=>new Promise(()=>{}));const view=mount('/?node=7');await screen.findByRole('heading',{name:'Catalog fixture'});expect(screen.getByTestId('route')).toHaveTextContent('/products?node=7');const account=screen.getByRole('link',{name:translate(locale,'store.account')});expect(account).toHaveAttribute('href','/account?node=7');expect(view.container.querySelector('.store-header-actions')?.contains(account)).toBe(true);expect(view.container.querySelector('.browse-mobile-shortcuts')?.contains(account)).toBe(false);}
 finally {features.dealsBulletin=true;}
});
it('keeps direct newsletter URLs available while the newsletter navigation flag is off',async()=>{
 const features=storefrontFeatures as {trips:boolean;dealsBulletin:boolean};features.dealsBulletin=false;
 try {mount('/recommendations/99');await screen.findByRole('heading',{name:'Recommendations fixture'});expect(screen.getByTestId('route')).toHaveTextContent('/recommendations/99');expect(screen.queryByRole('link',{name:'Campaign Newsletter'})).not.toBeInTheDocument();}
 finally {features.dealsBulletin=true;}
});
function selected(path:string){
 const mobile=document.querySelector('.browse-mobile-shortcuts a[aria-current="page"]');
 expect(mobile).toBeNull();
 expect(document.querySelector('.browse-mobile-shortcuts a[href="/cart?node=1"]')).toBeInTheDocument();
 if(path.startsWith('/products')) expect(document.querySelector('.browse-mobile-shortcuts a[href^="/products"]')).toBeNull();
}
it.each(['/products','/recommendations','/trips'])('keeps identity, node scope and cart while opening hidden-selector navigation on %s',async path=>{
 const cart={tripId:11,requestId:crypto.randomUUID(),items:{p:2},currency:'JPY',quotes:{p:{price:10,currency:'JPY',revision:1,token:'existing'}}};
 commitDraft('user:7','',cart);const before=readDraft('user:7');const identity=structuredClone(mocks.role.user);
 mount(path+'?node=1');await waitFor(()=>expect(mocks.nodes).toHaveBeenCalled());
 fireEvent.click(screen.getByRole('button',{name:'Open navigation menu'}));
 await waitFor(()=>expect(document.querySelector('.shopping-sidebar')).toBeInTheDocument());
 expect(screen.queryByRole('combobox',{hidden:true})).not.toBeInTheDocument();
 expect(document.querySelector('.browse-node')).toBeNull();
 expect(screen.getByTestId('route').textContent).toBe(path+'?node=1');
 expect(readDraft('user:7')).toEqual(before);expect(mocks.role.user).toEqual(identity);
 fireEvent.click(document.querySelector('.shopping-sidebar-close')!);
 expect(readDraft('user:7')).toEqual(before);expect(screen.getByTestId('route').textContent).toBe(path+'?node=1');
 expect(screen.queryByText('Change merchant')).not.toBeInTheDocument();
});
it.each(['/products','/recommendations','/recommendations?item=900','/recommendations/99?item=900'])('renders direct route %s without waiting for metadata or full products',async path=>{mocks.trips.mockImplementation(()=>new Promise(()=>{}));mocks.activeTrips.mockImplementation(()=>new Promise(()=>{}));mount(path);await screen.findByRole('heading',{name:path==='/products'?'Catalog fixture':'Recommendations fixture'});expect(mocks.products).not.toHaveBeenCalled();expect(mocks.nodes).not.toHaveBeenCalled();expect(mocks.privateTrips).not.toHaveBeenCalled();expect(screen.getByTestId('eligibility')).toHaveTextContent('true');expect(screen.getByTestId('route').textContent).toBe(path);});
it('fetches node and private-trip metadata only when navigation is opened',async()=>{mount('/products');await screen.findByRole('heading',{name:'Catalog fixture'});expect(mocks.nodes).not.toHaveBeenCalled();expect(mocks.privateTrips).not.toHaveBeenCalled();fireEvent.click(screen.getByRole('button',{name:'Open navigation menu'}));await waitFor(()=>expect(mocks.nodes).toHaveBeenCalledTimes(1));await waitFor(()=>expect(mocks.privateTrips).toHaveBeenCalledTimes(1));});
it('resolves an explicitly selected recommendation-only node without opening navigation',async()=>{mocks.trips.mockResolvedValue([]);mocks.activeTrips.mockResolvedValue([]);mocks.nodes.mockResolvedValue([{id:7,name:'Current B'}]);const view=mount('/recommendations?node=7');await waitFor(()=>expect(view.container.querySelector('.browse-context-node')).toHaveTextContent('Current B'));expect(mocks.nodes).toHaveBeenCalledTimes(1);});
it('does not let late trip metadata overwrite the authoritative current public name',async()=>{let finish!:(value:unknown)=>void;mocks.trips.mockImplementation(()=>new Promise(resolve=>{finish=resolve;}));mocks.activeTrips.mockResolvedValue([]);mocks.nodes.mockResolvedValue([{id:7,name:'Current B'}]);const view=mount('/trips?node=7');await waitFor(()=>expect(view.container.querySelector('.browse-context-node')).toHaveTextContent('Current B'));await act(async()=>finish([{id:11,merchantId:7,merchantName:'Old A',deliveryArea:'Area',deliveryDate:'2026-11-10'}]));expect(view.container.querySelector('.browse-context-node')).toHaveTextContent('Current B');expect(view.container.querySelector('.browse-trip-card')).toHaveTextContent('Current B');expect(view.container.querySelector('.browse-trip-card')).not.toHaveTextContent('Old A');});
it('preserves stored cart quotes and requires explicit price review after the bounded quote response',async()=>{mocks.liveCustomer.mockResolvedValue([{id:7,merchantId:1,version:1,openLines:[{id:70,productId:'p',quantity:2,unitPrice:10,currency:'JPY'}]}]);mocks.productSales.mockResolvedValue([{id:'p',merchantId:1,name:{'en-US':'Product'},description:{},brand:'',price:12,currency:'JPY',categoryId:'',images:[],priceRevision:2,priceToken:'new'}]);mount('/cart');const review=await screen.findByRole('button',{name:'Review and update cart prices'});await waitFor(()=>expect(review).toBeEnabled());expect(mocks.productSales).toHaveBeenCalledWith(['p']);expect(screen.getByRole('button',{name:/^Checkout/})).toBeDisabled();fireEvent.click(review);await waitFor(()=>expect(screen.getByRole('button',{name:/^Checkout/})).toBeEnabled());expect(readDraft('user:7').cart.items).toEqual({});expect(mocks.products).not.toHaveBeenCalled();});
it('restores explicit links and menu state with browser back/forward',async()=>{mocks.activeTrips.mockResolvedValue([]);mount('/recommendations?node=1');await screen.findByRole('heading',{name:'Recommendations fixture'});fireEvent.click(document.querySelector('.browse-mobile-shortcuts a[href="/products?node=1"]')!);await screen.findByRole('heading',{name:'Catalog fixture'});selected('/products?node=1');fireEvent.click(screen.getByRole('button',{name:'Back'}));await screen.findByRole('heading',{name:'Recommendations fixture'});selected('/recommendations?node=1');fireEvent.click(screen.getByRole('button',{name:'Forward'}));await screen.findByRole('heading',{name:'Catalog fixture'});selected('/products?node=1');});

it('allows eligible catalog purchases without an active trip on /products',async()=>{
 const features=storefrontFeatures as {trips:boolean;dealsBulletin:boolean};
 features.dealsBulletin=false;
 try {
  mocks.activeTrips.mockResolvedValue([]);mocks.liveAdd.mockResolvedValue({id:7,merchantId:1,version:1,openLines:[{id:70,productId:'p',quantity:1,unitPrice:120,currency:'JPY'}]});mount('/products');
  await screen.findByRole('heading',{name:'Catalog fixture'});
  const quote:StoreProduct={id:'p',merchantId:1,name:{'en-US':'Product'},description:{},brand:'',price:120,currency:'JPY',categoryId:'',images:[],recommendationReady:true};
  const latest=()=>mocks.catalogProps.mock.calls.slice(-1)[0][0];
  await waitFor(()=>expect(latest().canBuy(quote)).toBe(true));
  expect(latest().canBuy({...quote,merchantId:99})).toBe(false);
  expect(latest().canBuy({...quote,price:NaN})).toBe(false);
  expect(latest().canBuy({...quote,recommendationReady:false})).toBe(false);
  await waitFor(()=>expect(readDraft('user:7').cart.tripId).toBe(11));
  act(()=>latest().onAdd(quote));
  await waitFor(()=>expect(mocks.liveAdd).toHaveBeenCalledWith('p',0));expect(readDraft('user:7').cart.items).toEqual({});
 } finally {features.dealsBulletin=true;}
});

it.each(['quick add','quantity dialog'])('blocks a second currency through signed-in %s', async path=>{
 const quote:StoreProduct={id:'usd',merchantId:1,name:{'en-US':'Dollar item'},description:{},brand:'',price:12,currency:'USD',categoryId:'',images:[],recommendationReady:true};
 mocks.liveCustomer.mockResolvedValue([{id:7,merchantId:1,version:1,openLines:[{id:70,productId:'p',quantity:1,unitPrice:120,currency:'JPY'}]}]);
 mount(path==='quick add'?'/products':'/recommendations');
 await waitFor(()=>expect(readDraft('user:7').cart.tripId).toBe(11));
 if(path==='quick add'){
  const latest=()=>mocks.catalogProps.mock.calls.slice(-1)[0]?.[0];
  await waitFor(()=>expect(latest()?.canBuy(quote)).toBe(true));
  act(()=>latest().onAdd(quote));
 }else{
  await screen.findByRole('heading',{name:'Recommendations fixture'});
  const latest=()=>mocks.recommendationProps.mock.calls.slice(-1)[0][0];
  act(()=>latest().onSales([quote]));
  act(()=>latest().onDetail(quote));
  fireEvent.click(await screen.findByRole('button',{name:/Set quantity/}));
  fireEvent.click(await screen.findByRole('button',{name:translate('en-US','store.add_cart')}));
 }
 await screen.findByText(translate('en-US','purchase.err.CART_MIXED_CURRENCY'));
 expect(mocks.liveAdd).not.toHaveBeenCalled();
 expect(readDraft('user:7').cart.items).toEqual({});
});
