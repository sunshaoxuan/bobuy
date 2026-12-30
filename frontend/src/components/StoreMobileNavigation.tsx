import {Badge} from 'antd';
import {ArrowLeftOutlined, ShoppingCartOutlined} from '@ant-design/icons';
import {Link, useLocation} from 'react-router-dom';
import {useI18n} from '../i18n';
import {scopedPath} from '../storeNavigation';

export default function StoreMobileNavigation({quantity}: {quantity: number}) {
  const {t} = useI18n();
  const {pathname, search} = useLocation();
  const cart = pathname === '/cart' || pathname === '/checkout';
  const back = <><span className="browse-shortcut-icon"><ArrowLeftOutlined aria-hidden/></span>{t('mobile.back')}</>;
  return <nav className="browse-mobile-shortcuts" aria-label={t('browse.shortcuts')}>
    {pathname !== '/products' && <Link to={scopedPath('/products',search)}>{back}</Link>}
    <Link to={scopedPath('/cart',search)} className={cart?'active':undefined} aria-current={cart?'page':undefined}>
      <span className="browse-shortcut-icon"><Badge count={quantity} size="small"><ShoppingCartOutlined aria-hidden/></Badge></span>
      <span>{t('store.cart')}</span>
    </Link>
  </nav>;
}
