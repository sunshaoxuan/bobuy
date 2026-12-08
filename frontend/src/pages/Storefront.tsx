import type {BrowseFacet} from '../api';
import BrandLogo from '../components/BrandLogo';
import SupportUnreadBadge from '../components/SupportUnreadBadge';
import {productFactText} from '../productFactText';
import {ConsumerDetail} from '../components/ConsumerDetail';
import SellingPrice from '../components/SellingPrice';
import {liveReservationQuote} from '../components/ReservationAdd';
import { lazy, Suspense, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Alert, Badge, Button, Drawer, Empty, Form, Input, InputNumber, Modal, Segmented, Spin, Tag } from 'antd';
import { ArrowLeftOutlined, ArrowRightOutlined, CalendarOutlined, CheckCircleOutlined, CloseOutlined, DeleteOutlined,
  LogoutOutlined, MailOutlined, MenuOutlined, MinusOutlined, PlusOutlined, SearchOutlined, ShoppingCartOutlined, ShopOutlined, UserOutlined } from '@ant-design/icons';
import { Link, matchPath, Navigate, Route, Routes, useLocation, useNavigate, useNavigationType } from 'react-router-dom';
import { api, liveCartApi, recommendationApi, storefrontApi, type LiveCartLine, type StoreProduct, type StoreTrip } from '../api';
import { getStoredAccessToken, storeAuthSession } from '../authStorage';
import { useUserRole } from '../context/UserRoleContext';
import {cartScope,changeQuantity,type Cart,type CartQuote} from '../cart';
import {useCartDraft} from '../useCartDraft';
import {useStoreLiveCart} from '../useStoreLiveCart';
import {useReadRecovery} from '../hooks/useReadRecovery';
import {isRecoverableReadError} from '../readRecovery';
import CheckoutAddress from './CheckoutAddress';
import DeliveryAddresses from './DeliveryAddresses';
import ProtectedRoute from '../components/ProtectedRoute';

import LanguageSwitcher from '../components/LanguageSwitcher';
import { localizedContent, useI18n } from '../i18n';
import '../product-feed.css';
import StoreNavigation from '../components/StoreNavigation';
import StoreMobileNavigation from '../components/StoreMobileNavigation';
import {scopedPath,selectedNode} from '../storeNavigation';
import '../browse.css';
import {formatMoney} from '../currency';
import MaintenanceNotice,{isMaintenanceError} from '../components/MaintenanceNotice';
import {AccountProfile} from './AccountProfile';
import AccountShortcuts from '../components/AccountShortcuts';
import {storefrontFeatures} from '../storefrontFeatures';
import {navigationDevice,readNavigationExpanded,rememberNavigationExpanded} from '../storeNavigationPreference';
import {hiddenTripDestination} from '../storefrontRoute';
import {ForgotPassword,ResetPassword} from './PasswordRecovery';
import {useAccountCapabilities} from '../accountCapabilities';
import CheckoutEmailVerification from '../components/CheckoutEmailVerification';
import TextPurchaseRequest from '../components/TextPurchaseRequest';
import CustomerSso from '../components/CustomerSso';

const ClientOrders = lazy(() => import('./ClientOrders'));
const PublicRecommendations = lazy(() => import('./PublicRecommendations'));
const PublicProductCatalog = lazy(() => import('./PublicProductCatalog'));
const ClientBilling = lazy(() => import('./ClientBilling'));
const ClientChat = lazy(() => import('./ClientChat'));
const ClientTrips = lazy(() => import('./ClientTrips'));
const BuyerSupport = lazy(() => import('./BuyerSupport'));

function registrationSubmitText(message: string, t: (key: string) => string) {
  const closed = t('account.registration_closed');
  const retry = t('account.connect_retry');
  if (message === closed || message === retry) return message;
  if (/failed to fetch|network error|networkerror|\b502\b|\b504\b/i.test(message)) return retry;
  if (isMaintenanceError(message) || /RELEASE_MAINTENANCE|ACCOUNT_UNAVAILABLE/i.test(message)) return closed;
  return message;
}

function AccountStatusCard({kind, onRetry, emailOnly = false}: {kind: 'closed' | 'offline'; onRetry?: () => void; emailOnly?: boolean}) {
  const {t} = useI18n();
  return <section className="account-unavailable-card" role="status">
    <p>{t(kind === 'closed' ? (emailOnly ? 'sso.email_registration_closed' : 'account.registration_closed') : 'account.connect_retry')}</p>
    {kind === 'offline' && <Button type="primary" onClick={onRetry}>{t('account.retry')}</Button>}
  </section>;
}

export function AccountForm({ afterLogin, checkout = false }: { afterLogin: () => void; checkout?: boolean }) {
  const { t } = useI18n();
  const { login } = useUserRole();
  const capabilities = useAccountCapabilities();
  const [edgeClosed, setEdgeClosed] = useState(false);
  const registrationReportedOpen = capabilities.status === 'ready' && capabilities.capabilities.registrationOpen;
  const registrationOpen = !edgeClosed && registrationReportedOpen;
  useEffect(() => { if (registrationReportedOpen) setEdgeClosed(false); }, [capabilities.revision, registrationReportedOpen]);
  const passwordResetAvailable = capabilities.status === 'ready' && capabilities.capabilities.passwordResetAvailable;
  const [mode, setMode] = useState('register');
  const [busy, setBusy] = useState(false);
  const [pendingReview, setPendingReview] = useState(false);
  const [ssoBusy, setSsoBusy] = useState(false);
  const [ssoAvailable, setSsoAvailable] = useState(false);
  const [error, setError] = useState('');
  const effectiveMode = registrationOpen ? mode : 'login';
  async function submit(values: { username: string; password: string; email: string }) {
    if (ssoBusy) return;
    setBusy(true); setError('');
    try {
      if (effectiveMode === 'register') {
        const account = { username: values.username, password: values.password, email: values.email };
        const result = await (checkout ? api.auth.register(account) : api.registerAccount(account));
        if ('pendingReview' in result) {
          setPendingReview(true);
          setMode('login');
          return;
        }
        storeAuthSession(result);
      }
      else await login(values.username, values.password);
      afterLogin();
    } catch (e) {
      const message = (e as Error).message;
      if (effectiveMode === 'register') {
        const text = registrationSubmitText(message, t);
        if (text === t('account.registration_closed')) setEdgeClosed(true);
        setError(text);
      } else setError(message);
    } finally { setBusy(false); }
  }
  return <section className="account-form"><h2>{effectiveMode === 'register' ? t('store.create_account') : t('store.signin')}</h2>
    {capabilities.status === 'unavailable' && <AccountStatusCard kind="offline" onRetry={capabilities.retry} />}
    {!registrationOpen && capabilities.status !== 'unavailable' && capabilities.status !== 'loading' && <AccountStatusCard kind="closed" emailOnly={ssoAvailable} />}
    {registrationOpen && <Segmented block value={mode} options={[{value:'register',label:t('store.register')},{value:'login',label:t('store.login')}]} onChange={v => { setMode(String(v)); setError(''); }} />}
    {pendingReview && <Alert type="success" message={t('account.pending_review')} />}
    {error && !edgeClosed && <Alert type="error" message={error} />}
    {registrationOpen || capabilities.status === 'loading' || effectiveMode === 'login' ? <Form key={effectiveMode} layout="vertical" onFinish={submit} requiredMark={false}>
      <Form.Item label={t('store.username')} name="username" rules={[{ required: true, message: t('store.username_required') },
        ...(effectiveMode === 'register' ? [{ pattern: /^[a-zA-Z0-9_]{3,40}$/, message: t('store.username_rule') }] : [])]}>
        <Input autoComplete="username" size="large" /></Form.Item>
      {effectiveMode === 'register' && <Form.Item label={t('store.email')} name="email" rules={[{ required: true, type: 'email', message: t('store.email_required') }]}>
        <Input type="email" autoComplete="email" size="large" /></Form.Item>}
      <Form.Item label={t('store.password')} name="password" rules={[{ required: true, message: t('store.password_required') },
        ...(effectiveMode === 'register' ? [{ min: 8, max: 72, message: t('store.password_rule') }] : [])]}>
        <Input.Password autoComplete={effectiveMode === 'register' ? 'new-password' : 'current-password'} size="large" /></Form.Item>
      <Button type="primary" htmlType="submit" block size="large" loading={busy} disabled={ssoBusy}>{effectiveMode === 'register' ? t('store.register_continue') : t('store.login_continue')}</Button>{effectiveMode==='login'&&passwordResetAvailable&&<Link className="recovery-secondary" to="/forgot-password">{t('password_reset.forgot')}</Link>}
    </Form> : null}
    <CustomerSso afterLogin={afterLogin} disabled={busy} onBusy={setSsoBusy} onAvailability={setSsoAvailable} />
  </section>;
}

export function EmailVerification({refresh}: {refresh:()=>Promise<void>}) {
  const { t } = useI18n();
  const { user } = useUserRole();
  const capabilities = useAccountCapabilities();
  const emailVerificationRequired = capabilities.status === 'ready' && capabilities.capabilities.emailVerificationRequired;
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState('');
  const [error, setError] = useState('');
  const [cooldown, setCooldown] = useState(0);
  useEffect(() => { if (!cooldown) return; const id = window.setTimeout(() => setCooldown(cooldown - 1), 1000); return () => clearTimeout(id); }, [cooldown]);
  async function run(action: () => Promise<unknown>, success: string) {
    setBusy(true); setError(''); setNotice('');
    try { await action(); setNotice(success); } catch (e) { setError((e as Error).message); } finally { setBusy(false); }
  }
  if (user?.emailVerified) return <Alert type="success" message={t('store.verified')} showIcon />;
  return <section className="verification"><h2><MailOutlined />  {t('store.verification')}</h2><p>{user?.email}</p>
    <p className="muted">{t(emailVerificationRequired?'checkout_verification.reason':'store.verification_hint')}</p>
    {notice && <Alert type="success" message={notice} />}{error && <Alert type="error" message={error} />}
    <Form layout="vertical" onFinish={({ code }) => void run(async () => {
      await storefrontApi.verify(code);
      await refresh();
    }, t('store.verify_success'))}>
      <Form.Item label={t('store.code')} name="code" rules={[{ required: true, pattern: /^[0-9]{6}$/, message: t('store.code_required') }]}>
        <Input inputMode="numeric" maxLength={6} autoComplete="one-time-code" size="large" /></Form.Item>
      <div className="action-row"><Button type="primary" htmlType="submit" loading={busy}>{t('store.verify')}</Button>
        <Button disabled={cooldown > 0 || busy} onClick={() => void run(async () => { await storefrontApi.resend(); setCooldown(60); }, t('store.code_sent'))}>
          {cooldown > 0 ? t('store.resend_wait', { count: cooldown }) : t('store.resend')}</Button></div>
    </Form></section>;
}

export default function Storefront({passwordResetToken=''}:{passwordResetToken?:string}) {
  const { t, locale } = useI18n();
  const text = (value: Record<string,string>) => localizedContent(value,locale);
  const money = (value: number,currency='JPY') => formatMoney(value,currency,locale);
  const { user, isAuthenticated, isCustomer, logout, loading:authLoading } = useUserRole();
  const accountCapabilities = useAccountCapabilities();
  const emailVerificationRequired = accountCapabilities.status === 'ready' && accountCapabilities.capabilities.emailVerificationRequired;
  const navigate = useNavigate();
  const location = useLocation();
  const navigationType = useNavigationType();
  const historyIndex = window.history.state?.idx as number | undefined;
  const knownHistory = useRef(new Set<number>());
  useEffect(() => {
    if (historyIndex === undefined) return;
    if (navigationType === 'PUSH') {
      for (const index of knownHistory.current) if (index >= historyIndex) knownHistory.current.delete(index);
    }
    knownHistory.current.add(historyIndex);
  }, [historyIndex, location.key, navigationType]);
  const canGoBack = historyIndex !== undefined && knownHistory.current.has(historyIndex - 1);
  const showBrowseContext = !matchPath('/account', location.pathname) && !matchPath('/login', location.pathname);
  const searchable=location.pathname==='/'||location.pathname==='/products'||location.pathname==='/trips'||location.pathname.startsWith('/recommendations');
  const node = selectedNode(location.search);
  const currentNode=useRef(node);currentNode.current=node;
  const contextLife=useRef(true),bookableGeneration=useRef(0),activeGeneration=useRef(0);
  useEffect(()=>{contextLife.current=true;return()=>{contextLife.current=false;bookableGeneration.current++;activeGeneration.current++;};},[]);
  const [navigationDeviceType,setNavigationDeviceType] = useState(()=>navigationDevice(window.innerWidth));
  const mobile = navigationDeviceType === 'mobile';
  const [postal, setPostal] = useState<{owner: number; value?: string | null}>();
  useEffect(() => {
    if (!mobile || !isCustomer || !user) return;
    const owner = user.id;
    let current = true;
    void storefrontApi.profile().then(profile => {
      if (current && profile.id === owner) setPostal({owner, value: profile.defaultAddress?.postalCode});
    }).catch(() => {if (current) setPostal(undefined);});
    return () => {current = false;};
  }, [mobile, isCustomer, user?.id, location.pathname]);
  const [shoppingCategories,setShoppingCategories]=useState<BrowseFacet[]>([]);
  const [navigationExpanded,setNavigationOpen] = useState(()=>readNavigationExpanded(navigationDevice(window.innerWidth)));
  const navigationOpen = showBrowseContext && navigationExpanded;
  useEffect(()=>{const changed=()=>{const next=navigationDevice(window.innerWidth);setNavigationDeviceType(previous=>{if(previous!==next)setNavigationOpen(readNavigationExpanded(next));return next;});};window.addEventListener('resize',changed);return()=>window.removeEventListener('resize',changed);},[]);
  useEffect(()=>rememberNavigationExpanded(navigationDeviceType,navigationExpanded),[navigationDeviceType,navigationExpanded]);
  const [cartConfirmationOpen,setCartConfirmationOpen] = useState(false);
  const [publicNodes,setPublicNodes] = useState<{id:number;name:string}[]>();
  const [nodeNameError,setNodeNameError]=useState(false);
  const failedReads=useRef(new Set<string>()),readsInFlight=useRef(new Map<string,number>());
  const [nodeAttempt,setNodeAttempt]=useState(0);
  function readFailed(key:string,error:unknown){if(isRecoverableReadError(error))failedReads.current.add(key);else failedReads.current.delete(key);setError(t((error as Error).message));}
  const needsNodeNames=showBrowseContext&&(node!==undefined||navigationOpen);
  const [privateNodes,setPrivateNodes]=useState<{userId?:number;ids:number[]}>({ids:[]});
  const scope=authLoading?null:cartScope(isAuthenticated?user?.id:undefined);
  const draft=useCartDraft(scope);
  const deviceCart=draft.cart;
  const setCart=(change:(prior:Cart)=>Cart)=>{void draft.update(change);};
  const sessionIdentity=JSON.stringify([scope,getStoredAccessToken(),isAuthenticated]);
  const signedInCart=Boolean(scope&&isAuthenticated&&isCustomer);
  const live=useStoreLiveCart(signedInCart?sessionIdentity:undefined,location.pathname);
  const currentIdentity=useRef(sessionIdentity);currentIdentity.current=sessionIdentity;
  const submitTicket=useRef<{identity:string;revision:string;requestId:string}|null>(null);
  if(submitTicket.current?.identity!==sessionIdentity)submitTicket.current=null;
  const[addressReady,setAddressReady]=useState<string>();
  const [trips, setTrips] = useState<StoreTrip[]>([]);
  const [activeTrips, setActiveTrips] = useState<StoreTrip[]>([]);
  const [products, setProducts] = useState<StoreProduct[]>([]);
  const trip=trips.find(value=>value.id===deviceCart.tripId);
  const liveCart=live.carts.find(value=>value.merchantId===(trip?.merchantId??node));
  const ordinaryLines=liveCart?.openLines.filter(line=>line.productId&&!line.originalRequest)??[];
  const requestId=useMemo(()=>crypto.randomUUID(),[sessionIdentity,liveCart?.id,liveCart?.version,trip?.id]);
  const quoteScope=JSON.stringify([sessionIdentity,liveCart?.id,liveCart?.version]);
  const [reviewedQuotes,setReviewedQuotes]=useState<{scope:string;quotes:Record<string,CartQuote>}>();
  const visibleReview=reviewedQuotes?.scope===quoteScope?reviewedQuotes.quotes:{};
  const liveItems:Record<string,number>={};
  const liveQuotes:Record<string,CartQuote>={};
  for(const line of ordinaryLines){
    const id=line.productId!;
    liveItems[id]=(liveItems[id]??0)+line.quantity;
    const sale=products.find(product=>product.id===id);
    if(visibleReview[id])liveQuotes[id]=visibleReview[id];
    else if(line.unitPrice!==null)liveQuotes[id]={price:line.unitPrice,currency:line.currency,revision:sale?.price===line.unitPrice?sale.priceRevision??0:0,
      token:sale?.price===line.unitPrice&&sale.currency===line.currency?sale.priceToken:undefined};
  }
  const cart:Cart=signedInCart?{tripId:deviceCart.tripId,requestId,items:liveItems,quotes:liveQuotes,currency:ordinaryLines[0]?.currency??'JPY'}:deviceCart;
  const savedDeviceItems=signedInCart&&Object.keys(deviceCart.items).length>0;
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const search=new URLSearchParams(location.search).get('query')??'';
  function setSearch(value:string){const params=new URLSearchParams(location.search);if(value)params.set('query',value);else params.delete('query');navigate({pathname:location.pathname,search:params.toString()},{replace:true});}
  const [tripsReady,setTripsReady]=useState(false),[tripsLoading,setTripsLoading]=useState(true),[cartPricesReady,setCartPricesReady]=useState(false),[cartPriceAttempt,setCartPriceAttempt]=useState(0);
  const needsCart=location.pathname==='/cart'||location.pathname==='/checkout';
  const shoppingContext=location.pathname==='/'||location.pathname==='/products'||location.pathname.startsWith('/recommendations')||location.pathname==='/trips'||needsCart;
  const authKey=JSON.stringify([user?.id,user?.roles,isAuthenticated,authLoading]);
  const receiveSales=useCallback((values:StoreProduct[])=>setProducts(previous=>{const next=new Map(previous.map(product=>[product.id,product]));values.forEach(value=>next.set(value.id,value));return [...next.values()];}),[]);
  const [detail, setDetail] = useState<StoreProduct>();
  const [quantityProduct, setQuantityProduct] = useState<StoreProduct>();
  const [draftQuantity, setDraftQuantity] = useState(1);
  const [tripPicker, setTripPicker] = useState(false);
  const [importPicker,setImportPicker]=useState(false);
  const [currencyWarning,setCurrencyWarning]=useState(false);
  const [busy, setBusy] = useState(false);
  const [receipt,setReceipt]=useState<{identity:string;orderId:number;total:number;currency?:string}>();
  const [verificationRefresh,setVerificationRefresh]=useState(0);
  const [requestQuantity,setRequestQuantity]=useState(0);
  const visibleReceipt=receipt?.identity===sessionIdentity?receipt:undefined;
  useEffect(()=>{setBusy(false);setReceipt(undefined);setError('');setDetail(undefined);setQuantityProduct(undefined);setAddressReady(undefined);setImportPicker(false);setCurrencyWarning(false);},[sessionIdentity]);
  async function load() {
    if(readsInFlight.current.get('trips')===bookableGeneration.current)return;failedReads.current.delete('trips');
    const generation=++bookableGeneration.current;readsInFlight.current.set('trips',generation);setError('');setTripsReady(false);setTripsLoading(true);
    try {const nextTrips=await storefrontApi.trips();if(!contextLife.current||generation!==bookableGeneration.current)return;setTrips(nextTrips);setTripsReady(true);const preferred=nextTrips.find(value=>currentNode.current===undefined||value.merchantId===currentNode.current);setCart(prior=>prior.tripId===null&&preferred&&(!signedInCart||!Object.keys(prior.items).length)?{...prior,tripId:preferred.id}:prior);}catch(error){if(contextLife.current&&generation===bookableGeneration.current)readFailed('trips',error);}finally{if(readsInFlight.current.get('trips')===generation)readsInFlight.current.delete('trips');if(contextLife.current&&generation===bookableGeneration.current)setTripsLoading(false);}
  }
  async function loadActive(){if(readsInFlight.current.get('active')===activeGeneration.current)return;failedReads.current.delete('active');const generation=++activeGeneration.current;readsInFlight.current.set('active',generation);setLoading(true);try{const values=await storefrontApi.activeTrips();if(contextLife.current&&generation===activeGeneration.current)setActiveTrips(values);}catch(error){if(contextLife.current&&generation===activeGeneration.current)readFailed('active',error);}finally{if(readsInFlight.current.get('active')===generation)readsInFlight.current.delete('active');if(contextLife.current&&generation===activeGeneration.current)setLoading(false);}}
  useReadRecovery(async()=>{setError('');const failed=new Set(failedReads.current);if(failed.has('nodes'))setNodeAttempt(value=>value+1);if(failed.has('cart')&&needsCart)setCartPriceAttempt(value=>value+1);await Promise.all([failed.has('trips')?load():undefined,failed.has('active')?loadActive():undefined]);},shoppingContext&&!busy&&failedReads.current.size>0,JSON.stringify([sessionIdentity,location.pathname,node]));
  useEffect(()=>{if(shoppingContext){void load();void loadActive();}},[shoppingContext]);
  useEffect(()=>{if(!needsNodeNames||publicNodes!==undefined)return;let active=true;failedReads.current.delete('nodes');setNodeNameError(false);void recommendationApi.nodes().then(values=>{if(active)setPublicNodes(values);}).catch(error=>{if(active){setNodeNameError(true);readFailed('nodes',error);}});return()=>{active=false;};},[needsNodeNames,nodeAttempt]);
  const nameChoices=new Map([...trips,...activeTrips].map(value=>[value.merchantId,value.merchantName]));
  publicNodes?.forEach(value=>nameChoices.set(value.id,value.name||t('browse.node_number',{id:value.id})));
  const merchantName=(journey:StoreTrip)=>nameChoices.get(journey.merchantId)??journey.merchantName;
  const nodes=[...nameChoices].map(([id,name])=>({id,name}));
  const visibleNodes=[...nodes,...(privateNodes.userId===user?.id?privateNodes.ids:[]).filter(id=>!nodes.some(value=>value.id===id)).map(id=>({id,name:t('browse.node_number',{id})}))];
  const cartIds=JSON.stringify(Object.keys(cart.items).sort());
  useEffect(()=>{if(!needsCart)return;let active=true;failedReads.current.delete('cart');setCartPricesReady(false);const ids=JSON.parse(cartIds) as string[];void (async()=>{const values:StoreProduct[]=[];for(let offset=0;offset<ids.length;offset+=24)values.push(...await storefrontApi.productSales(ids.slice(offset,offset+24)));if(active){setProducts(previous=>[...previous.filter(value=>!ids.includes(value.id)),...values]);setCartPricesReady(true);}})().catch(error=>{if(active)readFailed('cart',error);});return()=>{active=false;};},[needsCart,cartIds,authKey,cartPriceAttempt]);
  useEffect(()=>{setDetail(prior=>prior?products.find(p=>p.id===prior.id):prior);setQuantityProduct(prior=>prior?products.find(p=>p.id===prior.id):prior);},[products]);
  useEffect(()=>{
    const now=Date.now(),boundaries=products.map(p=>Date.parse(p.priceValidUntil??'')).filter(value=>Number.isFinite(value)&&value>now);
    if(!needsCart||!boundaries.length)return;
    const timer=window.setTimeout(()=>{setCartPriceAttempt(value=>value+1);},Math.min(2147483647,Math.max(100,Math.min(...boundaries)-now+100)));
    return()=>window.clearTimeout(timer);
  },[products,needsCart]);
  useEffect(()=>{
    let active=true;setPrivateNodes({userId:user?.id,ids:[]});
    if(!authLoading&&isAuthenticated&&isCustomer&&(navigationOpen||location.pathname.startsWith('/client/')))void api.customerTrips().then(values=>{if(active)setPrivateNodes({userId:user?.id,ids:[...new Set(values.map(value=>value.agentId))]});}).catch(()=>{ /* Public browsing stays available; private pages show their own errors. */ });
    return()=>{active=false;};
  },[user?.id,isCustomer,isAuthenticated,authLoading,navigationOpen,location.pathname]);
  useEffect(() => {setDetail(undefined);setQuantityProduct(undefined);setTripPicker(false);setImportPicker(false);setCurrencyWarning(false);},[location.pathname,node]);
  useEffect(()=>{if(draft.ready&&tripsReady&&cart.tripId===null&&!savedDeviceItems&&!draft.conflict&&!draft.guestPending){const preferred=trips.find(value=>node===undefined||value.merchantId===node);if(preferred)setCart(prior=>({...prior,tripId:preferred.id,requestId:crypto.randomUUID()}));}},[draft.ready,tripsReady,cart.tripId,scope,draft.conflict,draft.guestPending,savedDeviceItems]);
  const scopedTrips = trips.filter(value=>node===undefined||value.merchantId===node);
  const tripPickerAvailable = scopedTrips.length > 0;
  const tripPickerOpen = tripPickerAvailable && tripPicker;
  useEffect(()=>{if(!tripPickerAvailable)setTripPicker(false);},[tripPickerAvailable]);
  const homeNavigationPath='/products' as const;
  const cartEntries = Object.entries(cart.items);
  const quantity = cartEntries.reduce((sum, [, value]) => sum + value, 0);
  const displayedQuantity=quantity+requestQuantity;
  const canBookProduct=(product:StoreProduct)=>draft.ready&&!draft.conflict&&!draft.guestPending&&!authLoading&&(!signedInCart||live.ready&&!live.busy)&&tripsReady&&liveReservationQuote(product)&&trips.some(journey=>journey.merchantId===product.merchantId);
  const canBuyRecommendation=(product:StoreProduct)=>canBookProduct(product)&&product.recommendationReady===true;
  const displayedLines:{id:string;count:number;line?:LiveCartLine}[]=signedInCart
    ?ordinaryLines.map(line=>({id:line.productId!,count:line.quantity,line}))
    :cartEntries.map(([id,count])=>({id,count}));
  const displayedPrice=(id:string,line?:LiveCartLine)=>visibleReview[id]?.price??line?.unitPrice??cart.quotes?.[id]?.price??products.find(p=>p.id===id)?.price;
  const total = displayedLines.reduce((sum,{id,count,line})=>sum+(displayedPrice(id,line)??0)*count,0);
  const mixedLiveCart=ordinaryLines.some(line=>line.currency!==cart.currency);
  const currencyMismatch=(product:StoreProduct)=>ordinaryLines.some(line=>line.currency!==(product.currency??'JPY'));
  function allowCustomerAddition(product:StoreProduct){
    const allowed=!currencyMismatch(product);
    setCurrencyWarning(!allowed);
    return allowed;
  }
  const totalKnown=!mixedLiveCart&&displayedLines.every(({id,line})=>Number.isFinite(displayedPrice(id,line)));
  const totalText=totalKnown?money(total,cart.currency):t(cartPricesReady?'rec.not_stated':'browse.sales_pending');
  const invalidCart = mixedLiveCart || !draft.ready || draft.conflict || draft.guestPending || (signedInCart&&(!live.ready||live.busy||!liveCart)) || !tripsReady || needsCart&&!cartPricesReady || !trip || displayedLines.some(({id,line})=>!products.some(p=>p.id===id&&displayedPrice(id,line)===p.price)) || cartEntries.some(([id,count]) => count>99 || !products.some(p => p.id === id && p.merchantId === trip.merchantId && (p.currency??'JPY')===(cart.currency??'JPY') && (!p.priceToken||cart.quotes?.[id]?.token===p.priceToken) && (!(p.priceRevision??0)||(cart.quotes?.[id]?.revision===p.priceRevision&&cart.quotes?.[id]?.price===p.price&&cart.quotes?.[id]?.currency===p.currency))));
  async function change(id:string,value:number,line?:LiveCartLine,quote?:StoreProduct){
    const product=quote??products.find(p=>p.id===id);
    if(!product&&value>0)return false;
    if(signedInCart){
      const target=line??ordinaryLines.find(row=>row.productId===id);
      if(value===target?.quantity)return true;
      if(value>(target?.quantity??0)&&!allowCustomerAddition(product!))return false;
      setCurrencyWarning(false);
      setReceipt(undefined);
      if(liveCart&&target)return live.mutate(()=>value<=0?liveCartApi.remove(liveCart.id,target.id,liveCart.version):liveCartApi.change(liveCart.id,target.id,value,liveCart.version));
      if(value>0)return live.mutate(()=>liveCartApi.add(id,liveCart?.version??0,value));
      return true;
    }
    setReceipt(undefined);
    return draft.update(prior=>{const next=changeQuantity(prior,id,value);if(next===prior)return prior;if(value>0&&prior.items[id]&&prior.quotes?.[id]&&JSON.stringify(prior.quotes[id])!==JSON.stringify({price:product!.price,currency:product!.currency??'JPY',revision:product!.priceRevision??0,token:product!.priceToken}))throw Error('pricing.quote_changed');if(value>0&&Object.keys(prior.items).length&&(product!.currency??'JPY')!==(prior.currency??'JPY'))throw Error('sale.mixed_currency');const quotes={...prior.quotes};if(value<=0)delete quotes[id];else quotes[id]={price:product!.price,currency:product!.currency??'JPY',revision:product!.priceRevision??0,token:product!.priceToken};return {...next,currency:product?.currency??prior.currency??'JPY',quotes};});
  }
  const [savingQuantity, setSavingQuantity] = useState(false);
  const quantityWrite = useRef(false);
  async function confirmQuantity(product: StoreProduct) {
    if (quantityWrite.current || !canBookProduct(product) || product.merchantId !== trip?.merchantId) return;
    quantityWrite.current = true;
    setSavingQuantity(true);
    try {
      if (await change(product.id, draftQuantity, undefined, product)) setQuantityProduct(undefined);
    } finally {
      quantityWrite.current = false;
      setSavingQuantity(false);
    }
  }
  function addRecommendation(product:StoreProduct){
    if(mobile){configureQuantity(product);return;}
    if(!canBuyRecommendation(product))return;
    if(product.merchantId!==trip?.merchantId){setTripPicker(tripPickerAvailable);return;}
    if(signedInCart){if(!allowCustomerAddition(product))return;void live.mutate(()=>liveCartApi.add(product.id,liveCart?.version??0));setReceipt(undefined);return;}
    setCart(prior=>{if(Object.keys(prior.items).length&&(prior.currency??'JPY')!==(product.currency??'JPY'))return prior;
      if(prior.items[product.id]&&prior.quotes?.[product.id]&&JSON.stringify(prior.quotes[product.id])!==JSON.stringify({price:product.price,currency:product.currency??'JPY',revision:product.priceRevision??0,token:product.priceToken}))throw Error('pricing.quote_changed');
      const next=changeQuantity(prior,product.id,(prior.items[product.id]??0)+1);
      return {...next,currency:product.currency??'JPY',quotes:{...prior.quotes,[product.id]:{price:product.price,currency:product.currency??'JPY',revision:product.priceRevision??0,token:product.priceToken}}};});setReceipt(undefined);
  }
  function configureQuantity(product: StoreProduct) {
    if(!canBookProduct(product))return;
    if (product.merchantId !== trip?.merchantId) { setDetail(undefined); setTripPicker(tripPickerAvailable); return; }
    setDraftQuantity((signedInCart?ordinaryLines.find(line=>line.productId===product.id)?.quantity:cart.items[product.id]) || 1); setQuantityProduct(product); setDetail(undefined);
  }
  function choose(next: StoreTrip, after?:()=>void) {
    if(signedInCart){
      if(savedDeviceItems&&deviceCart.tripId!==next.id){setError(t(trip?'store.cart_saved_device':'store.cart_choose_replacement'));return;}
      setCart(prior=>({...prior,tripId:next.id}));after?.();return;
    }
    const apply = () => {setCart(prior => ({ ...prior, tripId: next.id, requestId: crypto.randomUUID(), items: trip?.merchantId === next.merchantId ? prior.items : {}, quotes:trip?.merchantId === next.merchantId?prior.quotes:{},currency:trip?.merchantId === next.merchantId?prior.currency:undefined }));after?.();};
    if (quantity && trip?.merchantId !== next.merchantId) {setCartConfirmationOpen(true);Modal.confirm({ title: t('store.change_merchant_confirm'), okText: t('store.change_merchant'), cancelText: t('store.keep_cart'), onOk: apply,afterClose:()=>setCartConfirmationOpen(false) });}
    else apply();
  }
  function changeNode(next?:number) {
    if(next===node)return;
    const apply=()=>{const params=new URLSearchParams(location.search);if(next===undefined)params.delete('node');else params.set('node',String(next));params.delete('category');navigate({pathname:location.pathname,search:params.toString()});};
    const nextTrip=trips.find(value=>value.id===cart.tripId&&(next===undefined||value.merchantId===next))??trips.find(value=>next===undefined||value.merchantId===next);
    if(nextTrip&&nextTrip.id!==cart.tripId)choose(nextTrip,apply);else apply();
  }
  async function checkout() {
    if(!scope||!trip||!liveCart||invalidCart||!quantity||!isAuthenticated||!isCustomer||addressReady!==sessionIdentity||submitTicket.current)return;
    const ticket={identity:sessionIdentity,revision:String(liveCart.version),requestId:cart.requestId},accessToken=getStoredAccessToken();submitTicket.current=ticket;setBusy(true);setError('');
    const payload={requestId:cart.requestId,tripId:trip.id,currency:cart.currency??'JPY',liveCart:{id:liveCart.id,version:liveCart.version},items:cartEntries.map(([productId,qty])=>({productId,quantity:qty,priceRevision:cart.quotes?.[productId]?.revision,currency:cart.quotes?.[productId]?.currency,priceToken:cart.quotes?.[productId]?.token}))};
    const current=()=>contextLife.current&&currentIdentity.current===ticket.identity&&submitTicket.current===ticket&&getStoredAccessToken()===accessToken;
    try{
      if(!current())return;
      const result=await storefrontApi.checkout(payload);
      if(!current())return;
      setReceipt({...result,identity:ticket.identity});
      await live.refresh();
    }catch(e){if(current()){setError(t((e as Error).message));setCartPriceAttempt(value=>value+1);void live.refresh();}}
    finally{if(current()){submitTicket.current=null;setBusy(false);}}
  }
  function stepper(product: StoreProduct, count: number,line?:LiveCartLine) {
    return <div className="quantity-control"><Button disabled={live.busy||busy} icon={count === 1 ? <DeleteOutlined /> : <MinusOutlined />} aria-label={t('store.decrease',{name:text(product.name)})} onClick={() => change(product.id, count - 1,line)} />
      <output aria-label={t('store.product_quantity',{name:text(product.name)})}>{count}</output><Button icon={<PlusOutlined />} disabled={count >= 99||live.busy||busy} aria-label={t('store.increase',{name:text(product.name)})} onClick={() => change(product.id, count + 1,line)} /></div>;
  }
  function image(product: StoreProduct) {
    return product.images[0] ? <img src={product.images[0]} alt={text(product.name)} loading="lazy" onError={e => { e.currentTarget.style.display = 'none'; }} /> : <ShopOutlined aria-label={t('store.no_image')} />;
  }
  const canImport=savedDeviceItems&&draft.ready&&!draft.conflict&&!draft.guestPending&&tripsReady&&live.ready&&!live.busy;
  const importTrips=trip?[trip]:trips;
  async function importDeviceCart(target:StoreTrip){
    if(!canImport||deviceCart.tripId===null)return;
    const destinationCart=live.carts.find(value=>value.merchantId===target.merchantId);
    setImportPicker(false);
    if(await live.mutate(()=>liveCartApi.importDraft({
      merchantId:target.merchantId,expectedVersion:destinationCart?.version??0,items:deviceCart.items,
      sourceTripId:deviceCart.tripId!,targetTripId:target.id,
    }))){
      await draft.update(prior=>prior===deviceCart?{...prior,tripId:target.id,items:{},quotes:{}}:prior);
    }
  }
  function reviewPrices(){
    const quotes=Object.fromEntries(products.filter(p=>cart.items[p.id]&&(p.currency??'JPY')===(cart.currency??'JPY')).map(p=>[p.id,{price:p.price,currency:p.currency??'JPY',revision:p.priceRevision??0,token:p.priceToken}]));
    if(signedInCart)setReviewedQuotes({scope:quoteScope,quotes});
    else setCart(prior=>({...prior,requestId:crypto.randomUUID(),quotes}));
  }
  const cartNotices=<>
    {live.error&&<Alert type="warning" message={live.error} action={<Button onClick={()=>void live.refresh()}>{t('store.cart_reload')}</Button>}/>}
    {(currencyWarning||mixedLiveCart)&&<Alert type="warning" message={t('purchase.err.CART_MIXED_CURRENCY')}/>}
    {savedDeviceItems&&!draft.guestPending&&<Alert className="basket-device-draft" type="info"
      message={t('store.cart_saved_device')}
      description={!trip&&tripsReady?t(deviceCart.tripId!==null&&importTrips.length?'store.cart_choose_replacement':'purchase.err.CART_DRAFT_TRIP_INVALID'):undefined}
      action={<div className="action-row"><Button disabled={!canImport||deviceCart.tripId===null||!importTrips.length}
        onClick={()=>trip?void importDeviceCart(trip):setImportPicker(true)}>{t(trip?'store.cart_import_device':'store.choose_trip')}</Button>
        <Button disabled={live.busy} onClick={()=>setCart(prior=>({...prior,items:{},quotes:{}}))}>{t('store.cart_keep_account')}</Button></div>}/>}
    {draft.error&&<Alert type="warning" message={t(draft.error)} action={draft.conflict?<div className="action-row"><Button onClick={draft.reload}>{t('store.cart_reload')}</Button>{draft.error==='store.cart_storage_invalid'?<Button onClick={()=>void draft.reset()}>{t('store.cart_reset')}</Button>:<Button onClick={()=>void draft.update(prior=>({...prior}),{replaceConflict:true})}>{t('store.cart_keep_local')}</Button>}</div>:undefined}/>}
    {draft.guestPending&&<Alert type="info" message={t('store.cart_guest_choice')} description={<><p>{t('store.cart_guest_counts',{guest:Object.values(draft.guestCart?.items??{}).reduce((n,q)=>n+q,0),own:quantity})}</p><div className="action-row"><Button onClick={()=>void draft.resolveGuest('own')}>{t('store.cart_keep_account')}</Button><Button onClick={()=>void draft.resolveGuest('guest')}>{t('store.cart_use_guest')}</Button><Button onClick={()=>void draft.resolveGuest('merge')}>{t('store.cart_merge')}</Button></div></>}/>}
    {visibleReceipt&&quantity>0&&<Alert type="success" message={t('checkout.submitted_kept')} description={<Link to="/client/orders">{t('store.order_number',{id:visibleReceipt.orderId})}</Link>}/>}
  </>;
  const basket = <section className="basket">{cartNotices}<div className="section-heading"><h1>{t('store.cart')} <small>{t('store.item_count',{count:displayedQuantity})}</small></h1><Link to="/">{t('store.continue')} <ArrowRightOutlined /></Link></div><TextPurchaseRequest key={sessionIdentity} merchantId={trip?.merchantId??node} enabled={isAuthenticated&&isCustomer} onQuantityChange={setRequestQuantity} sharedCart={liveCart} sharedReady={signedInCart?live.ready&&!live.busy:undefined} onCartChanged={signedInCart?live.accept:undefined} onCartRefresh={signedInCart?live.refresh:undefined}/>
    {displayedQuantity === 0 ? <Empty description={t('store.cart_empty')}><Link to="/"><Button type="primary">{t('store.browse')}</Button></Link></Empty> : quantity>0 ? <>
      {trip && <div className="basket-trip"><CalendarOutlined /><div><strong>{trip.deliveryArea}</strong><p>{trip.deliveryDate} · {merchantName(trip)}</p></div></div>}
      {invalidCart && <Alert type="warning" message={t(!cartPricesReady||!tripsReady?'browse.sales_pending':'store.cart_invalid')} action={<Button disabled={!cartPricesReady||!tripsReady} onClick={reviewPrices}>{t('sale.refresh_cart')}</Button>}/>}
      <div className="basket-lines">{displayedLines.map(({id,count:qty,line}) => {
        const product = products.find(p => p.id === id);
        const amount=displayedPrice(id,line);
        return product&&amount!==undefined ? <article className="basket-line" key={line?.id??id}><div className="basket-photo">{image(product)}</div><div><h2>{text(product.name)}</h2><p>{t('price.reference_selling')}: {money(amount,product.currency)} / {productFactText(product.saleUnit,locale)}</p>{stepper(product, qty,line)}</div><strong>{money(amount*qty,product.currency)}</strong></article> :
          <article key={line?.id??id} className="basket-line"><span>{t(cartPricesReady?'store.unavailable':'browse.sales_pending')}</span><Button disabled={live.busy||busy} icon={<DeleteOutlined />} onClick={() => change(id, 0,line)}>{t('store.remove')}</Button></article>;
      })}</div>
      <div className="basket-total"><span>{t('price.reference_total')} {!mixedLiveCart&&<small>{cart.currency??'JPY'}</small>}</span><strong>{totalText}</strong></div>
      <p className="muted">{t('store.payment_hint')}</p>
      {location.pathname !== '/checkout' && <Button className="checkout-cta" block size="large" type="primary" disabled={invalidCart} onClick={() => navigate('/checkout')}>{t('store.checkout')} <ArrowRightOutlined /></Button>}
    </>:null}
  </section>;
  const tripChoices = <div className="trip-list" role="group" aria-label={t('store.choose_trip')}>{scopedTrips.map(journey => <button key={journey.id} className={`trip-choice ${cart.tripId === journey.id ? 'selected' : ''}`} onClick={() => { choose(journey); setTripPicker(false); }} aria-pressed={cart.tripId === journey.id}>
        <span className="trip-date">{journey.deliveryDate.slice(5).replace('-', '/')}<small>{t('store.delivery_date')}</small></span><span className="trip-route"><strong>{journey.deliveryArea}</strong><small>{merchantName(journey)}</small></span>
        {cart.tripId === journey.id && <CheckCircleOutlined />}</button>)}</div>;
  const bookable=tripsReady&&scopedTrips.length?<section className="browse-trip-page"><header className="browse-page-heading"><span>{t('browse.plan')}</span><h1>{t('browse.bookable')}</h1><p>{t('browse.bookable_hint')}</p></header>
    <div className="browse-trip-grid">{scopedTrips.filter(journey=>(journey.deliveryArea+' '+merchantName(journey)+' '+journey.deliveryDate).toLocaleLowerCase().includes(search.toLocaleLowerCase())).map(journey=><article className="browse-trip-card" key={journey.id}><CalendarOutlined/><time dateTime={journey.deliveryDate}>{journey.deliveryDate}</time><h2>{journey.deliveryArea}</h2><p>{merchantName(journey)}</p><Button onClick={()=>choose(journey,()=>navigate('/products?'+new URLSearchParams({node:String(journey.merchantId)})))}>{t('store.browse')}<ArrowRightOutlined/></Button></article>)}</div>
  </section>:null;
  const maintenance=isMaintenanceError(error);
  const quietTripFailure=location.pathname==='/trips'&&!tripsLoading&&!tripsReady&&failedReads.current.has('trips');
  const retryBrowse=()=>{setError('');void load();void loadActive();setCartPriceAttempt(value=>value+1);setNodeAttempt(value=>value+1);};
  return <div className={`storefront browse-shell ${mobile?'mobile-shopping-shell':''} ${(location.pathname === '/' || location.pathname === '/products' || location.pathname.startsWith('/recommendations')) ? 'storefront-catalog' : ''}`}>
    <StoreNavigation categories={shoppingCategories} mobile={navigationDeviceType==='mobile'} nodes={visibleNodes} node={node} loading={loading} homePath={homeNavigationPath} open={navigationOpen} onClose={()=>setNavigationOpen(false)} onNodeChange={changeNode}/>
    <div className="browse-workspace">{mobile?<header className="mobile-shopping-header">
      <div className="mobile-shopping-top">
        <div className="store-brand-header"><Link className="browse-header-brand" to={scopedPath('/',location.search)}><BrandLogo compact/></Link></div>
        <div className="store-header-actions">
          {showBrowseContext&&<Button className="browse-menu-toggle" icon={<MenuOutlined/>} aria-label={t(navigationOpen?'app.close_menu':'app.open_menu')} aria-expanded={navigationOpen} onClick={()=>setNavigationOpen(value=>!value)}/>}
          <Link to={scopedPath('/account',location.search)} aria-label={t('store.account')}><UserOutlined/></Link>
        </div>
      </div>
      <div className="mobile-shopping-search">
        {canGoBack&&<Button icon={<ArrowLeftOutlined/>} aria-label={t('mobile.back')} onClick={()=>navigate(-1)}/>}
        <Input prefix={<SearchOutlined/>} aria-label={t('store.search')} placeholder={t('store.search')} allowClear value={search}
          onChange={event=>{if(searchable)setSearch(event.target.value);else {const params=new URLSearchParams(scopedPath('/products',location.search).split('?')[1]);params.set('query',event.target.value);navigate({pathname:'/products',search:params.toString()});}}}/>
      </div>
      <div className="mobile-delivery-context">
        {isCustomer ? <Link to="/account/addresses">{t('mobile.delivery')} · {postal?.owner===user?.id&&postal?.value||t('mobile.postal_unset')}</Link>
          : <span>{t('mobile.delivery')} · {t('mobile.postal_unset')}</span>}
        <Button type="text" icon={<CalendarOutlined/>} disabled={!tripPickerAvailable} onClick={()=>setTripPicker(true)}>
          {trip ? `${trip.deliveryDate} · ${trip.deliveryArea}` : t('mobile.trip_unset')}
        </Button>
      </div>
    </header>:<header className="store-header"><div className="store-brand-header"><Link className="browse-header-brand" to={scopedPath('/',location.search)}><BrandLogo compact/></Link></div>
    {showBrowseContext&&<div className="browse-context"><Button className="browse-menu-toggle" icon={<MenuOutlined/>} aria-label={t(navigationOpen?'app.close_menu':'app.open_menu')} aria-expanded={navigationOpen} onClick={()=>setNavigationOpen(value=>!value)}/><span className="browse-context-node">{node===undefined?t('browse.all_nodes'):visibleNodes.find(value=>value.id===node)?.name??t(needsNodeNames&&publicNodes===undefined&&!nodeNameError?'browse.node_loading':'browse.unavailable_node')}</span></div>}
    {searchable&&<Input className="browse-search" prefix={<SearchOutlined/>} aria-label={t('store.search')} placeholder={t('store.search')} allowClear value={search} onChange={event=>setSearch(event.target.value)}/>}
    <div className="store-header-actions"><LanguageSwitcher />{isCustomer&&<SupportUnreadBadge label={t('support.title')}/>}<Link to={scopedPath('/account',location.search)} aria-label={t('store.account')}><UserOutlined /></Link><Badge count={displayedQuantity} size="small"><Link to={scopedPath('/cart',location.search)} aria-label={t('store.cart_label',{count:displayedQuantity})}><ShoppingCartOutlined /></Link></Badge></div></header>}
    <main className="store-main">{maintenance?<MaintenanceNotice retry={retryBrowse}/>:error&&!quietTripFailure && <Alert type="error" message={error} action={<Button onClick={retryBrowse}>{t('store.retry')}</Button>} closable onClose={() => setError('')} />}
      {!needsCart&&cartNotices}
      {!maintenance&&<Suspense fallback={<Spin />}><Routes>
        <Route index element={<Navigate to={{pathname:'/products',search:mobile?new URLSearchParams({...Object.fromEntries(new URLSearchParams(location.search)),view:'home'}).toString():location.search}} replace/>} /><Route path="products" element={<PublicProductCatalog onNavigation={setShoppingCategories} query={search} products={products} quantities={cart.items} onAdd={addRecommendation} canBuy={canBuyRecommendation} showUnavailable={mobile&&(!isAuthenticated||isCustomer)} onSales={receiveSales} purchasePending={!tripsReady||authLoading} autoPaused={(navigationDeviceType==='mobile'&&navigationOpen)||tripPickerOpen||!!detail||!!quantityProduct||cartConfirmationOpen}/>}/><Route path="trips" element={storefrontFeatures.trips?(tripsReady||quietTripFailure?bookable:tripsLoading?<Spin/>:null):<Navigate to={hiddenTripDestination(location.search)} replace/>}/><Route path="client/trips" element={storefrontFeatures.trips?<ClientTrips node={node}/>:<Navigate to={hiddenTripDestination(location.search)} replace/>}/><Route path="cart" element={basket} />
        <Route path="checkout" element={<div className="checkout-layout">{visibleReceipt&&quantity===0 ? <section className="order-success"><CheckCircleOutlined /><h1>{t('store.submitted')}</h1><p>{t('store.order_number',{id:visibleReceipt.orderId})}</p><p>{t('price.reference_total')}: {money(visibleReceipt.total,visibleReceipt.currency)}</p><Tag color="gold">{t('store.pending')}</Tag><div className="action-row"><Link to="/client/orders"><Button type="primary">{t('store.view_order')}</Button></Link><Link to="/"><Button>{t('store.continue')}</Button></Link></div></section> : <>{basket}{quantity > 0 && <section className="checkout-account">{!isAuthenticated ? <AccountForm checkout afterLogin={() => {}} /> : !user?.roles.includes('CUSTOMER') ? <Alert type="warning" message={t('store.customer_only')} action={<Button onClick={() => void logout()}>{t('store.switch_account')}</Button>} /> : <><h2>{t('store.confirm')}</h2><p>{user.name} · {user.email}</p>{!user.emailVerified && (emailVerificationRequired?<CheckoutEmailVerification key={user.email+'-'+verificationRefresh} email={user.email} onVerified={()=>setVerificationRefresh(value=>value+1)}/>:<><Alert type="info" message={t('store.unverified_hint')} /><Link to="/account">{t('store.verify')}</Link></>)}<CheckoutAddress key={sessionIdentity} userId={user.id} identity={sessionIdentity} onReady={(identity,ready)=>{if(currentIdentity.current===identity)setAddressReady(ready?identity:undefined);}}/><Button type="primary" size="large" block loading={busy} disabled={invalidCart||addressReady!==sessionIdentity||(emailVerificationRequired&&!user.emailVerified)} onClick={() => void checkout()}>{t('store.submit')} · {totalText}</Button></>}</section>}</>}</div>} />
        <Route path="forgot-password" element={<ForgotPassword/>}/><Route path="reset-password" element={<ResetPassword token={passwordResetToken}/>}/><Route path="login" element={isAuthenticated ? <Navigate to="/account" replace /> : <AccountForm afterLogin={() => navigate('/account')} />} />
        <Route path="register" element={isAuthenticated ? <Navigate to="/account" replace /> : <AccountForm afterLogin={() => navigate('/account')} />} />
        <Route path="account/addresses" element={<ProtectedRoute allowedRoles={['CUSTOMER']}>
          <DeliveryAddresses key={sessionIdentity} onChange={value=>{if(user&&currentIdentity.current===sessionIdentity)setPostal({owner:user.id,value});}}/>
        </ProtectedRoute>}/>
        <Route path="account" element={isAuthenticated ? mobile&&isCustomer ? <section className="account-page mobile-profile">
          <h1>{t('mobile.me')}</h1>
          <div className="account-utilities"><Link to="/client/billing">{t('store.billing')}</Link></div>
          <AccountShortcuts canManage={!!(user?.roles.includes('AGENT')||user?.platformAdmin)} ordersPath="/client/orders"/>
          {user&&<AccountProfile key={user.id} userId={user.id} compact passwordChangeAvailable={accountCapabilities.status==='ready'&&accountCapabilities.capabilities.passwordResetAvailable} allowSsoLink={!user.platformAdmin && user.roles.length===1 && user.roles[0]==='CUSTOMER'} verification={(refresh,profile)=><EmailVerification key={profile.email} refresh={refresh}/>}/>}
          <LanguageSwitcher />
          <Button type="text" icon={<LogoutOutlined/>} onClick={()=>void logout()}>{t('store.logout')}</Button>
        </section> : <section className="account-page">
          <header className="account-heading"><div><h1>{t('store.account')}</h1><p>{user?.name}</p></div>
            <div className="account-utilities">{isCustomer&&<Link to="/client/billing">{t('store.billing')}</Link>}<Button type="text" icon={<LogoutOutlined />} onClick={() => void logout()}>{t('store.logout')}</Button></div>
          </header>
          <AccountShortcuts canManage={!!(user?.roles.includes('AGENT')||user?.platformAdmin)} ordersPath={isCustomer?'/client/orders':user?.roles.includes('AGENT')?'/admin/orders':undefined}/>
          {user&&<AccountProfile key={user.id} userId={user.id} showBuyerMemory={isCustomer} allowSsoLink={!user.platformAdmin && user.roles.length===1 && user.roles[0]==='CUSTOMER'} verification={(refresh,profile)=><EmailVerification key={profile.email} refresh={refresh}/>}/>}</section> : <><AccountForm afterLogin={() => {}} />{mobile&&<LanguageSwitcher/>}</>} />
        <Route path="recommendations" element={<PublicRecommendations query={search} products={products} quantities={cart.items} onDetail={setDetail} onAdd={addRecommendation} canBuy={canBuyRecommendation} showUnavailable={mobile&&(!isAuthenticated||isCustomer)} onSales={receiveSales} purchasePending={!tripsReady||authLoading} authKey={authKey} autoPaused={(navigationDeviceType==='mobile'&&navigationOpen)||tripPickerOpen||!!detail||!!quantityProduct||cartConfirmationOpen}/>} />
        <Route path="recommendations/:id" element={<PublicRecommendations query={search} products={products} quantities={cart.items} onDetail={setDetail} onAdd={addRecommendation} canBuy={canBuyRecommendation} showUnavailable={mobile&&(!isAuthenticated||isCustomer)} onSales={receiveSales} purchasePending={!tripsReady||authLoading} authKey={authKey} autoPaused={(navigationDeviceType==='mobile'&&navigationOpen)||tripPickerOpen||!!detail||!!quantityProduct||cartConfirmationOpen}/>} />
        <Route path="client/orders" element={<ProtectedRoute allowedRoles={['CUSTOMER']}><ClientOrders key={String(node)+':'+user?.id} node={node}/></ProtectedRoute>} />
        <Route path="client/billing" element={<ProtectedRoute allowedRoles={['CUSTOMER']}><ClientBilling key={String(node)+':'+user?.id} node={node}/></ProtectedRoute>} />
        <Route path="client/chat" element={<ProtectedRoute allowedRoles={['CUSTOMER']}><ClientChat /></ProtectedRoute>} />
        <Route path="support" element={<ProtectedRoute allowedRoles={['CUSTOMER']}><BuyerSupport/></ProtectedRoute>} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes></Suspense>}
    </main></div>
    <StoreMobileNavigation quantity={displayedQuantity}/>
    <Drawer className="product-detail consumer-detail-drawer" title={t('store.details')} placement="right" width="min(1120px,100vw)" open={!!detail} onClose={() => setDetail(undefined)} closeIcon={<CloseOutlined />}>
      {detail && <ConsumerDetail media={<div className="detail-photo">{image(detail)}</div>}><small>{detail.brand}</small><h1>{text(detail.name)}</h1>{locale!=='ja-JP'&&detail.name['ja-JP']&&detail.name['ja-JP']!==text(detail.name)&&<p lang="ja">（{detail.name['ja-JP']}）</p>}<SellingPrice product={detail}/><section><h2>{t('detail.description')}</h2><p>{text(detail.description)}</p></section>{isCustomer&&<Link to="/support"><Button block>{t('support.contact')}</Button></Link>}<Button type="primary" size="large" block disabled={!trips.some(journey => journey.merchantId === detail.merchantId)} icon={detail.merchantId === trip?.merchantId ? <PlusOutlined /> : <CalendarOutlined />} onClick={() => configureQuantity(detail)}>{t(detail.merchantId === trip?.merchantId ? 'store.set_quantity' : 'store.choose_trip')}</Button></ConsumerDetail>}
    </Drawer>
    {tripPickerAvailable&&<Drawer className="journey-picker" title={t('store.trip')} placement="bottom" height="auto" open={tripPickerOpen} onClose={() => setTripPicker(false)}>{tripChoices}</Drawer>}
    {savedDeviceItems&&<Drawer className="journey-picker cart-import-picker" title={t('store.cart_choose_replacement')}
      placement="bottom" height="auto" open={importPicker} onClose={()=>setImportPicker(false)}>
      <div className="trip-list">{importTrips.map(journey=><button type="button" key={journey.id} className="trip-choice"
        disabled={!canImport} onClick={()=>void importDeviceCart(journey)}>
        <span className="trip-date">{journey.deliveryDate.slice(5).replace('-', '/')}</span>
        <span className="trip-route"><strong>{journey.deliveryArea}</strong><small>{merchantName(journey)}</small></span>
      </button>)}</div>
    </Drawer>}
    <Drawer className="quantity-sheet" title={t('store.quantity_title')} placement="bottom" height="auto" open={!!quantityProduct} onClose={() => {if(!quantityWrite.current)setQuantityProduct(undefined);}} destroyOnClose>
      {quantityProduct && <div className="quantity-sheet-content"><div className="quantity-product"><div>{image(quantityProduct)}</div><section><small>{quantityProduct.brand}</small><h2>{text(quantityProduct.name)}</h2><strong>{t('price.reference_selling')}: {money(quantityProduct.price,quantityProduct.currency)} <small>{t('store.each')}</small></strong></section></div>
        <p>{t('mobile.cart_quantity',{count:cart.items[quantityProduct.id]??0})}</p>
        {(live.error||draft.error)&&<Alert type="error" message={t(live.error||draft.error)}/>}
        <div className="quantity-selection"><span>{t('store.quantity')}</span><div className="quantity-control"><Button icon={<MinusOutlined />} aria-label={t('store.quantity_minus')} disabled={draftQuantity <= 1} onClick={() => setDraftQuantity(value => value - 1)} /><InputNumber aria-label={t('store.quantity_title')} min={1} max={99} precision={0} controls={false} value={draftQuantity} onChange={value => setDraftQuantity(value ?? 1)} /><Button icon={<PlusOutlined />} aria-label={t('store.quantity_plus')} disabled={draftQuantity >= 99} onClick={() => setDraftQuantity(value => value + 1)} /></div></div>
        <div className="quantity-subtotal"><span>{t('price.reference_subtotal')}</span><strong>{money(quantityProduct.price * draftQuantity,quantityProduct.currency)}</strong></div>
        <Button type="primary" block aria-label={cart.items[quantityProduct.id] ? t('store.update_cart') : t('store.add_cart')} loading={savingQuantity} disabled={!canBookProduct(quantityProduct)||trip?.merchantId!==quantityProduct.merchantId} onClick={() => void confirmQuantity(quantityProduct)}>{cart.items[quantityProduct.id] ? t('store.update_cart') : t('store.add_cart')} <ShoppingCartOutlined /></Button></div>}
    </Drawer>
  </div>;
}
