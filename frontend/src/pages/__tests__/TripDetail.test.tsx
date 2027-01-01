import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, expect, it, vi } from 'vitest';
import { I18nProvider } from '../../i18n';
import { authorizedFetch } from '../../api';
import TripDetail from '../TripDetail';

vi.mock('../../api', () => ({ authorizedFetch: vi.fn() }));
const get = vi.mocked(authorizedFetch);
const response = (data: unknown, status = 200) => new Response(JSON.stringify({ data }), { status });
const trips = [{ id: 1, deliveryArea: 'North', status: 'PUBLISHED' }, { id: 2, deliveryArea: 'South', status: 'CANCELLED' }];
const show = (path: string) => render(<I18nProvider><MemoryRouter initialEntries={['/admin/trips/' + path]}>
  <Routes><Route path="/admin/trips/:tripId" element={<TripDetail />} /></Routes>
</MemoryRouter></I18nProvider>);

beforeEach(() => {
  localStorage.setItem('bobbuy_locale', 'en-US');
  get.mockReset();
});

it.each(['0', '2x', '9007199254740993', '03'])('rejects invalid id %s without fetching', id => {
  show(id);
  expect(screen.getByRole('alert')).toHaveTextContent('access denied');
  expect(get).not.toHaveBeenCalled();
});

it.each([200, 403])('does not fall through to another trip on denial %s', async status => {
  get.mockResolvedValue(response(trips, status));
  show('3');
  expect(await screen.findByRole('alert')).toHaveTextContent('access denied');
  expect(get).toHaveBeenCalledTimes(1);
});

it('isolates mismatched data and retries only the failed section', async () => {
  const user = userEvent.setup();
  get.mockResolvedValueOnce(response(trips)).mockResolvedValueOnce(response([{ tripId: 1 }]))
    .mockResolvedValueOnce(response([]));
  show('2?page=2&section=orders');
  expect(await screen.findByRole('alert')).toHaveTextContent('Data unavailable');
  expect(screen.getByText(/Read only/)).toBeVisible();
  expect(screen.getByRole('link', { name: 'Delivery' })).toHaveAttribute('href', '/admin/trips/2?page=2&section=delivery');
  await user.click(screen.getByRole('button'));
  expect(await screen.findByText('No orders')).toBeVisible();
  expect(get.mock.calls.map(([path]) => path)).toEqual(['/api/trips', '/api/orders?tripId=2', '/api/orders?tripId=2']);
});

it('keeps the section on switch and ignores a late response', async () => {
  const user = userEvent.setup();
  let finish!: (value: Response) => void;
  get.mockResolvedValueOnce(response(trips)).mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }))
    .mockResolvedValueOnce(response(trips)).mockResolvedValueOnce(response([{ itemName: 'Fresh', deficitQuantity: 2 }]));
  show('1?section=deficit');
  await user.click(await screen.findByText('Switch trip'));
  await user.click(screen.getByText(/South/));
  expect(await screen.findByText('Fresh')).toBeVisible();
  await act(async () => finish(response([{ itemName: 'Stale', deficitQuantity: 3 }])));
  expect(screen.queryByText('Stale')).toBeNull();
  expect(get.mock.calls[3][0]).toBe('/api/procurement/2/deficit');
});
