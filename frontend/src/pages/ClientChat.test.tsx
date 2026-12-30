import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { I18nProvider } from '../i18n';
import ClientChat from './ClientChat';

vi.mock('antd', async () => ({
  ...await vi.importActual<typeof import('antd')>('antd'),
  Select: ({ value, options, onChange }: {
    value?: number; options: { value: number; label: string }[]; onChange: (id: number) => void;
  }) => <select value={value ?? ''} onChange={event => onChange(Number(event.target.value))}>
    {options.map(option => <option key={option.value} value={option.value}>{option.label}</option>)}
  </select>
}));

vi.mock('../components/ChatWidget', () => ({
  default: ({ orderId }: { orderId?: number }) => <output>Chat #{orderId}</output>
}));

afterEach(() => { vi.unstubAllGlobals(); });

it('selects a historical order conversation alongside a visible trip using customer history only', async () => {
  const visible = { id: 10, deliveryArea: 'Current', deliveryDate: '2026-12-30' };
  const history = { id: 20, deliveryArea: 'History', deliveryDate: '2025-01-01' };
  const responses: Record<string, unknown[]> = {
    '/api/customer/trips': [visible, history],
    '/api/customer/orders': [
      { id: 11, tripId: 10, businessId: 'CURRENT' },
      { id: 21, tripId: 20, businessId: 'ARCHIVE-A' },
      { id: 22, tripId: 20, businessId: 'ARCHIVE-B' }
    ]
  };
  const fetch = vi.fn(async (url: string) => Response.json({ status: 'success', data: responses[url] ?? [] }));
  vi.stubGlobal('fetch', fetch);
  render(<I18nProvider><ClientChat /></I18nProvider>);
  await screen.findByText('Chat #11');
  expect(fetch.mock.calls.map(([url]) => url).sort()).toEqual(Object.keys(responses).sort());
  const [orders, trips] = screen.getAllByRole('combobox');
  expect(screen.getByRole('option', { name: /History · 2025-01-01/ })).toHaveValue('20');
  fireEvent.change(trips, { target: { value: '20' } });
  await screen.findByText('Chat #21');
  expect(screen.getByRole('option', { name: /ARCHIVE-B/ })).toHaveValue('22');
  expect(screen.queryByRole('option', { name: /CURRENT/ })).toBeNull();
  fireEvent.change(orders, { target: { value: '22' } });
  await screen.findByText('Chat #22');
});
