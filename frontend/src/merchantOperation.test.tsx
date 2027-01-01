import {act, render, screen} from '@testing-library/react';
import {afterEach, beforeEach, expect, it, vi} from 'vitest';
import {merchantWorkflows} from './api';
import {I18nProvider} from './i18n';
import MerchantOperationNotice from './components/MerchantOperationNotice';
import {announce, maintenanceEvent} from './merchantOperation';

const input = {id:'76f08ea4-0417-4564-b223-b62a2c04c218', tripId:7, newAlias:'private alias'};
const draft = {id:input.id, tripId:7, bookable:true};
const agent = (id:number) => ({id, username:'agent', name:'Agent', roles:['AGENT']});
const ok = (data:unknown) => new Response(JSON.stringify({status:'success',data}));
const send = vi.fn();
const save = () => merchantWorkflows.createDraft(input);
beforeEach(() => {
    localStorage.setItem('bobbuy_auth_user',JSON.stringify(agent(1)));
    vi.stubGlobal('fetch',send);
});
afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    send.mockReset();
    localStorage.clear();
});

it('does not send while offline', async () => {
    vi.spyOn(navigator,'onLine','get').mockReturnValue(false);
    await expect(save()).rejects.toMatchObject({state:'unsaved'});
    expect(send).not.toHaveBeenCalled();
});
it('recovers a lost response by key after timeout without resending the input', async () => {
    vi.useFakeTimers();
    send.mockImplementationOnce((_, init) => new Promise((_,reject) =>
        init.signal.addEventListener('abort', () => reject(new Error())))).mockResolvedValueOnce(ok(draft));
    const result = save();
    await vi.advanceTimersByTimeAsync(12000);
    await expect(result).resolves.toEqual(draft);
    expect(send).toHaveBeenCalledTimes(2);
    expect(send.mock.calls[0][1].headers.get('X-Operation-Id')).toBe(input.id);
    expect(send.mock.calls[1][0]).toBe('/api/merchant/operations/save-draft/'+input.id);
    expect(send.mock.calls[1][1].body).toBeUndefined();
    expect(JSON.stringify(localStorage)).not.toContain(input.newAlias);
});
it('uses the original key on explicit retry after an absent receipt', async () => {
    send.mockRejectedValueOnce(new TypeError()).mockResolvedValueOnce(new Response(null,{status:404}))
        .mockResolvedValueOnce(ok(draft));
    await expect(save()).rejects.toMatchObject({state:'pending'});
    expect(send).toHaveBeenCalledTimes(2);
    await expect(save()).resolves.toEqual(draft);
    expect(send.mock.calls[2][1].headers.get('X-Operation-Id')).toBe(input.id);
});
it.each([[403,'forbidden'],[409,'conflict']] as const)('stops on %i',async (status,state) => {
    send.mockResolvedValueOnce(new Response(null,{status}));
    await expect(save()).rejects.toMatchObject({state});
    expect(send).toHaveBeenCalledTimes(1);
});
it.each([1,2])('checks refreshed identity %i before reading the receipt', async id => {
    send.mockResolvedValueOnce(new Response(null,{status:401}))
        .mockResolvedValueOnce(ok({user:agent(id),accessToken:'synthetic'})).mockResolvedValueOnce(ok(draft));
    if (id === 1) {
        await expect(save()).resolves.toEqual(draft);
        expect(send.mock.calls[2][1].method).toBeUndefined();
    } else {
        await expect(save()).rejects.toMatchObject({state:'forbidden'});
        await expect(save()).rejects.toMatchObject({state:'forbidden'});
        expect(send).toHaveBeenCalledTimes(2);
    }
});
it('guards unconfirmed edits and checks service recovery with a read only', async () => {
    vi.useFakeTimers();
    render(<I18nProvider><MerchantOperationNotice/></I18nProvider>);
    act(() => {
        announce('pending','1');
        window.dispatchEvent(new CustomEvent(maintenanceEvent,{detail:Date.now()+60000}));
    });
    expect(screen.getByText(/预计至/)).toBeVisible();
    expect(window.dispatchEvent(new Event('beforeunload',{cancelable:true}))).toBe(false);
    send.mockResolvedValueOnce(ok(agent(1)));
    await act(async () => {await vi.advanceTimersByTimeAsync(20000);});
    expect(screen.getByText(/服务已恢复/)).toBeVisible();
    expect(send.mock.calls[0][0]).toBe('/api/auth/me');
    act(() => announce('saved','1'));
    expect(window.dispatchEvent(new Event('beforeunload',{cancelable:true}))).toBe(true);
});

it('ends maintenance on 401 without refreshing, replaying or clearing pending edits', async () => {
    vi.useFakeTimers();
    render(<I18nProvider><MerchantOperationNotice/></I18nProvider>);
    act(() => {
        announce('pending','1');
        window.dispatchEvent(new CustomEvent(maintenanceEvent));
    });
    send.mockResolvedValueOnce(new Response(null,{status:503}))
        .mockResolvedValueOnce(new Response(null,{status:401}));
    await act(async () => {await vi.advanceTimersByTimeAsync(20000);});
    expect(screen.getByText(/服务更新中/)).toBeVisible();
    await act(async () => {await vi.advanceTimersByTimeAsync(20000);});
    expect(screen.getByText(/服务已恢复。请使用原账号重新登录/)).toBeVisible();
    expect(screen.getByText(/保存结果待核/)).toBeVisible();
    expect(window.dispatchEvent(new Event('beforeunload',{cancelable:true}))).toBe(false);
    await act(async () => {await vi.advanceTimersByTimeAsync(40000);});
    expect(send.mock.calls.map(([url,init]) => [url,init.method ?? 'GET'])).toEqual([
        ['/api/auth/me','GET'], ['/api/auth/me','GET']
    ]);
});
