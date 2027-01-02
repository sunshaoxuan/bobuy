import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { I18nProvider } from '../../i18n';
import type { TripView } from '../../api';
import TripClientPicker from '../TripClientPicker';

const join = vi.hoisted(() => vi.fn());
const merchantWorkflows = vi.hoisted(() => ({createProfile: vi.fn(), updateProfile: vi.fn()}));
vi.mock('../../api', () => ({ tripCustomers: () => ({join}), merchantWorkflows }));

const profiles = ['a','b','c','d'].map(id => ({
  id, alias:'Lin', profileNumber:id, phone:null, addresses:[], socials:[]
}));
const trip = { id:71, agentId:1, status:'PUBLISHED', deliveryDate:'2027-01-18',
  executionDate:'2027-01-17', deliveryArea:'Tokyo' };
const view = {trip, members:[], entries:[], categories:{}, bookable:false};

beforeEach(() => { join.mockReset(); });
afterEach(() => { vi.restoreAllMocks(); });

function start(refresh: () => Promise<{view: TripView; profiles: typeof profiles} | undefined>) {
  localStorage.setItem('bobbuy_locale','en-US');
  const onJoined = vi.fn();
  const {unmount} = render(<I18nProvider>
    <TripClientPicker view={view} profiles={profiles} offline={false} refresh={refresh} onJoined={onJoined}/>
  </I18nProvider>);
  screen.getAllByRole('checkbox').forEach(input => fireEvent.click(input));
  fireEvent.click(screen.getByRole('button', {name:'Add (4)'}));
  return {unmount,onJoined};
}

it('skips concurrent additions and reconciles a lost response before retry', async () => {
  const scroll = vi.spyOn(window,'scrollTo').mockImplementation(() => {});
  join.mockImplementation(async id => { if (id !== 'b') throw Error(); });
  const snapshot = (...members:string[]) => ({profiles,view:{...view,members}});
  const refresh = vi.fn().mockResolvedValueOnce(snapshot('a'))
    .mockResolvedValueOnce(snapshot('a','b','c')).mockResolvedValue(snapshot('a','b','c','d'));
  const {onJoined} = start(refresh);
  const retry = await screen.findByRole('button',{name:'Retry (1)'});
  expect(scroll).toHaveBeenCalledWith(0,0);
  expect(join.mock.calls).toEqual([['b'],['c'],['d']]);
  expect(onJoined).not.toHaveBeenCalled();
  fireEvent.click(retry);
  await waitFor(() => expect(onJoined).toHaveBeenCalledOnce());
  expect(join).toHaveBeenCalledTimes(3);
});

it('stops queued writes and navigation when leaving a trip mid-batch', async () => {
  let finish!: () => void;
  const pending = new Promise<void>(resolve => { finish = resolve; });
  join.mockReturnValue(pending);
  const refresh = vi.fn().mockResolvedValue({view,profiles});
  const {unmount,onJoined} = start(refresh);
  await waitFor(() => expect(join).toHaveBeenCalledTimes(3));
  unmount();
  await act(async () => { finish(); await pending; });
  expect(join).toHaveBeenCalledTimes(3);
  expect(refresh).toHaveBeenCalledOnce();
  expect(onJoined).not.toHaveBeenCalled();
});

function openProfile(create: boolean) {
  localStorage.setItem('bobbuy_locale','en-US');
  const refresh = vi.fn().mockResolvedValue({view,profiles});
  render(<I18nProvider>
    <TripClientPicker view={view} profiles={profiles} offline={false} refresh={refresh} onJoined={vi.fn()}/>
  </I18nProvider>);
  const open = screen.getByRole('button',{name:create ? /New profile$/ : 'Edit profile · Lin · A'});
  fireEvent.click(open);
  const alias = screen.getByLabelText(/Customer name/);
  fireEvent.change(alias,{target:{value:'Lin 2'}});
  const backdrop = screen.getByRole('dialog').closest('.ant-modal-wrap')!;
  const cancel = screen.getByRole('button',{name:'Cancel'});
  return {open,alias,backdrop,cancel,refresh};
}

async function checkPending(backdrop: Element, cancel: HTMLElement) {
  fireEvent.click(screen.getByRole('button',{name:'Save profile'}));
  await waitFor(() => expect(cancel).toBeDisabled());
  fireEvent.click(cancel);
  fireEvent.keyDown(backdrop,{key:'Escape',keyCode:27});
  fireEvent.click(backdrop);
  await waitFor(() => expect(screen.getByRole('dialog')).toBeVisible());
}

it('keeps a slow profile creation open through Escape and backdrop clicks until success', async () => {
  const scroll = vi.spyOn(window,'scrollTo').mockImplementation(() => {});
  let finish!: () => void;
  merchantWorkflows.createProfile.mockReturnValueOnce(new Promise(resolve => {
    finish = () => resolve({...profiles[0],profileNumber:'C-99'});
  }));
  const {backdrop,cancel,refresh} = openProfile(true);
  await checkPending(backdrop,cancel);
  await act(async () => finish());
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(merchantWorkflows.createProfile).toHaveBeenCalledOnce();
  expect(refresh).toHaveBeenCalledOnce();
  expect(scroll).toHaveBeenCalledWith(0,0);
});

it('restores editing and cancellation after a slow profile save fails', async () => {
  let fail!: () => void;
  merchantWorkflows.updateProfile.mockReturnValueOnce(new Promise((_,reject) => {
    fail = () => reject(new Error('save failed'));
  }));
  const {open,alias,backdrop,cancel,refresh} = openProfile(false);
  await checkPending(backdrop,cancel);
  await act(async () => fail());
  expect(alias).toBeEnabled();
  expect(alias).toHaveValue('Lin 2');
  fireEvent.change(alias,{target:{value:'Lin 3'}});
  expect(alias).toHaveValue('Lin 3');
  fireEvent.click(cancel);
  expect(screen.queryByRole('dialog')).toBeNull();
  fireEvent.click(open);
  fireEvent.keyDown(screen.getByRole('dialog'),{key:'Escape',keyCode:27});
  expect(screen.queryByRole('dialog')).toBeNull();
  fireEvent.click(open);
  fireEvent.click(screen.getByRole('dialog').closest('.ant-modal-wrap')!);
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(refresh).not.toHaveBeenCalled();
});
