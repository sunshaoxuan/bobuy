import './visual-home.css';
import MerchantOperationNotice from './components/MerchantOperationNotice';
import {deviceRegionRevision,subscribeDeviceRegion} from './storefrontRegion';
import BrandLogo from './components/BrandLogo';
import SiteMetadata from './components/SiteMetadata';
import { lazy, Suspense, useState, useSyncExternalStore } from 'react';
import { Button, Drawer, Menu, Spin, Tooltip } from 'antd';
import { MenuOutlined, LogoutOutlined, AppstoreOutlined, CalendarOutlined, ShoppingOutlined, InboxOutlined, ScanOutlined, CheckSquareOutlined, TagsOutlined, TeamOutlined, ShopOutlined, ArrowUpOutlined } from '@ant-design/icons';
import { Link, Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { useUserRole } from './context/UserRoleContext';
import Storefront from './pages/Storefront';
import './storefront.css';
import './merchant.css';
import './admin-workspace.css';
import { useI18n } from './i18n';
import LanguageSwitcher from './components/LanguageSwitcher';
import LegacyProductRoute from './components/LegacyProductRoute';
import {ForgotPassword,ResetPassword} from './pages/PasswordRecovery';

const Dashboard = lazy(() => import('./pages/Dashboard'));
const TripDetail = lazy(() => import('./pages/TripDetail'));
const Trips = lazy(() => import('./pages/Trips'));
const Orders = lazy(() => import('./pages/Orders'));
const OrderDesk = lazy(() => import('./pages/OrderDesk'));
const ProcurementHUD = lazy(() => import('./pages/ProcurementHUD'));
const PickingMaster = lazy(() => import('./pages/PickingRoute'));
const ProductArchive = lazy(() => import('./pages/ProductArchive'));
const ProductMarkers = lazy(() => import('./pages/ProductMarkers'));
const Recommendations = lazy(() => import('./pages/Recommendations'));
const RegionalShelves = lazy(() => import('./pages/RegionalShelves'));
const Suppliers = lazy(() => import('./pages/Suppliers'));
const MerchantCustomers = lazy(() => import('./pages/MerchantCustomers'));
const ZenAuditView = lazy(() => import('./pages/ZenAuditView'));
const LoginPage = lazy(() => import('./pages/LoginPage'));
const Users = lazy(() => import('./pages/Users'));
const MailSettings = lazy(() => import('./pages/MailSettings'));
const Currencies = lazy(() => import('./pages/Currencies'));
const GeographicAreas = lazy(() => import('./pages/GeographicAreas'));
const CategoryPathImport = lazy(() => import('./pages/CategoryPathImport'));
const CategoryTreeManagement = lazy(() => import('./pages/CategoryTreeManagement'));
const LiveCarts = lazy(() => import('./pages/LiveCarts'));
const SupportWorkspace = lazy(() => import('./pages/SupportWorkspace'));
const MemoryAdmin = lazy(() => import('./pages/MemoryAdmin'));

const adminPages = [
  ['dashboard', 'nav.dashboard', Dashboard, AppstoreOutlined], ['trips', 'nav.trips', Trips, CalendarOutlined], ['orders', 'nav.orders', Orders, ShoppingOutlined],
  ['order-desk', 'nav.order_desk', OrderDesk, ScanOutlined], ['procurement', 'nav.procurement', ProcurementHUD, InboxOutlined],
  ['live-carts', 'nav.live_carts', LiveCarts, ShoppingOutlined],
  ['support', 'support.workspace', SupportWorkspace, InboxOutlined],
  ['picking', 'nav.picking', PickingMaster, CheckSquareOutlined], ['products', 'products.title', ProductArchive, TagsOutlined],
  ['product-markers', 'marker.title', ProductMarkers, TagsOutlined],
  ['category-path-import', 'categoryImport.title', CategoryPathImport, TagsOutlined],
  ['category-tree', 'categoryTree.title', CategoryTreeManagement, TagsOutlined],
  ['recommendations', 'rec.title', Recommendations, ShopOutlined],
  ['suppliers', 'nav.suppliers', Suppliers, ShopOutlined], ['regional-shelves', 'region.title', RegionalShelves, ShopOutlined], ['customers', 'nav.customers', MerchantCustomers, TeamOutlined],
  ['basic-data/currencies', 'currency.title', Currencies, TagsOutlined],
  ['basic-data/geographic-areas', 'geo.title', GeographicAreas, TagsOutlined]
] as const;

function Admin({passwordResetToken}:{passwordResetToken:string}) {
  const { isAuthenticated, isMerchant, logout, user } = useUserRole();
  const { t } = useI18n();
  const location = useLocation();
  const [open, setOpen] = useState(false);
  const pages = [...(isMerchant ? adminPages : []), ...(user?.platformAdmin&&!isMerchant?adminPages.filter(([path])=>path==='products'||path==='category-path-import'||path==='category-tree'):[]), ...(user?.platformAdmin ? [['users', 'accounts.title', Users, TeamOutlined] as const, ['settings', 'ai.settings_title', MailSettings, TagsOutlined] as const, ['support-memory', 'memory.admin_title', MemoryAdmin, InboxOutlined] as const] : [])];
  const menuItems = pages.filter(([path]) => !path.startsWith('basic-data/')).map(([path, label, , Icon]) => ({
    key: `/admin/${path}`, icon: <Icon />, label: <Link to={`/admin/${path}`} onClick={() => setOpen(false)}>{t(label)}</Link>
  }));
  const tripDetail = /^\/admin\/trips\/[^/]+\/?$/.test(location.pathname);
  const menuPath = tripDetail ? '/admin/trips' : location.pathname;
  const menu = <Menu mode="inline" selectedKeys={[menuPath]} items={[...menuItems, ...(isMerchant ? [{
    type: 'group' as const, key: 'basic-data', label: t('nav.basic_data'), children: [{
      key: '/admin/basic-data/currencies', icon: <TagsOutlined />, label: <Link to="/admin/basic-data/currencies" onClick={() => setOpen(false)}>{t('currency.title')}</Link>
    },{
      key: '/admin/basic-data/geographic-areas', icon: <TagsOutlined />, label: <Link to="/admin/basic-data/geographic-areas" onClick={() => setOpen(false)}>{t('geo.title')}</Link>
    }]
  }] : [])]} />;
  if (!isAuthenticated) {
    if (location.pathname === '/admin/forgot-password') return <ForgotPassword surface="admin" />;
    if (location.pathname === '/admin/reset-password') return <ResetPassword surface="admin" token={passwordResetToken} />;
    return <LoginPage />;
  }
  if (tripDetail && !isMerchant) return <div role="alert">{t('tripDetail.denied')}</div>;
  if (!isMerchant && !user?.platformAdmin) return <Navigate to="/" replace />;
  const brand = <Link className="merchant-brand" to="/admin"><BrandLogo/></Link>;
  const current = pages.find(([path]) => menuPath === `/admin/${path}`);
  return <div className="merchant-shell">
    <aside className="merchant-sidebar">{brand}<div className="merchant-nav-label">{t('admin.workspace')}</div>{menu}
      <div className="merchant-identity"><span className="merchant-avatar"><ShopOutlined /></span><div><strong>{user?.name}</strong><small>{t('admin.merchant')}</small></div></div>
    </aside>
    <div className="merchant-workspace"><header className="merchant-header"><Button className="merchant-menu-toggle" icon={<MenuOutlined />} aria-label={t('app.open_menu')} onClick={() => setOpen(true)} />
      <div className="merchant-breadcrumb"><span>{t('admin.workspace')}</span>{current?.[0]!=='products'&&<span>/</span>}<Link className="merchant-mobile-brand" to="/admin"><BrandLogo compact/></Link>{current?.[0].startsWith('basic-data/')&&<><span>{t('nav.basic_data')}</span><span>/</span></>}{current?.[0]!=='products'&&<strong>{tripDetail ? t('home.trip') : current ? t(current[1]) : t('zen_audit.scroll_title')}</strong>}</div>
      <div className="merchant-header-tools"><LanguageSwitcher /><Tooltip title={t('admin.storefront')}><Link className="merchant-store-link" to="/" aria-label={t('admin.storefront')}><ShopOutlined /><span>{t('admin.storefront')}</span><ArrowUpOutlined rotate={45} /></Link></Tooltip>
      <Tooltip title={t('auth.logout')}><Button className="merchant-header-logout" icon={<LogoutOutlined />} aria-label={t('auth.logout')} onClick={() => void logout()} /></Tooltip></div></header>
    <main className="merchant-content" data-workspace={tripDetail ? 'trip-detail' : current?.[0] ?? 'audit'}>
      {isMerchant && <MerchantOperationNotice key={user?.id} />}
      <Routes><Route index element={<Navigate to={user?.platformAdmin ? 'users' : 'dashboard'} replace />} />
        {isMerchant && <Route path="trips/:tripId" element={<TripDetail key={user?.id} />} />}
        {pages.map(([path, , Page]) => <Route key={path} path={path} element={<Page />} />)}
        <Route path="stock-master" element={<LegacyProductRoute/>}/><Route path="deleted-products" element={<LegacyProductRoute deleted/>}/>
        {isMerchant&&<><Route path="basic-data" element={<Navigate to="currencies" replace />} /><Route path="currencies" element={<Navigate to="/admin/basic-data/currencies" replace />} /></>}
        <Route path="audit/:tripId" element={<ZenAuditView />} />
        <Route path="*" element={<Navigate to="/admin" replace />} /></Routes>
    </main></div>
    <Drawer className="merchant-drawer" title={brand} placement="left" width={280} open={open} onClose={() => setOpen(false)}>{menu}<div className="merchant-drawer-store-link"><Link className="merchant-store-link" to="/" onClick={()=>setOpen(false)}><ShopOutlined/><span>{t('admin.storefront')}</span></Link></div>
      <div className="merchant-identity"><span className="merchant-avatar"><ShopOutlined /></span><div><strong>{user?.name}</strong><small>{t('admin.merchant')}</small></div><Tooltip title={t('auth.logout')}><Button icon={<LogoutOutlined />} aria-label={t('auth.logout')} onClick={() => void logout()} /></Tooltip></div>
    </Drawer>
  </div>;
}

export default function App({passwordResetToken=''}:{passwordResetToken?:string}) {
  const regionRevision = useSyncExternalStore(subscribeDeviceRegion, deviceRegionRevision, deviceRegionRevision);
  return <><SiteMetadata /><Suspense fallback={<div className="store-loading"><Spin /></div>}>
    <Routes><Route path="/admin/*" element={<Admin passwordResetToken={passwordResetToken} />} /><Route path="/*" element={<Storefront key={regionRevision} passwordResetToken={passwordResetToken} />} /></Routes>
  </Suspense></>;
}
