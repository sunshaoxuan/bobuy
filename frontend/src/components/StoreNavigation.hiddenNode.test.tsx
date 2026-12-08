import {render,screen,waitFor} from '@testing-library/react';
import {MemoryRouter} from 'react-router-dom';
import {I18nProvider,supportedLocales,translate} from '../i18n';
import StoreNavigation from './StoreNavigation';
import StoreMobileNavigation from './StoreMobileNavigation';

const role=vi.hoisted(()=>({isCustomer:true}));
vi.mock('../context/UserRoleContext',()=>({useUserRole:()=>role}));
beforeEach(()=>localStorage.clear());

it.each(supportedLocales)('shows only enabled, non-duplicate customer entries in %s',async locale=>{
  localStorage.setItem('bobbuy_locale',locale);
  render(<I18nProvider><MemoryRouter initialEntries={['/products']}><StoreNavigation nodes={[]} open onClose={vi.fn()} onNodeChange={vi.fn()} loading={false}/></MemoryRouter></I18nProvider>);
  await waitFor(()=>expect(document.querySelector('.browse-drawer .browse-links')).toBeInTheDocument());
  expect(screen.getByRole('link',{name:translate(locale,'store.catalog')})).toHaveAttribute('href','/products');
  for(const key of ['browse.bookable','browse.executed','store.account','rec.title'])
    expect(screen.queryByRole('link',{name:translate(locale,key)})).not.toBeInTheDocument();
});

it.each(supportedLocales)('keeps the mobile bottom shortcuts free of the account entry in %s',locale=>{
  localStorage.setItem('bobbuy_locale',locale);
  render(<I18nProvider><MemoryRouter initialEntries={['/products?node=7']}><StoreMobileNavigation quantity={2}/></MemoryRouter></I18nProvider>);
  const tabs = screen.getAllByRole('link');
  expect(tabs).toHaveLength(3);
  const destinations = [
    ['mobile.home', '/?node=7'],
    ['store.cart', '/cart?node=7'],
    ['mobile.browse', '/products?node=7'],
  ];
  destinations.forEach(([key, href], index) => {
    expect(tabs[index]).toHaveAccessibleName((key === 'store.cart' ? '2 ' : '') + translate(locale, key));
    expect(tabs[index]).toHaveAttribute('href', href);
  });
  expect(tabs.filter(tab => tab.getAttribute('aria-current') === 'page')).toEqual([tabs[2]]);
  expect(screen.queryByRole('link',{name:translate(locale,'store.account')})).not.toBeInTheDocument();
  expect(screen.queryByRole('link',{name:translate(locale,'mobile.me')})).not.toBeInTheDocument();
});

it.each([['zh-CN','活动邮报'],['zh-TW','活動郵報'],['en-US','Campaign Newsletter'],['ja-JP','キャンペーン便り']] as const)('names the campaign newsletter in %s', (locale,label)=>{
  expect(translate(locale,'rec.title')).toBe(label);
});
