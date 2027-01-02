import ProcurementDashboard from '../components/ProcurementDashboard';
import {ledgerStatusLabel, tripFreezeNotice} from '../components/tripFreezeNotice';
import { groupOrderAmounts } from '../components/OrderAmounts';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import ProcurementHUD from '../pages/ProcurementHUD';
import { BrowserRouter } from 'react-router-dom';
import { I18nProvider } from '../i18n';
import { api } from '../api';

vi.mock('antd', async () => {
    const antd = await vi.importActual<typeof import('antd')>('antd');
    return {
        ...antd,
        Grid: { ...antd.Grid, useBreakpoint: () => ({ md: true }) },
        Table: ({ dataSource = [] }: any) => <div>{dataSource.map((item: any) => item.businessId ?? item.category ?? '').join(' ')}</div>,
        Select: ({ options = [], onChange, value }: any) => (
            <select
                data-testid="trip-select"
                value={value}
                onChange={(event) => onChange?.(Number(event.target.value))}
            >
                {options.map((option: any) => (
                    <option key={option.value} value={option.value}>
                        {option.label}
                    </option>
                ))}
            </select>
        )
    };
});

vi.mock('../api', () => ({
    api: {
        trips: () => Promise.resolve([
            { id: 2000, agentId: 1, deliveryArea: 'Shanghai', deliveryDate: '2026-01-01', status: 'PUBLISHED', settlementFrozen: false, settlementFreezeStage: 'ACTIVE', settlementFreezeReason: '' }
        ]),
        procurementHud: () => Promise.resolve({
            tripId: 2000,
            totalEstimatedProfit: 20,
            currentPurchasedAmount: 80,
            currentFxRate: 1,
            referenceFxRate: 1,
            totalTripExpenses: 5,
            currentWeight: 6,
            currentVolume: 2,
            categoryCompletionPercent: {},
            partnerShares: [
                { partnerRole: 'PURCHASER', ratioPercent: 70, amount: 14 },
                { partnerRole: 'PROMOTER', ratioPercent: 30, amount: 6 }
            ]
        }),
        procurementExpenses: () => Promise.resolve([
            { id: 1, tripId: 2000, cost: 5, category: '停车费', createdAt: '2026-01-01T00:00:00' }
        ]),
        procurementReceipts: () => Promise.resolve([
            {
                id: 11,
                tripId: 2000,
                fileName: 'receipt-1.jpg',
                originalImageUrl: 'https://example.com/receipt.jpg',
                thumbnailUrl: 'https://example.com/receipt.jpg',
                processingStatus: 'READY_FOR_REVIEW',
                uploadedAt: '2026-01-01T00:00:00',
                updatedAt: '2026-01-01T00:00:00',
                reconciliationResult: {
                    recognitionMode: 'AI',
                    recognitionStatus: 'PENDING_MANUAL_REVIEW',
                    confidence: 0.91,
                    reviewStatus: 'PENDING_REVIEW',
                    trace: { activeProvider: 'ollama-compatible', model: 'llava', stage: 'LLM_STRUCTURING', attemptNo: 2 },
                    receiptItems: [{ name: 'Matcha Kit', quantity: 1, unitPrice: 50 }],
                    matchedOrderLines: [],
                    unmatchedReceiptItems: [{ name: 'Store item', quantity: 1, disposition: 'UNREVIEWED' }],
                    missingOrderedItems: [],
                    selfUseItems: []
                },
                rawRecognitionResult: { reviewStatus: 'PENDING_REVIEW' },
                manualReconciliationResult: {}
            }
        ]),
        procurementAuditLogs: () => Promise.resolve([
            {
                id: 1,
                tripId: 2000,
                actionType: 'EXPENSE_CREATE',
                operatorName: 'SYSTEM',
                originalValue: '{"cost":0}',
                modifiedValue: '{"cost":5}',
                previousHash: 'GENESIS',
                currentHash: 'abc',
                createdAt: '2026-01-01T00:00:00'
            }
        ]),
        customerBalanceLedger: () => Promise.resolve([
            {
                tripId: 2000,
                businessId: '20260117001',
                customerId: 1001,
                customerName: 'Chen Li',
                totalReceivable: 100,
                paidDeposit: 0,
                outstandingBalance: 100,
                amountDueThisTrip: 100,
                amountReceivedThisTrip: 0,
                amountPendingThisTrip: 100,
                balanceBeforeCarryForward: 5,
                balanceAfterCarryForward: -95,
                settlementStatus: 'PENDING_CONFIRMATION',
                deliveryStatus: 'PENDING_DELIVERY',
                deliveryAddressSummary: 'Shanghai Pudong Century Ave 88',
                settlementFrozen: false,
                settlementFreezeStage: 'ACTIVE',
                settlementFreezeReason: '',
                paymentRecords: [],
                orderLines: []
            }
        ]),
        createProcurementExpense: () => Promise.resolve({ id: 2, tripId: 2000, cost: 1, category: '运费', createdAt: '2026-01-01T00:00:00' }),
        manualReconcile: () => Promise.resolve({ skuId: 'prd-1000', fromBusinessId: '20260117001', toBusinessId: '20260117002', transferredQuantity: 1 }),
        exportProcurementSettlement: () => Promise.resolve(new Blob()),
        exportCustomerStatement: () => Promise.resolve(new Blob()),
        expenseReceiptPreview: () => Promise.resolve({ expenseId: 1, previewUrl: 'https://example.com/preview' }),
        procurementProfitSharing: () => Promise.resolve({
            tripId: 2000,
            purchaserRatioPercent: 70,
            promoterRatioPercent: 30,
            shares: [
                { partnerRole: 'PURCHASER', ratioPercent: 70, amount: 14 },
                { partnerRole: 'PROMOTER', ratioPercent: 30, amount: 6 }
            ]
        }),
        updateProcurementProfitSharing: () => Promise.resolve({
            tripId: 2000,
            purchaserRatioPercent: 70,
            promoterRatioPercent: 30,
            shares: []
        }),
        procurementLogistics: () => Promise.resolve([]),
        createProcurementLogistics: () => Promise.resolve({
            id: 1,
            tripId: 2000,
            trackingNumber: 'MOCK-1',
            channel: 'DOMESTIC',
            provider: 'MOCK',
            status: 'IN_TRANSIT',
            lastMessage: 'Package in transit',
            settlementReminderTriggered: false,
            lastCheckedAt: '2026-01-01T00:00:00'
        }),
        refreshProcurementLogistics: () => Promise.resolve({
            id: 1,
            tripId: 2000,
            trackingNumber: 'MOCK-1',
            channel: 'DOMESTIC',
            provider: 'MOCK',
            status: 'DELIVERED',
            lastMessage: 'Delivered',
            settlementReminderTriggered: true,
            lastCheckedAt: '2026-01-01T00:00:00'
        }),
        orders: () => Promise.resolve([
            {
                id: 3000,
                businessId: '20260117001',
                customerId: 1001,
                tripId: 2000,
                status: 'NEW',
                totalAmount: 100,
                lines: [{ skuId: 'prd-1000', itemName: 'Matcha Kit', quantity: 2, purchasedQuantity: 1, unitPrice: 50 }]
            }
        ]),
        getWallet: (partnerId: string) => Promise.resolve({
            partnerId,
            balance: partnerId === 'PURCHASER' ? 120 : 80,
            currency: 'CNY',
            updatedAt: '2026-01-01T00:00:00'
        }),
        getWalletTransactions: (partnerId: string) => Promise.resolve([
            {
                id: 1,
                partnerId,
                amount: 20,
                type: 'TRIP_PAYOUT',
                tripId: 2000,
                createdAt: '2026-01-01T00:00:00'
            }
        ]),
        procurementDeficitItems: () => Promise.resolve([
            {
                skuId: 'prd-1000',
                itemName: 'Matcha Kit',
                deficitQuantity: 1,
                completionPercent: 50,
                priority: 'CRITICAL',
                isTemporary: true,
                visibilityStatus: 'DRAFTER_ONLY'
            }
        ]),
        patchProduct: () => Promise.resolve({
            product: {
                id: 'prd-1000',
                name: { 'en-US': 'Matcha Kit' },
                basePrice: 50,
                mediaGallery: []
            },
            displayName: 'Matcha Kit',
            displayDescription: 'Updated'
        }),
        finalizeProcurementSettlement: () => Promise.resolve(undefined),
        uploadProcurementReceipts: () => Promise.resolve([]),
        saveProcurementReceipt: () => Promise.resolve({}),
        rerecognizeProcurementReceipt: () => Promise.resolve({}),
        recordOfflinePayment: () => Promise.resolve({}),
        procurementList: () => Promise.resolve([]),
        procurementDeliveryPreparations: () => Promise.resolve([
            {
                businessId: '20260117001',
                customerId: 1001,
                customerName: 'Chen Li',
                deliveryStatus: 'PENDING_DELIVERY',
                addressSummary: 'Shanghai Pudong Century Ave 88',
                contactName: 'Chen Li',
                contactPhone: '13800000001',
                latitude: 31.23,
                longitude: 121.47,
                totalPickItems: 1,
                pickedItems: 0
            }
        ]),
        procurementPickingChecklist: () => Promise.resolve([
            {
                businessId: '20260117001',
                customerId: 1001,
                customerName: 'Chen Li',
                deliveryStatus: 'PENDING_DELIVERY',
                addressSummary: 'Shanghai Pudong Century Ave 88',
                readyForDelivery: false,
                items: [{ skuId: 'prd-1000', itemName: 'Matcha Kit', orderedQuantity: 2, pickedQuantity: 1, checked: false, labels: ['SHORT_SHIPPED'] }]
            }
        ]),
        updateProcurementPickingChecklist: () => Promise.resolve({}),
        exportDeliveryPreparations: () => Promise.resolve(new Blob())
    }
}));

const choose = (name:string) => fireEvent.click(screen.getByRole('link',{name}));

describe('ProcurementHUD Component', () => {
    beforeEach(() => {
        window.localStorage.setItem('bobbuy_locale', 'en-US');
    });

    afterEach(() => {
        window.localStorage.removeItem('bobbuy_locale');
        window.history.replaceState(null,'','/');
    });

    it('localizes the settled trip lock and payment hint without service text', async () => {
        render(<I18nProvider><BrowserRouter><ProcurementDashboard fixedTrip={{
            id:2000, agentId:1, deliveryArea:'Shanghai', deliveryDate:'2026-01-01', executionDate:'2026-01-01',
            status:'SETTLED', settlementFrozen:true, settlementFreezeStage:'SETTLED_FROZEN',
            settlementFreezeReason:'Trip already settled and frozen.'
        }}/></BrowserRouter></I18nProvider>);
        choose('Finance');
        expect(await screen.findByText('This trip is frozen. Offline payment actions are read-only.')).toBeVisible();
        expect(screen.getByText('Trip locked')).toBeVisible();
        expect(screen.getByRole('button',{name:'Record Offline Payment'})).toBeDisabled();
        choose('Buy');
        choose('Receipts');
        expect(await screen.findByRole('button',{name:'Save reconciliation'})).toBeDisabled();
        expect(screen.getByRole('button',{name:'Choose receipts'})).toBeDisabled();
        choose('Finance');
        choose('Expenses');
        expect(await screen.findByRole('button',{name:'Choose receipt'})).toBeDisabled();
        expect(screen.queryByText(/SETTLED_FROZEN|Trip already settled and frozen/)).toBeNull();
    });

    it('localizes freeze stages and handles unexpected service values safely', () => {
        expect(tripFreezeNotice('zh-CN','DELIVERY_PENDING_SETTLEMENT',true)).toBe('待结算，行程已锁定');
        expect(tripFreezeNotice('zh-TW','SETTLED_FROZEN',true)).toBe('行程已鎖定');
        expect(tripFreezeNotice('ja-JP','CANCELLED',true)).toBe('行程は変更できません');
        expect(tripFreezeNotice('en-US','ACTIVE',false)).toBeNull();
        expect(tripFreezeNotice('en-US',undefined,true)).toBe('Trip locked');
        expect(tripFreezeNotice('en-US','UNKNOWN_CODE',true)).toBe('Trip locked');
        expect(tripFreezeNotice('en-US','UNKNOWN_CODE',false)).toBe('Status unconfirmed');
        expect(ledgerStatusLabel('en-US','PENDING_CONFIRMATION',key=>key)).toBe('billing.status.PENDING_CONFIRMATION');
        expect(ledgerStatusLabel('en-US','UNKNOWN_CODE',key=>key)).toBe('Status unconfirmed');
    });

    it('renders profit/load/reconcile sections', async () => {
        const walletRead = vi.spyOn(api, 'getWallet');
        const walletHistory = vi.spyOn(api, 'getWalletTransactions');
        render(
            <I18nProvider>
                <BrowserRouter>
                    <ProcurementHUD />
                </BrowserRouter>
            </I18nProvider>
        );

        expect(await screen.findByText(/Profit Insight|利润透视/i)).toBeInTheDocument();
        expect(await screen.findByText(/Purchased Weight|已采购重量/i)).toBeInTheDocument();
        expect(screen.queryByText('Export CSV')).toBeNull();
        choose('Buy');
        expect(screen.queryByText(/Profit Insight/i)).toBeNull();
        choose('Reconcile');
        expect(await screen.findByText(/Reconcile Detail|对账详情/i)).toBeVisible();
        choose('Receipts');
        expect(await screen.findByText(/Procurement Receipt Workbench|采购小票核销工作台/i)).toBeVisible();
        expect(await screen.findByText('Manual review needed')).toBeVisible();
        expect(document.body.textContent).not.toMatch(/READY_FOR_REVIEW|PENDING_MANUAL_REVIEW|ollama-compatible|LLM_STRUCTURING|attempt:|llava|2026-01-01T/);
        choose('Finance');
        expect(screen.queryByText('Manual review needed')).toBeNull();
        expect(await screen.findByText(/Customer Balance Ledger|客户结算/i)).toBeVisible();
        expect((await screen.findAllByText('20260117001')).length).toBeGreaterThan(0);
        choose('Expenses');
        expect((await screen.findAllByText(/Extra Expenses|额外支出列表/i)).length).toBeGreaterThan(0);
        choose('Ship');
        expect(await screen.findByText(/Picking Checklist|拣货确认清单/i)).toBeVisible();
        choose('Prepare delivery');
        expect(await screen.findByText(/Pending Delivery Customers|待配送客户列表/i)).toBeVisible();
        choose('History');
        expect(await screen.findByText(/Operation History|操作历史/i)).toBeVisible();
        expect(walletRead).not.toHaveBeenCalled();
        expect(walletHistory).not.toHaveBeenCalled();
        expect(screen.queryByText('Wallet Center')).not.toBeInTheDocument();
    });
    it('picks receipt images explicitly and keeps both file selections across task switches',async()=>{
        history.replaceState(null,'','/admin/procurement?section=receipts');
        const upload=vi.spyOn(api,'uploadProcurementReceipts');
        render(<I18nProvider><BrowserRouter><ProcurementHUD/></BrowserRouter></I18nProvider>);
        const pick=await screen.findByRole('button',{name:'Choose receipts'});
        const input=document.querySelector('input[type=file]') as HTMLInputElement;
        expect(input).not.toBeVisible();
        expect(input.multiple).toBe(true);
        const open=vi.spyOn(input,'click');
        fireEvent.click(pick);
        expect(open).toHaveBeenCalledOnce();
        const files=['tea.jpg','milk.jpg'].map(name=>new File(['test'],name,{type:'image/jpeg'}));
        fireEvent.change(input,{target:{files}});
        await screen.findByText('tea.jpg · milk.jpg');
        choose('Finance');
        choose('Expenses');
        await screen.findByRole('button',{name:'Choose receipt'});
        const single=document.querySelector('input[type=file]') as HTMLInputElement;
        expect(single.multiple).toBe(false);
        fireEvent.change(single,{target:{files:files.slice(0,1)}});
        await screen.findByText('Receipt image selected');
        choose('Buy');
        choose('Receipts');
        expect(await screen.findByText('tea.jpg · milk.jpg')).toBeVisible();
        expect(screen.getByRole('button',{name:'Upload procurement receipts'})).toBeEnabled();
        expect(upload).not.toHaveBeenCalled();
        choose('Finance');
        choose('Expenses');
        expect(await screen.findByText('Receipt image selected')).toBeVisible();
    });

    it('preserves deep links, drafts and active-task-only actions across a refresh',async()=>{
        history.replaceState(null,'','/admin/procurement?section=expenses&from=list');
        const create=vi.spyOn(api,'createProcurementExpense');
        const settle=vi.spyOn(api,'finalizeProcurementSettlement');
        render(<I18nProvider><BrowserRouter><ProcurementHUD/></BrowserRouter></I18nProvider>);
        fireEvent.change(await screen.findByPlaceholderText('e.g. Parking fee'),{target:{value:'Parking'}});
        choose('Shares');
        fireEvent.change(await screen.findByPlaceholderText('Purchaser Ratio'),{target:{value:'42'}});
        choose('Settle');
        expect(screen.queryByPlaceholderText('e.g. Parking fee')).toBeNull();
        expect(screen.getByText('Export CSV')).toBeVisible();
        expect(location.search).toContain('from=list');
        expect(location.search).toContain('section=settlement');
        await act(async()=>{window.dispatchEvent(new CustomEvent('procurement:reconciled',{detail:{tripId:2000}}));});
        choose('Shares');
        expect((await screen.findByPlaceholderText('Purchaser Ratio') as HTMLInputElement).value).toMatch(/^42/);
        choose('Expenses');
        expect(await screen.findByDisplayValue('Parking')).toBeVisible();
        choose('Overview');
        expect(screen.queryByText('Export CSV')).toBeNull();
        expect(create).not.toHaveBeenCalled();
        expect(settle).not.toHaveBeenCalled();
    });

});

const sample = Array.from({length:21}, (_,i) => ({
    id:i+1, businessId:'synthetic'+i, customerId:i%18+1, tripId:2000,
    currency:'JPY', status:i===0?'NEW':i===1?'CANCELLED':'CONFIRMED',
    totalAmount:i===20?7634:6700,
    lines:[{skuId:'test',itemName:'fruit',quantity:1,unitPrice:i===20?7634:6700}]
}));

it('replays 18 customers and separates 21 orders by status, currency and uncertain prices',()=>{
    const groups=groupOrderAmounts(sample);
    expect(new Set(sample.map(row=>row.customerId)).size).toBe(18);
    expect(groups.map(g=>[g.status,g.rows.length,g.rows.reduce((n,r)=>n+r.cents,0)])).toEqual([
        ['new',1,670000],['cancel',1,670000],['active',19,12823400]
    ]);
    expect(groups.flatMap(g=>g.rows).reduce((n,r)=>n+r.cents,0)).toBe(14163400);
    const extra={...sample[2],id:30,currency:'CNY',lines:[0,NaN,1.25].map(unitPrice=>({...sample[2].lines[0],unitPrice}))};
    expect(groupOrderAmounts([...sample,extra])[3].rows[0]).toMatchObject({pending:2,known:1,cents:125});
});

it('keeps orders during partial failure and ignores late results after scope change',async()=>{
    localStorage.setItem('bobbuy_locale','en-US');
    const [trip]=await api.trips();
    vi.spyOn(api,'trips').mockResolvedValueOnce([trip,{...trip,id:2001}]);
    let finish!: (value:Awaited<ReturnType<typeof api.procurementHud>>)=>void;
    const hud=await api.procurementHud(2000);
    vi.spyOn(api,'procurementHud').mockReturnValueOnce(new Promise(resolve=>{finish=resolve;})).mockRejectedValueOnce(new Error());
    const orders=vi.spyOn(api,'orders').mockResolvedValueOnce(sample).mockRejectedValueOnce(new Error());
    vi.spyOn(api,'procurementLogistics').mockRejectedValueOnce(new Error());
    render(<I18nProvider><BrowserRouter><ProcurementHUD/></BrowserRouter></I18nProvider>);
    const summary=await screen.findByText(/Active orders/);
    fireEvent.click(summary);
    expect(screen.getByText('7,634')).toBeVisible();
    choose('Ship');
    choose('Tracking');
    expect(await screen.findByText('Data unavailable')).toBeVisible();
    choose('Overview');
    fireEvent.change(screen.getAllByTestId('trip-select')[0],{target:{value:'2001'}});
    expect(screen.queryByText('7,634')).toBeNull();
    const card=screen.getByText('Order amounts by line').closest('.ant-card') as HTMLElement;
    expect(await within(card).findByText('Data unavailable')).toBeVisible();
    await act(async()=>finish(hud));
    expect(within(screen.getByText('Profit Insight').closest('.ant-card') as HTMLElement).getByText('Data unavailable')).toBeVisible();
    orders.mockResolvedValueOnce([]);
    fireEvent.click(within(card).getByText('Reload'));
    expect(await within(card).findByText('No orders')).toBeVisible();
    expect(orders).toHaveBeenLastCalledWith(2001);
    await waitFor(()=>expect(location.search).toContain('boardTrip=2001'));
    history.replaceState(null,'','/');
    vi.restoreAllMocks();
});
