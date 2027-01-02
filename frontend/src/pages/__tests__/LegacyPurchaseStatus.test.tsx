import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { expect, it, vi } from 'vitest';
import { I18nProvider } from '../../i18n';
import MobileTrip from '../MobileTrip';

const { view, trips } = vi.hoisted(() => ({ view: vi.fn(), trips: vi.fn() }));
vi.mock('../../api', () => ({
  api: { trips }, tripCustomers: () => ({view}),
  merchantWorkflows: { profiles: async () => [{id:'a',alias:'Lin',profileNumber:'C1'}] }
}));
vi.mock('../MobilePurchases', () => ({default: ({children}: {children:React.ReactNode}) => children}));
vi.mock('../MobileReceipts', () => ({default: () => null}));
vi.mock('../../components/ProcurementDashboard', () => ({default: () => null}));

it.each([
  [[], 'No orders entered for this trip'],
  [[{order:{tripId:1,status:'CANCELLED',lines:[]}}], 'Nothing to purchase right now'],
  [null, 'Could not load purchasing data. Please retry.']
] as const)('distinguishes legacy purchase input %j', async (entries,label) => {
  localStorage.setItem('bobbuy_locale','en-US');
  const trip = {id:1,status:'PUBLISHED',deliveryArea:'Tokyo'};
  trips.mockResolvedValue([trip]);
  view.mockResolvedValue({trip,entries,members:['a'],categories:{},bookable:true,orderMode:'LEGACY'});
  render(<I18nProvider><MemoryRouter initialEntries={['/admin/procurement?trip=1&view=items']}>
    <MobileTrip/>
  </MemoryRouter></I18nProvider>);
  expect(await screen.findByText(label)).toBeVisible();
  if (!entries) expect(screen.queryByText(/No orders entered/)).toBeNull();
  else if (entries.length) expect(screen.getByText(/Use Work below/)).toBeVisible();
  else expect(await screen.findByText(/Use Entry below/)).toBeVisible();
});
