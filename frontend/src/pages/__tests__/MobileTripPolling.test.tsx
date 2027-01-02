import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { expect, it, vi } from 'vitest';
import { I18nProvider } from '../../i18n';
import type { TripView } from '../../api';
import MobileTrip from '../MobileTrip';

const {view, join, change, profiles, trips} = vi.hoisted(() => ({
  view:vi.fn(), join:vi.fn(), change:vi.fn(), profiles:vi.fn(), trips:vi.fn()
}));
vi.mock('../../api', () => ({
  api:{trips}, merchantWorkflows:{profiles}, tripCustomers:() => ({view, join, change})
}));
vi.mock('../../components/ProcurementDashboard', () => ({default:() => null}));

function delayedView() {
  let resolve!: (value:TripView) => void;
  const promise = new Promise<TripView>(done => { resolve = done; });
  return {promise, resolve};
}

it('protects both membership checks from polling and ignores a late older read', async () => {
  localStorage.setItem('bobbuy_locale','en-US');
  const trip = {id:71, agentId:1, status:'PUBLISHED', deliveryDate:'2027-01-18',
    executionDate:'2027-01-17', deliveryArea:'Tokyo'};
  const empty = {trip, members:[], entries:[], categories:{}, bookable:false};
  const old = delayedView(), before = delayedView(), after = delayedView();
  trips.mockResolvedValue([trip]);
  profiles.mockResolvedValue([{id:'a',alias:'Lin',profileNumber:'C1'}]);
  view.mockResolvedValueOnce(empty).mockReturnValueOnce(old.promise)
    .mockReturnValueOnce(before.promise).mockReturnValueOnce(after.promise);
  const scroll = vi.spyOn(window,'scrollTo').mockImplementation(() => {});
  try {
    await act(async () => {
      render(<I18nProvider><MemoryRouter initialEntries={['/admin/procurement?trip=71&view=clients']}>
        <MobileTrip/>
      </MemoryRouter></I18nProvider>);
    });
    fireEvent.click(await screen.findByRole('checkbox'));
    fireEvent(window, new Event('online'));
    fireEvent.click(screen.getByRole('button',{name:'Add (1)'}));
    // Visibility recovery and the 15s timer share the same polling callback.
    fireEvent(document, new Event('visibilitychange'));
    expect(view).toHaveBeenCalledTimes(3);
    expect(screen.getByRole('button',{name:'Adding…'})).toBeDisabled();
    await act(async () => before.resolve(empty));
    await waitFor(() => expect(view).toHaveBeenCalledTimes(4));
    fireEvent(document, new Event('visibilitychange'));
    expect(view).toHaveBeenCalledTimes(4);
    await act(async () => after.resolve({...empty,members:['a']}));
    await screen.findByText('Lin');
    await act(async () => old.resolve(empty));
    expect(screen.getByText('Lin')).toBeVisible();
    expect(join.mock.calls).toEqual([['a']]);
  } finally {
    scroll.mockRestore();
  }
});

it('confirms an existing NEW order after booking closes without offering creation', async () => {
  localStorage.setItem('bobbuy_locale','en-US');
  const trip = {id:72,agentId:1,status:'PUBLISHED',deliveryDate:'2020-01-01',deliveryArea:'Tokyo'};
  const entry = {profileId:'a',editable:true,order:{id:10,tripId:72,status:'NEW',orderRevision:3,lines:[]}};
  trips.mockResolvedValue([trip]);
  profiles.mockResolvedValue([{id:'a',alias:'Lin',profileNumber:'C1'}]);
  view.mockResolvedValue({trip,orderMode:'ACTIVE',bookable:false,members:['a'],entries:[entry],categories:{}});
  render(<I18nProvider><MemoryRouter initialEntries={['/admin/procurement?trip=72&view=people']}>
    <MobileTrip/>
  </MemoryRouter></I18nProvider>);
  fireEvent.click((await screen.findByText('Lin')).closest('summary')!);
  const confirm = await screen.findByRole('button',{name:/Confirmed/});
  expect(screen.queryByRole('button',{name:'Create Order'})).toBeNull();
  fireEvent.click(confirm);
  fireEvent.click(await screen.findByRole('button',{name:'Save'}));
  await waitFor(()=>expect(change).toHaveBeenCalledWith(entry,{status:'CONFIRMED'}));
});
