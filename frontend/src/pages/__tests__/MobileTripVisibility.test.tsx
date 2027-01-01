import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { beforeEach, expect, it, vi } from 'vitest';
import { I18nProvider } from '../../i18n';
import { api, tripCustomers } from '../../api';
import MobileTrip from '../MobileTrip';

vi.mock('../../api', () => ({
  api: { trips: vi.fn(), deletedTrips: vi.fn(), deleteTrip: vi.fn() },
  tripCustomers: vi.fn(), merchantWorkflows: {}
}));
vi.mock('../../components/ProcurementDashboard', () => ({ default: () => null }));
const trip = { id: 72, agentId: 12, deliveryDate: '2025-10-21', executionDate: '2025-10-21',
  deliveryArea: 'Synthetic', status: 'COMPLETED', settlementFrozen: true };

function Location() {
  return <output>{useLocation().search}</output>;
}
function show() {
  render(<I18nProvider><MemoryRouter initialEntries={['/admin/procurement?trip=71&view=people']}>
    <MobileTrip/><Location/>
  </MemoryRouter></I18nProvider>);
}
beforeEach(() => {
  localStorage.setItem('bobbuy_locale', 'en-US');
  vi.clearAllMocks();
});
it('rejects an expired link without picking a replacement and keeps pending orders accessible on refusal', async () => {
  vi.mocked(api.trips).mockResolvedValue([trip]);
  vi.mocked(api.deleteTrip).mockRejectedValue(new Error('Settle outstanding orders first'));
  const user = userEvent.setup();
  show();
  await screen.findByText('Trip unavailable or access denied');
  expect(screen.getByText('?trip=71&view=people')).toBeVisible();
  expect(tripCustomers).not.toHaveBeenCalled();
  expect(screen.queryByRole('button', { name:'Cancel trip' })).toBeNull();
  await user.click(screen.getByRole('button', { name:'Delete' }));
  const dialog = await screen.findByRole('dialog');
  expect(dialog).toHaveTextContent('#72 · 2025-10-21 · Synthetic');
  await user.click(within(dialog).getByRole('button', { name:'Delete' }));
  await screen.findByText('Settle outstanding orders first');
  expect(api.deleteTrip).toHaveBeenCalledWith(72);
  expect(api.trips).toHaveBeenCalledOnce();
});
it('keeps restore accessible with no daily trips and never opens a deleted workspace', async () => {
  vi.mocked(api.trips).mockResolvedValue([]);
  vi.mocked(api.deletedTrips).mockResolvedValue([{...trip,id:71,status:'SETTLED'}]);
  const user = userEvent.setup();
  show();
  await screen.findByText('Trip unavailable or access denied');
  await user.click(screen.getByRole('button', {name:'Deleted'}));
  await screen.findByRole('button', {name:'Restore'});
  expect(screen.queryByRole('button', {name:/Synthetic/})).toBeNull();
  expect(tripCustomers).not.toHaveBeenCalled();
});
