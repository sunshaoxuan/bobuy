import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {createMemoryRouter,RouterProvider} from 'react-router-dom';
import Orders from '../Orders';
import { I18nProvider } from '../../i18n';
import { api, merchantWorkflows } from '../../api';
import { message } from 'antd';
import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('antd', async () => {
  const antd = await vi.importActual<typeof import('antd')>('antd');
  return {
    ...antd,
    message: {
      success: vi.fn(),
      error: vi.fn()
    },
    Select: ({ value, onChange, options = [], disabled, placeholder }: any) => (
      <select
        aria-label={placeholder ?? 'select'}
        value={value}
        onChange={(event) => onChange?.(options.find((option: {value: unknown})=>String(option.value)===event.target.value)?.value)}
        disabled={disabled}
      >
        <option value="" disabled>
          {placeholder ?? 'select'}
        </option>
        {options.map((option: { value: string; label?: string }) => (
          <option key={option.value} value={option.value}>
            {option.label ?? option.value}
          </option>
        ))}
      </select>
    ),
    InputNumber: ({ value, onChange, ...props }: any) => {
      const safeValue = Number.isFinite(value) ? value : '';
      return (
        <input
          type="number"
          value={safeValue}
          onChange={(event) => {
            const next = event.target.value;
            onChange?.(next === '' ? undefined : Number(next));
          }}
          {...props}
        />
      );
    },
    Collapse: ({ items = [] }: any) => (
      <div data-testid="collapse">
        {items.map((item: any) => (
          <div key={item.key}>
            <div>{item.label}</div>
            <div>{item.children}</div>
          </div>
        ))}
      </div>
    ),
    Table: ({ dataSource = [], locale }: any) => (
      <div data-testid="table">
        {dataSource.length === 0 ? locale?.emptyText : null}
      </div>
    )
  };
});

vi.mock('../../api', () => ({
  api: {
    trips: vi.fn(),
    orders: vi.fn(),
    unassignedOrders: vi.fn(),
    createOrder: vi.fn()
  },
  merchantWorkflows: {profiles: vi.fn(), drafts: vi.fn(), createDraft: vi.fn(), reassignOrder: vi.fn()},
  storefrontApi:{customers:vi.fn().mockResolvedValue([])}
}));

const mockApi = api as unknown as {
  trips: ReturnType<typeof vi.fn>;
  orders: ReturnType<typeof vi.fn>;
  unassignedOrders: ReturnType<typeof vi.fn>;
  createOrder: ReturnType<typeof vi.fn>;
};

const renderOrders = () =>
  render(
    <I18nProvider>
      <RouterProvider router={createMemoryRouter([{path:'/',element:<Orders/>}])}/>
    </I18nProvider>
  );

describe('Orders page', () => {
  beforeEach(() => {
    window.localStorage.setItem('bobbuy_locale', 'en-US');
    mockApi.trips.mockReset();
    mockApi.orders.mockReset();
    mockApi.unassignedOrders.mockReset();
    mockApi.createOrder.mockReset();
    (message.success as ReturnType<typeof vi.fn>).mockReset();
    (message.error as ReturnType<typeof vi.fn>).mockReset();

    mockApi.trips.mockResolvedValue([
      {
        id: 2000,
        agentId: 1000,
        deliveryArea: 'Shanghai',
        deliveryDate: '2099-02-01',



        status: 'PUBLISHED',
        settlementFrozen: false,
        settlementFreezeStage: 'ACTIVE',
        settlementFreezeReason: ''
      }
    ]);
    mockApi.orders.mockResolvedValue([]);
    mockApi.unassignedOrders.mockResolvedValue([]);
    vi.mocked(merchantWorkflows.profiles).mockResolvedValue([]);
    vi.mocked(merchantWorkflows.drafts).mockResolvedValue([]);
    vi.mocked(merchantWorkflows.createDraft).mockReset();
  });

  it('offers one create order action and a secondary drafts action', async () => {
    renderOrders();
    const entry=await screen.findByRole('button',{name:'Create order'});
    const panel=within(entry.closest('.ant-card') as HTMLElement);
    expect(screen.queryByText('Batch Actions')).toBeNull();
    expect(panel.getAllByRole('button')).toHaveLength(2);
    expect(panel.getByRole('button',{name:'Drafts'})).toBeVisible();
    expect(panel.queryByRole('combobox')).toBeNull();
    expect(merchantWorkflows.createDraft).not.toHaveBeenCalled();
    expect(mockApi.createOrder).not.toHaveBeenCalled();
  });

  it('renders order header and line items when data is available', async () => {
    mockApi.orders.mockResolvedValueOnce([
      {
        id: 3000,
        businessId: 'BIZ-001',
        customerId: 1001,
        tripId: 2000,
        status: 'CONFIRMED',
        totalAmount: 65,
        lines: [
          { id: 1, skuId: 'SKU001', itemName: 'Matcha Kit', quantity: 2, unitPrice: 32.5 }
        ]
      }
    ]);

    renderOrders();
    await waitFor(() => expect(mockApi.orders).toHaveBeenCalledWith(2000));

    const collapse = await screen.findByTestId('collapse');
    expect(screen.getByText('Batch Actions').closest('details')).not.toHaveAttribute('open');
    expect(within(collapse).getByText('Order · 1')).toBeInTheDocument();
    expect(within(collapse).getByText('Matcha Kit × 2')).toBeInTheDocument();
  });

  it('asks for confirmation when the server marks an unpaid order as bound', async () => {
    mockApi.orders.mockResolvedValueOnce([{
      id: 3001, businessId: 'LEDGER-ONLY', customerId: 1001, tripId: 2000, status: 'CONFIRMED',
      paymentStatus: 'UNPAID', totalAmount: 3, bound: true,
      lines: [{id: 9, skuId: 'SKU', itemName: 'Tea', quantity: 2, unitPrice: 3}]
    }]);
    renderOrders();
    await screen.findByText('Order · 1');
    expect(screen.queryByRole('checkbox',{name:'Split selected quantities'})).toBeNull();
    fireEvent.click(screen.getByRole('button',{name:'Move order'}));
    fireEvent.click(screen.getByRole('checkbox', {name: 'Split selected quantities'}));
    expect(screen.getByRole('checkbox', {name: 'Keep payment and vouchers on this order'})).toBeInTheDocument();
    fireEvent.click(within(screen.getByTestId('collapse')).getByRole('button',{name:'Cancel'}));
    expect(screen.queryByRole('checkbox',{name:'Split selected quantities'})).toBeNull();
  });

  it.each([['SETTLED',false],['CANCELLED',false],['CONFIRMED',true]] as const)(
    'hides trip adjustment for %s with freeze %s',async(status,settlementFrozen)=>{
      mockApi.trips.mockReset().mockResolvedValue([{id:2000,agentId:1000,deliveryDate:'2099-02-01',status:'PUBLISHED',settlementFrozen}]);
      mockApi.orders.mockResolvedValue([{id:9,businessId:'A',tripId:2000,status,lines:[]}]);
      renderOrders();
      await screen.findByText('Order · 1');
      expect(screen.queryByRole('button',{name:'Move order'})).toBeNull();
      expect(screen.queryByRole('checkbox',{name:'Split selected quantities'})).toBeNull();
    });

  it('loads unassigned orders from the merchant trip filter', async () => {
    const user = userEvent.setup();
    mockApi.unassignedOrders.mockResolvedValueOnce([{
      id: 4, businessId: 'PARKED', customerId: 1, status: 'NEW', paymentStatus: 'UNPAID', totalAmount: 1, lines: []
    }]);
    renderOrders();
    await user.selectOptions(await screen.findByRole('combobox', {name: 'Select a trip'}), '-1');
    await waitFor(() => expect(mockApi.unassignedOrders).toHaveBeenCalled());
    expect(await screen.findByText('Order · 1')).toBeInTheDocument();
  });

  it('does not offer a completed trip as a draft destination', async () => {
    mockApi.trips.mockResolvedValueOnce([{id:2000,deliveryArea:'Frozen',deliveryDate:'2099-02-01',
      status:'COMPLETED',settlementFrozen:true,settlementFreezeStage:'DELIVERY_PENDING_SETTLEMENT',
      settlementFreezeReason:'Delivery completed; operational changes are frozen pending settlement.'}]);
    renderOrders();
    expect(await screen.findByText('Delivered')).toBeVisible();
    expect(screen.getByRole('combobox',{name:'Select a trip'})).toHaveDisplayValue('Frozen · 2099-02-01');
    expect(screen.getByText('Awaiting settlement. Trip locked.')).toBeVisible();
    expect(screen.queryByText(/DELIVERY_PENDING_SETTLEMENT|operational changes/)).toBeNull();
    fireEvent.click(screen.getByRole('button',{name:'Create order'}));
    const panel=within(await screen.findByRole('dialog'));
    expect(panel.getByRole('option',{name:'No trip',selected:true})).toBeInTheDocument();
    expect(panel.queryByRole('option',{name:/Frozen/})).toBeNull();
    expect(merchantWorkflows.createDraft).not.toHaveBeenCalled();
  });
});
