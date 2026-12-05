import {Badge} from 'antd';
import {CompassOutlined, HomeOutlined, ShoppingCartOutlined, UserOutlined} from '@ant-design/icons';
import {Link, useLocation} from 'react-router-dom';
import {useI18n} from '../i18n';
import {scopedPath} from '../storeNavigation';

const entries = [
  ['/', 'mobile.home', HomeOutlined], ['/account', 'mobile.me', UserOutlined],
  ['/cart', 'store.cart', ShoppingCartOutlined], ['/products', 'mobile.browse', CompassOutlined],
] as const;

export default function StoreMobileNavigation({quantity}: {quantity: number}) {
  const {t} = useI18n();
  const {pathname, search} = useLocation();
  const onHome = pathname === '/' || pathname === '/products' && new URLSearchParams(search).get('view') === 'home';
  return <nav className="browse-mobile-shortcuts" aria-label={t('browse.shortcuts')}>
    {entries.map(([path, key, Icon]) => {
      const active = path === '/' ? onHome : path === '/products' ? !onHome && pathname === path
        : pathname === path || (path === '/cart' && pathname === '/checkout')
          || (path === '/account' && pathname.startsWith('/account/'));
      return <Link key={path} to={scopedPath(path, search)} className={active ? 'active' : undefined} aria-current={active ? 'page' : undefined}>
        <span className="browse-shortcut-icon">{path === '/cart' ? <Badge count={quantity} size="small"><Icon aria-hidden/></Badge> : <Icon aria-hidden/>}</span>
        <span>{t(key)}</span>
      </Link>;
    })}
  </nav>;
}
