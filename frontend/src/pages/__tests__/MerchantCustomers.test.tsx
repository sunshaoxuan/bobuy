import {createMemoryRouter,RouterProvider} from 'react-router-dom';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import MerchantCustomers from '../MerchantCustomers';
import MerchantDraftPanel from '../../components/MerchantDraftPanel';
import { merchantWorkflows, storefrontApi, type MerchantProfile, type Trip } from '../../api';
import { I18nProvider } from '../../i18n';

// As in Orders.test, avoid jsdom parsing unsupported Ant Design option selectors.
vi.mock('antd', async () => ({
  ...await vi.importActual<typeof import('antd')>('antd'),
  Select: ({ id, value, onChange, options, 'aria-label': label }: {
    id?: string; value?: string | number; onChange: (value: string | number) => void;
    options: { value: string | number; label: string }[]; 'aria-label'?: string;
  }) => <select id={id} aria-label={label} value={value ?? ''}
    onChange={event => onChange(options.find(option => String(option.value) === event.target.value)!.value)}>
    <option value="" disabled />
    {options.map(option => <option key={option.value} value={option.value}>{option.label}</option>)}
  </select>
}));

const profile: MerchantProfile = {
  id: '8b16cbfd-c0a3-421b-b218-088e2b39b450', profileNumber: 'C000025', alias: 'Sam',
  addresses: [], socials: [], phone: null
};
const page = () => render(<I18nProvider><MerchantCustomers /></I18nProvider>);
const click = (name: RegExp) => fireEvent.click(screen.getByRole('button', { name }));
const change = (name: RegExp, value: string) => fireEvent.change(screen.getByLabelText(name), { target: { value } });
async function choose(label: RegExp, text: string) {
  const option = await screen.findByRole('option', { name: text });
  fireEvent.change(screen.getByRole('combobox', { name: label }), { target: { value: (option as HTMLOptionElement).value } });
}

beforeEach(() => {
  vi.spyOn(merchantWorkflows, 'profiles').mockResolvedValue([]);
  vi.spyOn(storefrontApi, 'customers').mockResolvedValue([]);
});
afterEach(() => { vi.restoreAllMocks(); });

it('validates, retains failed input and reuses the creation ID, then edits and clears details across reloads', async () => {
  const create = vi.spyOn(merchantWorkflows, 'createProfile').mockRejectedValueOnce(new Error('offline'))
    .mockResolvedValue(profile);
  const update = vi.spyOn(merchantWorkflows, 'updateProfile').mockImplementation(async (id, fields) => {
    const row = { ...profile, id, ...fields };
    vi.mocked(merchantWorkflows.profiles).mockResolvedValue([row]);
    return row;
  });
  const first = page();
  expect(await screen.findByText('暂无客户档案')).toBeVisible();
  expect(screen.getByText('暂无在本店下过单的注册客户')).toBeVisible();
  click(/新建档案/);
  change(/客户名称/, '   ');
  change(/电话/, 'invalid');
  click(/保存档案/);
  expect(await screen.findByText(/请输入客户名称/)).toBeVisible();
  expect(await screen.findByText(/请输入电话号码/)).toBeVisible();
  expect(create).not.toHaveBeenCalled();
  change(/客户名称/, ' Sam ');
  change(/电话/, '');
  click(/保存档案/);
  expect(await screen.findByText(/操作未完成/)).toBeVisible();
  expect(screen.getByLabelText(/客户名称/)).toHaveValue(' Sam ');
  click(/保存档案/);
  await screen.findByText('Sam');
  expect(create.mock.calls[1]).toEqual(create.mock.calls[0]);
  expect(create).toHaveBeenCalledWith(expect.any(String), { alias: 'Sam', phone: null, addresses: [], socials: [] });
  click(/编辑档案/);
  change(/客户名称/, 'Mia');
  change(/电话/, '+81 000');
  click(/添加地址/);
  click(/添加地址/);
  click(/添加社交账号/);
  click(/添加社交账号/);
  change(/地址 1/, 'North');
  change(/地址 2/, 'South');
  change(/社交平台 1/, 'LINE');
  change(/账号或显示名 1/, 'blue');
  change(/社交平台 2/, 'WeChat');
  click(/保存档案/);
  expect(await screen.findByText(/请填写此项/)).toBeVisible();
  change(/账号或显示名 2/, 'Sam Lee');
  click(/保存档案/);
  await screen.findByText('Mia');
  first.unmount();
  const second = page();
  await screen.findByText('Mia');
  expect(screen.queryByText('South')).toBeNull();
  click(/展开详情.*Mia.*North/);
  expect(screen.getByText('WeChat · Sam Lee')).toBeVisible();
  expect(screen.getByText('South')).toBeVisible();
  click(/编辑档案/);
  expect(screen.getByLabelText(/地址 1/)).toHaveValue('North');
  change(/地址 1/, 'West');
  change(/账号或显示名 1/, 'green');
  click(/保存档案/);
  await screen.findByText('West');
  expect(screen.getByText('LINE · green')).toBeVisible();
  click(/编辑档案/);
  change(/电话/, '');
  for (const remove of screen.getAllByRole('button', { name: /移\s*除/ })) fireEvent.click(remove);
  click(/保存档案/);
  await screen.findByText('Mia');
  expect(update).toHaveBeenLastCalledWith(profile.id, { alias: 'Mia', phone: null, addresses: [], socials: [] });
  second.unmount();
  page();
  await screen.findByText('Mia');
  expect(screen.queryByText(/West|South|green|Sam Lee|81 000/)).toBeNull();
}, 15000);

it('shows compact profiles and targets the selected address when names coincide', async () => {
  vi.mocked(merchantWorkflows.profiles).mockResolvedValue([profile, {
    ...profile, id: 'second', profileNumber: 'C000032', addresses: ['東京都江東区', '大阪市']
  }]);
  page();
  expect(await screen.findByRole('table', { name: /客户档案.*2/ })).toBeVisible();
  expect(screen.getAllByRole('columnheader').map(cell => cell.textContent)).toEqual(['客户', '地址', '联系方式', '操作']);
  expect(screen.queryByText(/只填名称/)).toBeNull();
  const toggle = screen.getByRole('button', { name: /展开详情.*Sam.*東京都江東区/ });
  expect(toggle).toHaveAttribute('aria-expanded', 'false');
  fireEvent.click(toggle);
  expect(screen.getByText('大阪市')).toBeVisible();
  click(/收起详情.*東京都江東区/);
  expect(screen.queryByText('大阪市')).toBeNull();
  click(/编辑档案.*Sam.*東京都江東区/);
  expect(screen.getByLabelText(/地址 2/)).toHaveValue('大阪市');
  click(/取\s*消/);
  expect(screen.queryByText(/^C000/)).toBeNull();
  click(/新建档案/);
  expect(screen.getByText(/只填名称/)).toBeVisible();
});

it('shows a profile load error without masking the registered section', async () => {
  vi.mocked(merchantWorkflows.profiles).mockRejectedValue(new Error('offline'));
  page();
  expect(await screen.findByText(/加载失败/)).toBeVisible();
  expect(screen.getByRole('button', { name: /新建档案/ })).toBeDisabled();
  expect(screen.queryByText('暂无客户档案')).toBeNull();
  expect(screen.getByText('暂无在本店下过单的注册客户')).toBeVisible();
});

it('keeps registered customers separate and only offers verified, confirmed, unlinked accounts', async () => {
  vi.mocked(merchantWorkflows.profiles).mockResolvedValue([profile, { ...profile, id: 'other', profileNumber: 'C000030', accountId: 9 }]);
  vi.mocked(storefrontApi.customers).mockResolvedValue([
    { customerId: 7, name: 'Sam', emailVerified: true, merchantApproved: false },
    { customerId: 8, name: 'Unverified', emailVerified: false, merchantApproved: true },
    { customerId: 9, name: 'Linked', emailVerified: true, merchantApproved: true }
  ]);
  const approve = vi.spyOn(storefrontApi, 'approve').mockResolvedValue(true);
  const link = vi.spyOn(merchantWorkflows, 'linkProfile').mockResolvedValue({ ...profile, accountId: 7 });
  page();
  await screen.findByRole('button', { name: /确认账号/ });
  expect(screen.queryByRole('button', { name: /关联账号/ })).toBeNull();
  click(/确认账号/);
  fireEvent.click(await screen.findByRole('button', { name: /关联账号/ }));
  expect(approve).toHaveBeenCalledWith(7);
  expect(link).not.toHaveBeenCalled();
  await choose(/选择已确认的账号/, 'Sam');
  expect(screen.queryByText(/Unverified ·|Linked ·/)).toBeNull();
  click(/关联账号/);
  await screen.findByText(/已关联 · Sam/);
  expect(link).toHaveBeenCalledWith(profile.id, 7);
});

const sortableProfiles = (): MerchantProfile[] => [
  { ...profile, id: 'ten', profileNumber: 'C10', alias: 'Sam 2', addresses: ['Block 10', 'Block 1'] },
  { ...profile, id: 'three', profileNumber: 'C3', alias: 'Sam 10', addresses: [] },
  { ...profile, id: 'two', profileNumber: 'C2', alias: 'Sam 2', addresses: ['Block 2', 'Block 11'] },
  { ...profile, id: 'four', profileNumber: 'C4', alias: 'Sam 1', addresses: [' ', 'Block 3'] }
];
const displayedProfiles = () => screen.getAllByRole('rowheader').map(cell => {
  const row=cell.closest('tbody')!;
  return row.querySelector('.customer-address .customer-preview')?.textContent?.trim() || cell.querySelector('strong')?.textContent;
});

it('sorts profiles in both directions by numeric number, natural name and first address only', async () => {
  const rows = sortableProfiles();
  rows.forEach(row => Object.freeze(row.addresses));
  Object.freeze(rows);
  vi.mocked(merchantWorkflows.profiles).mockResolvedValue(rows);
  vi.mocked(storefrontApi.customers).mockResolvedValue([
    { customerId: 9, name: 'Zoe', emailVerified: true, merchantApproved: true },
    { customerId: 7, name: 'Amy', emailVerified: true, merchantApproved: true }
  ]);
  page();
  expect(await screen.findByRole('button', { name: /建档.*降序/, pressed: true })).toBeVisible();
  expect(displayedProfiles()).toEqual(['Block 10', 'Sam 1', 'Sam 10', 'Block 2']);
  click(/^建档/);
  expect(displayedProfiles()).toEqual(['Block 2', 'Sam 10', 'Sam 1', 'Block 10']);
  click(/^名称/);
  expect(displayedProfiles()).toEqual(['Sam 1', 'Block 2', 'Block 10', 'Sam 10']);
  click(/^名称/);
  expect(displayedProfiles()).toEqual(['Sam 10', 'Block 2', 'Block 10', 'Sam 1']);
  click(/^地址/);
  expect(displayedProfiles()).toEqual(['Block 2', 'Block 10', 'Sam 10', 'Sam 1']);
  click(/^地址/);
  expect(displayedProfiles()).toEqual(['Block 10', 'Block 2', 'Sam 10', 'Sam 1']);
  expect(screen.getAllByRole('listitem').map(item => within(item).getByRole('heading').textContent)).toEqual(['Zoe', 'Amy']);
  click(/^建档/);
  expect(displayedProfiles()).toEqual(['Block 2', 'Sam 10', 'Sam 1', 'Block 10']);
});

it('sorts profiles without losing expanded details, link target or selection on editor return', async () => {
  const rows = sortableProfiles();
  vi.mocked(merchantWorkflows.profiles).mockResolvedValue(rows);
  vi.mocked(storefrontApi.customers).mockResolvedValue([
    { customerId: 7, name: 'Sam', emailVerified: true, merchantApproved: true }
  ]);
  const link = vi.spyOn(merchantWorkflows, 'linkProfile').mockResolvedValue({ ...rows[0], accountId: 7 });
  page();
  await screen.findByText('Block 10');
  click(/^名称/);
  click(/展开详情.*Block 10/);
  click(/关联账号.*Block 10/);
  await choose(/选择已确认的账号/, 'Sam');
  click(/^地址/);
  const target = screen.getByText('Block 10').closest('tbody')!;
  expect(within(target).getByText('Block 1')).toBeVisible();
  fireEvent.click(within(target).getByRole('button', { name: /^关联账号$/ }));
  expect(await screen.findByText(/已关联 · Sam/)).toBeVisible();
  expect(link).toHaveBeenCalledWith('ten', 7);
  click(/^地址/);
  click(/编辑档案.*Block 10/);
  expect(screen.getByLabelText(/地址 1/)).toHaveValue('Block 10');
  expect(screen.getByLabelText(/地址 2/)).toHaveValue('Block 1');
  click(/取\s*消/);
  expect(screen.getByRole('button', { name: /地址.*降序/, pressed: true })).toBeVisible();
  expect(displayedProfiles()).toEqual(['Block 10', 'Block 2', 'Sam 10', 'Sam 1']);
});

it('shows names without identifiers and binds a new customer inside create order',async()=>{
  localStorage.setItem('bobbuy_auth_user',JSON.stringify({id:1,name:'Demo',username:'demo',roles:['AGENT']}));
  vi.mocked(merchantWorkflows.profiles).mockResolvedValue([profile]);
  vi.spyOn(merchantWorkflows,'drafts').mockResolvedValue([]);
  const create=vi.spyOn(merchantWorkflows,'createProfile').mockImplementation(async(id,fields)=>
    ({...fields,id,profileNumber:'C000026'}));
  const trip={id:1,status:'PUBLISHED',deliveryArea:'East',deliveryDate:'2099-01-01'} as Trip;
  const router=createMemoryRouter([{path:'/',element:<MerchantDraftPanel trips={[trip]} selectedTripId={1} onSubmitted={vi.fn()}/>}]);
  try{
    render(<I18nProvider><RouterProvider router={router}/></I18nProvider>);
    click(/^创建订单$/);
    await choose(/选择客户档案/,'Sam');
    const customers=screen.getByRole('combobox',{name:/选择客户档案/});
    expect(customers).toHaveValue(profile.id);
    expect(document.body).not.toHaveTextContent(profile.id);
    expect(document.body).not.toHaveTextContent(profile.profileNumber);
    await choose(/选择客户档案/,'新建客户资料');
    change(/客户名称/,' Alex ');
    click(/^新建客户资料$/);
    await waitFor(()=>expect(create).toHaveBeenCalledWith(expect.any(String),{alias:'Alex',addresses:[],phone:null,socials:[]}));
    expect(await screen.findByRole('option',{name:'Alex'})).toBeVisible();
    const newId=create.mock.calls[0][0];
    expect(newId).not.toBe(profile.id);
    expect(customers).toHaveValue(newId);
    expect(document.body).not.toHaveTextContent(newId);
    expect(document.body).not.toHaveTextContent(/档案编号|C000025|C000026/);
    expect(screen.getByRole('combobox',{name:/选择行程/})).toHaveValue('1');
  }finally{localStorage.removeItem('bobbuy_auth_user');}
});
