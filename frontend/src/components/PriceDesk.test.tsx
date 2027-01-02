import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { authorizedFetch } from '../api';
import { I18nProvider } from '../i18n';
import PriceDesk from './PriceDesk';

vi.mock('../merchantOperation', () => ({ currentOwner: () => 'synthetic' }));
vi.mock('../api', () => ({ authorizedFetch: vi.fn() }));

it('labels price history locally while reading the original split allocation', async () => {
  localStorage.setItem('bobbuy_locale', 'en-US');
  const get = vi.mocked(authorizedFetch);
  const response = (data: unknown) => new Response(JSON.stringify({status: 'success', data}));
  const target = {orderId: 93001, lineId: 88881, allocationId: 'allocation-local'};
  const detail = {state: 'ESTIMATED', finalPrice: {source: 'ORDER_SNAPSHOT', amount: 6700}};
  get.mockResolvedValueOnce(response(true))
    .mockResolvedValueOnce(response({currency: 'JPY', rows: [
      {lineId: 88881, mode: 'PER_100G', grams: 250, detail, target}
    ]}))
    .mockResolvedValueOnce(response([789032, 789032, 789033].map((actor, i) => ({
      actor, revision: 44597+i, at: '2027-03-03T02:00:00Z', reason: 'Tea', evidence: {detail}
    }))));
  render(<I18nProvider><PriceDesk label="Mika · 2" order={{
    id: 93001, businessId: 'draft-local-split-93001', customerId: null, status: 'CONFIRMED',
    totalAmount: 6700, lines: [{id: 88881, skuId: 'internal-key', itemName: 'internal-key',
      itemNumber: 'ITEM-25', quantity: 1, unitPrice: 6700}]
  }}/></I18nProvider>);
  fireEvent.click(await screen.findByText('Review prices'));
  fireEvent.click(await screen.findByText('View details'));
  fireEvent.click(screen.getByRole('button', {name: 'Package total'}));
  fireEvent.click(screen.getByText('Price history'));
  expect(await screen.findByText('Operator in this list 2')).toBeVisible();
  expect(screen.getAllByText('Operator in this list 1')).toHaveLength(2);
  const drawer = screen.getByRole('dialog');
  expect(drawer).toHaveTextContent('Mika · 2');
  expect(drawer).toHaveTextContent('ITEM-25');
  expect(drawer).not.toHaveTextContent(/draft-|split-|internal-key|allocation-local|93001|88881|78903|4459/);
  expect(get.mock.calls.map(([url]) => url)).toEqual([
    '/api/merchant/share-prices/93001/enabled',
    '/api/merchant/share-prices/93001',
    '/api/merchant/share-prices/93001/88881/allocation-local'
  ]);
});
