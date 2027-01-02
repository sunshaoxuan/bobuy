import { render, screen, waitFor, fireEvent } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { I18nProvider } from '../i18n';
import Suppliers from './Suppliers';
import { api } from '../api';

vi.mock('../api', () => ({
  api: {
    suppliers: vi.fn(),
    createSupplier: vi.fn(),
    updateSupplier: vi.fn()
  }
}));

const mockApi = api as unknown as {
  suppliers: ReturnType<typeof vi.fn>;
  createSupplier: ReturnType<typeof vi.fn>;
  updateSupplier: ReturnType<typeof vi.fn>;
};

const supplierWithRules = {
  id: 'costco',
  name: { 'zh-CN': 'Costco', 'en-US': 'Costco Wholesale' },
  description: { 'zh-CN': 'Costco description' },
  contactInfo: 'contact@costco.com',
  onboardingRules: { itemNumberPattern: '5-6 digits only', preferredLanguage: 'ja' }
};

const supplierWithoutRules = {
  id: 'donki',
  name: { 'zh-CN': '唐吉诃德', 'en-US': 'Don Quijote' },
  description: {},
  onboardingRules: {}
};

const renderSuppliers = () =>
  render(
    <I18nProvider>
      <Suppliers />
    </I18nProvider>
  );

describe('Suppliers page', () => {
  beforeEach(() => {
    window.localStorage.setItem('bobbuy_locale', 'en-US');
    mockApi.suppliers.mockReset();
    mockApi.createSupplier.mockReset();
    mockApi.updateSupplier.mockReset();
    mockApi.suppliers.mockResolvedValue([supplierWithRules, supplierWithoutRules]);
  });

  it('renders supplier list and shows rules count badge', async () => {
    renderSuppliers();
    await waitFor(() => expect(mockApi.suppliers).toHaveBeenCalled());

    expect(await screen.findByText('Costco Wholesale')).toBeInTheDocument();
    expect(await screen.findByText('Don Quijote')).toBeInTheDocument();
    expect(screen.getByText('2 rules defined')).toBeInTheDocument();
  });

  it('shows a readable status for supplier with no onboarding rules', async () => {
    renderSuppliers();
    await waitFor(() => expect(mockApi.suppliers).toHaveBeenCalled());

    await screen.findByText('Costco Wholesale');
    const dashes = screen.getAllByText('No rules');
    expect(dashes.length).toBeGreaterThan(0);
  });

  it('does not crash when onboarding rules are missing (null/empty)', async () => {
    mockApi.suppliers.mockResolvedValueOnce([
      { id: 'test', name: { 'zh-CN': 'Test Supplier' }, onboardingRules: null },
      { id: 'test2', name: { 'zh-CN': 'Test2 Supplier' } }
    ]);
    renderSuppliers();

    expect(await screen.findByText('Test Supplier')).toBeInTheDocument();
    expect(await screen.findByText('Test2 Supplier')).toBeInTheDocument();
  });

  it('opens edit modal with existing onboarding rules pre-filled', async () => {
    renderSuppliers();
    await waitFor(() => expect(mockApi.suppliers).toHaveBeenCalled());

    await screen.findByText('Costco Wholesale');
    const editButtons = screen.getAllByRole('button', { name: /编辑|edit/i });
    fireEvent.click(editButtons[0]);

    const textarea = await screen.findByLabelText('Item number format');
    expect(textarea).toHaveValue('5-6 digits only');
  });

  it('submits structured onboarding rules when saving', async () => {
    mockApi.updateSupplier.mockResolvedValue({ ...supplierWithRules });
    mockApi.suppliers.mockResolvedValue([{...supplierWithRules,onboardingRules:{...supplierWithRules.onboardingRules, empty:'',enabled:false,flag:null}}]);

    renderSuppliers();
    await waitFor(() => expect(mockApi.suppliers).toHaveBeenCalled());

    await screen.findByText('Costco Wholesale');
    const editButtons = screen.getAllByRole('button', { name: /编辑|edit/i });
    fireEvent.click(editButtons[0]);

    const rulesTextarea = await screen.findByLabelText('Item number format');
    fireEvent.change(rulesTextarea, { target: { value: '8 digits' } });

    const okButton = screen.getByRole('button', { name: /save/i });
    fireEvent.click(okButton);

    await waitFor(() =>
      expect(mockApi.updateSupplier).toHaveBeenCalledWith(
        'costco',
        expect.objectContaining({
          onboardingRules: { itemNumberPattern: '8 digits', preferredLanguage: 'ja', empty:'',enabled:false,flag:null }
        })
      )
    );
  });

  it('edits advanced rules without overwriting text fields or losing typed values', async () => {
    const mixed = { preferredLanguage:null, active:false, count:0, note:'', items:[1,null,{ok:true}] };
    mockApi.suppliers.mockResolvedValue([{ ...supplierWithRules, onboardingRules:{...mixed, itemNumberPattern:'5 digits'} }]);
    renderSuppliers();
    fireEvent.click(await screen.findByRole('button',{name:/edit Costco Wholesale/i}));
    expect(screen.queryByLabelText('Other rules (JSON object)')).toBeNull();
    fireEvent.click(screen.getByRole('button',{name:/Advanced rules/}));
    const extra = screen.getByLabelText('Other rules (JSON object)');
    expect(JSON.parse((extra as HTMLTextAreaElement).value)).toEqual(mixed);
    const save = screen.getByRole('button',{name:/save/i});
    fireEvent.change(extra,{target:{value:'{"itemNumberPattern":"conflict"}'}});
    fireEvent.click(save);
    await screen.findByText('Check the format and remove fields already shown above.');
    expect(mockApi.updateSupplier).not.toHaveBeenCalled();
    const updated = {...mixed, nested:{limit:10,units:['kg','g']}};
    fireEvent.change(extra,{target:{value:JSON.stringify(updated)}});
    fireEvent.click(save);
    await waitFor(()=>expect(mockApi.updateSupplier).toHaveBeenCalledWith('costco',
      expect.objectContaining({onboardingRules:{...updated,itemNumberPattern:'5 digits'}})));
  });

  it('creates a new supplier with onboarding rules', async () => {
    const user = userEvent.setup();
    mockApi.createSupplier.mockResolvedValue({
      id: 'newsupp',
      name: { 'zh-CN': '新供应商', 'en-US': 'New Supplier' },
      onboardingRules: { itemNumberPattern: '6 digits' }
    });
    mockApi.suppliers.mockResolvedValue([]);

    renderSuppliers();
    await waitFor(() => expect(mockApi.suppliers).toHaveBeenCalled());

    fireEvent.click(screen.getByRole('button', { name: /add supplier/i }));

    expect(screen.queryByPlaceholderText('e.g. costco')).toBeNull();
    await user.type(screen.getByPlaceholderText('e.g. Costco'), '新供应商');
    const rulesTextarea = screen.getByLabelText('Item number format');
    fireEvent.change(rulesTextarea, { target: { value: '6 digits' } });

    fireEvent.click(screen.getByRole('button', { name: /save/i }));

    await waitFor(() =>
      expect(mockApi.createSupplier).toHaveBeenCalledWith(
        expect.objectContaining({
          id: expect.any(String),
          onboardingRules: { itemNumberPattern: '6 digits' }
        })
      )
    );
  });
});
