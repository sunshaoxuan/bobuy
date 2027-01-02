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
  expect(screen.getAllByRole('navigation')).toHaveLength(1);
  expect(screen.getByRole('link', { name: 'Ship' })).toHaveAttribute('href', '/admin/trips/2?page=2&section=delivery');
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

it.each(['deficit', 'picking'])('keeps same-name variants and hides technical SKU keys in %s', async section => {
  const items = ['250 g', '500 g', null].map((spec, i) => {
    const snapshot = spec && { itemName: 'Tea', itemNumber:'ITEM-77', spec, brand: 'Hills', packaging: 'Tin' };
    return {
      skuId: 'TEA-' + i, itemName: 'Tea', orderedQuantity: 3, pickedQuantity: 1, deficitQuantity: 2,
      snapshot, snapshots: snapshot ? [snapshot, ...(i === 0 ? [{ itemName: 'Tea', model: 'Spring' }] : [])] : []
    };
  });
  get.mockResolvedValueOnce(response(trips)).mockResolvedValueOnce(response(
    section === 'deficit' ? items : [{ businessId: 'M-1', items }]
  ));
  show('2?section=' + section);
  const rows = await screen.findAllByRole('article');
  expect(rows).toHaveLength(3);
  expect(document.body).not.toHaveTextContent(/TEA-|M-1/);
  expect(rows[0]).toHaveTextContent(/Hills.*Tea.*Tin.*250 g/);
  expect(rows[0]).toHaveTextContent('ITEM-77');
  if (section === 'deficit') expect(rows[0]).toHaveTextContent('Spring');
  expect(rows[1]).toHaveTextContent(/Hills.*Tea.*Tin.*500 g/);
  expect(rows[2]).toHaveTextContent(/Tea/);
});

it.each(['zh-CN','zh-TW','ja-JP','en-US'])('uses descriptive labels for generated, split and missing orders (%s)', async locale => {
  localStorage.setItem('bobbuy_locale',locale);
  const uuid = '119a502a-7029-408c-8d7f-af68468f54a0';
  const businessIds = ['draft-'+uuid, 'draft-'+uuid+'-split-70001-split-70002', 'multi-'+uuid, 'WEB-84321-'+uuid, '987654321'];
  const orders = businessIds.map((businessId,i)=>({
    id:93001+i, tripId:82731, customerId:84321, businessId, status:'NEW', currency:'JPY',
    merchantCustomerAlias:i<2?'Mika':' ',
    lines:[{skuId:uuid,itemName:i===2?'draft-Tea #42':i===3?uuid:i===4?'':'Tea',quantity:2,unitPrice:120}]
  }));
  get.mockResolvedValueOnce(response([{...trips[0],id:82731,deliveryDate:'2027-03-10'},trips[1]]))
    .mockResolvedValueOnce(response(orders));
  show('82731?section=orders');
  expect(await screen.findByRole('heading',{level:1})).toHaveTextContent('North 2027-03-10');
  const summary = await screen.findByText(/JPY/);
  await userEvent.click(summary.closest('summary')!);
  expect(summary.closest('summary')).toHaveTextContent('1,200');
  const rows = screen.getAllByRole('listitem');
  expect(rows).toHaveLength(5);
  expect(rows[0]).toHaveTextContent(/01MikaTea240/);
  expect(rows[1]).toHaveTextContent(/02MikaTea240/);
  expect(rows[2]).toHaveTextContent('draft-Tea #42');
  expect(rows[3]).toHaveTextContent(/未填写姓名|未填寫姓名|氏名未登録|Name unavailable/);
  expect(rows[4]).toHaveTextContent('240');
  expect(document.body).not.toHaveTextContent(/119a502a|split-|multi-|WEB-|987654321|82731|9300|84321/);
  expect(get.mock.calls[1][0]).toBe('/api/orders?tripId=82731');
});

it('keeps the 21 order total in a single disclosure and flags pending prices', async () => {
  const orders = Array.from({ length: 21 }, (_, i) => ({
    id: 40001 + i, tripId: 1, status: 'CONFIRMED', currency: 'JPY', merchantCustomerAlias: 'Mika',
    lines: [{ itemName: 'Tea', quantity: 1, unitPrice: i === 20 ? 7634 : 6700 }]
  }));
  orders[0].lines.push({ itemName: 'Cup', quantity: 1, unitPrice: 0 });
  get.mockResolvedValueOnce(response(trips)).mockResolvedValueOnce(response(orders));
  show('1?section=orders');
  const summary = (await screen.findByText(/JPY/)).closest('summary')!;
  expect(summary).toHaveTextContent('Orders: 21');
  expect(summary).toHaveTextContent('141,634');
  expect(summary.parentElement).not.toHaveAttribute('open');
  await userEvent.click(summary);
  expect(summary.parentElement).toHaveAttribute('open');
  expect(screen.getAllByRole('listitem')).toHaveLength(21);
  expect(screen.getAllByText(/Known amount/)).toHaveLength(1);
  expect(screen.getAllByText('6,700')).toHaveLength(20);
  expect(screen.getAllByText(/Prices to verify 1/)).toHaveLength(2);
  await userEvent.click(summary);
  expect(summary.parentElement).not.toHaveAttribute('open');
});

it('scopes the read-only label and does not count held or cancelled orders as awaiting confirmation', async () => {
  const rows = ['NEW','NEW','CANCELLED'].map((status,id) => ({id, status, tripId:1, held:id===1, lines:[]}));
  get.mockResolvedValueOnce(response(trips)).mockResolvedValueOnce(response(rows));
  show('1?page=2');
  expect(await screen.findByText('Orders awaiting confirmation · 1')).toBeVisible();
  expect(screen.getByText(/Read only/).closest('section')).toHaveAttribute('data-section','orders');
  expect(get).toHaveBeenCalledTimes(2);
});

it('does not infer zero from an unrecognized order status', async () => {
  get.mockResolvedValueOnce(response(trips)).mockResolvedValueOnce(response([{id:1,tripId:1,lines:[]}]));
  show('1');
  expect(await screen.findByText(/^Orders awaiting confirmation/)).not.toHaveTextContent('· 0');
  expect(screen.queryByText('Review by customer')).toBeNull();
});
