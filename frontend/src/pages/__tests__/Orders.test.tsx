import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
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
      <Orders />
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

  it('saves a draft from the trip and internal alias without invoking formal order creation', async () => {
    const user = userEvent.setup();
    vi.stubGlobal('crypto',{randomUUID:()=> '00000000-0000-4000-8000-000000000111'});
    try {
      vi.mocked(merchantWorkflows.createDraft).mockResolvedValue({id:'draft',tripId:2000,bookable:true});
      renderOrders();
      const draft = await screen.findByText('Order drafts');
      const panel=within(draft.closest('.ant-card') as HTMLElement);
      const [trip,customer]=panel.getAllByRole('combobox');
      await within(trip).findByRole('option',{name:/Shanghai/});
      await user.selectOptions(trip,'2000');
      await user.selectOptions(customer,'new');
      await user.type(panel.getByRole('textbox',{name:'Customer name'}),'Offline example');
      await user.click(panel.getByRole('button',{name:'Save draft'}));
      await waitFor(()=>expect(merchantWorkflows.createDraft).toHaveBeenCalledWith({
        id:'00000000-0000-4000-8000-000000000111',tripId:2000,newAlias:'Offline example'
      }));
      expect(mockApi.createOrder).not.toHaveBeenCalled();
    } finally {vi.unstubAllGlobals();}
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
    expect(within(collapse).getByText('Matcha Kit · 1')).toBeInTheDocument();
  });

  it('asks for confirmation when the server marks an unpaid order as bound', async () => {
    mockApi.orders.mockResolvedValueOnce([{
      id: 3001, businessId: 'LEDGER-ONLY', customerId: 1001, tripId: 2000, status: 'CONFIRMED',
      paymentStatus: 'UNPAID', totalAmount: 3, bound: true,
      lines: [{id: 9, skuId: 'SKU', itemName: 'Tea', quantity: 2, unitPrice: 3}]
    }]);
    renderOrders();
    await screen.findByText('Tea · 1');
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
      status:'COMPLETED',settlementFrozen:true}]);
    renderOrders();
    await screen.findByText('Frozen');
    const panel=within(screen.getByText('Order drafts').closest('.ant-card') as HTMLElement);
    expect(within(panel.getAllByRole('combobox')[0]).queryByRole('option',{name:/Frozen/})).toBeNull();
    expect(merchantWorkflows.createDraft).not.toHaveBeenCalled();
  });
});
