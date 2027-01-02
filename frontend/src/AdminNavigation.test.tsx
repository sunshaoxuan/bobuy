import {render, screen, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {MemoryRouter} from 'react-router-dom';
import {expect, it, vi} from 'vitest';
import {I18nProvider} from './i18n';
import AdminNavigation from './AdminNavigation';

it('shows only granted sections and switches a single disclosure without navigating', async () => {
  const user = userEvent.setup();
  const navigate = vi.fn();
  const pages = [
    ['dashboard','nav.dashboard',null,'home'],
    ['trips','nav.trips',null,'operations'],
    ['products','products.title',null,'catalog']
  ] as const;
  render(<I18nProvider><MemoryRouter>
    <AdminNavigation pages={pages} label="Workspace" current="/admin/trips" onNavigate={navigate}/>
  </MemoryRouter></I18nProvider>);
  const nav = within(screen.getByRole('navigation'));
  const [operations,catalog] = nav.getAllByRole('button');
  expect(nav.getAllByRole('button')).toHaveLength(2);
  expect(operations).toHaveAttribute('aria-expanded','true');
  expect(nav.getByRole('link',{current:'page'})).toHaveAttribute('href','/admin/trips');
  await user.click(catalog);
  expect(operations).toHaveAttribute('aria-expanded','false');
  expect(catalog).toHaveAttribute('aria-expanded','true');
  expect(nav.getAllByRole('link').map(link=>link.getAttribute('href'))).toEqual(['/admin/dashboard','/admin/products']);
  await user.keyboard('{Enter}');
  expect(nav.getAllByRole('link')).toHaveLength(1);
  expect(navigate).not.toHaveBeenCalled();
  await user.click(nav.getByRole('link'));
  expect(navigate).toHaveBeenCalledOnce();
});
