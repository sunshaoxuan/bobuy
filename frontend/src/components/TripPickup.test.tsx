import {act,fireEvent,render,screen,within} from '@testing-library/react';
import {MemoryRouter} from 'react-router-dom';
import {beforeEach,afterEach,it,expect,vi} from 'vitest';
import {authorizedFetch,api} from '../api';
import {I18nProvider} from '../i18n';
import TripPickup from './TripPickup';

vi.mock('../api',()=>({authorizedFetch:vi.fn(),api:{patchProduct:vi.fn()}}));
const request=vi.mocked(authorizedFetch);
const board=(purchased=0,tripId=1)=>({tripId,legacy:true,writable:true,
  rows:['Cherries','Pomelo','Blueberries'].map((itemName,i)=>{
    const required=[23,2,1][i];
    const n=i?0:purchased;
    return {key:'key'+i,version:'version'+n,skuId:'secret'+i,itemName,required,purchased:n,remaining:required-n,
      snapshots:[{itemName,spec:'250g'},{itemName,spec:'250g'}],isTemporary:i===2,visibilityStatus:'DRAFTER_ONLY'};
  })});
const response=(data:unknown,status=200)=>({ok:status===200,status,json:async()=>({data})}) as Response;
function view(tripId=1,frozen=false,active=true){
  return <I18nProvider><MemoryRouter><TripPickup key={tripId} tripId={tripId} active={active} frozen={frozen} onSaved={vi.fn()}/></MemoryRouter></I18nProvider>;
}
beforeEach(()=>{localStorage.setItem('bobbuy_locale','en-US');request.mockReset()});
afterEach(()=>localStorage.removeItem('bobbuy_locale'));
const row=()=>within(screen.getByRole('region',{name:'Cherries'}));
const click=(text:string)=>fireEvent.click(row().getByRole('button',{name:text}));
async function enter(){
  await screen.findByText('Cherries');
  fireEvent.change(row().getByRole('textbox'),{target:{value:'8'}});
  click('Review');
}
it('records 8 then 15 with versioned absolute quantities, blocking invalid and duplicate writes',async()=>{
  let finish!:(result:Response)=>void;
  request.mockResolvedValueOnce(response(board())).mockImplementationOnce(()=>new Promise(r=>finish=r)).mockResolvedValueOnce(response(board(23)));
  render(view());
  await screen.findByText('Cherries');
  expect(row().getAllByText('250g')).toHaveLength(1);
  expect(document.body.textContent).not.toContain('secret');
  for(const value of ['24','0','-1','1.5']){
    fireEvent.change(row().getByRole('textbox'),{target:{value}});
    expect(row().getByRole('button',{name:'Review'})).toBeDisabled();
  }
  await enter();
  expect(request).toHaveBeenCalledTimes(1);
  const button=row().getByRole('button',{name:'Confirm'});
  fireEvent.click(button); fireEvent.click(button);
  expect(request).toHaveBeenCalledTimes(2);
  expect(request.mock.calls[1]).toEqual(['/api/procurement/1/pickup',
    {method:'PUT',body:JSON.stringify({key:'key0',version:'version0',purchased:8})},expect.objectContaining({retryOnUnauthorized:false})]);
  await act(async()=>finish(response(board(8))));
  expect(row().getByText('15')).toBeVisible();
  click('Take all 15');
  expect(request).toHaveBeenCalledTimes(2);
  click('Confirm');
  expect(await screen.findByText('Complete')).toBeVisible();
  expect(JSON.parse(String(request.mock.calls[2][1]?.body))).toEqual({key:'key0',version:'version8',purchased:23});
  expect(screen.getByText('Take all 2')).toBeVisible();
  expect(screen.getByText('Take all 1')).toBeVisible();
});
it.each([409,503])('requires a fresh read and explicit review after %s, without replay',async status=>{
  request.mockResolvedValueOnce(response(board())).mockResolvedValueOnce(response(null,status)).mockResolvedValueOnce(response(board(8)));
  render(view());await enter();click('Confirm');
  fireEvent.click(await screen.findByText('Load latest figures'));
  fireEvent.click(await screen.findByText('Checked, continue'));
  expect(row().getByRole('textbox')).toHaveValue('8');
  expect(row().getByText('15')).toBeVisible();
  expect(request).toHaveBeenCalledTimes(3);
  expect(request.mock.calls[2][1]?.method).toBeUndefined();
});
it('discards late reads after a write or change of trip, preserves drafts across tasks',async()=>{
  let finish!:(r:Response)=>void;
  request.mockResolvedValueOnce(response(board())).mockImplementationOnce(()=>new Promise(r=>finish=r))
    .mockResolvedValueOnce(response(board(8))).mockResolvedValueOnce(response(board(8)))
    .mockResolvedValueOnce(response(board(0,2)));
  const ui=render(view());await enter();
  fireEvent(document,new Event('visibilitychange'));
  click('Confirm');
  await screen.findByText('Recorded 8');
  await act(async()=>finish(response(board())));
  expect(row().getByText('15')).toBeVisible();
  await enter();ui.rerender(view(1,false,false));ui.rerender(view());
  expect(row().getByRole('textbox')).toHaveValue('8');
  ui.rerender(view(2));await screen.findByText('Cherries');
  expect(row().getByRole('textbox')).toHaveValue('');
  expect(row().getByText('Take all 23')).toBeVisible();
});
it('keeps frozen trips read-only and routes new trips to the existing item workspace',async()=>{
  request.mockResolvedValueOnce(response(board())).mockResolvedValueOnce(response({tripId:2,legacy:false,writable:false,rows:[]}));
  const ui=render(view(1,true));
  await screen.findByText('Cherries');
  expect(screen.queryByRole('textbox')).toBeNull();
  ui.rerender(view(2));
  expect(await screen.findByRole('link')).toHaveAttribute('href','/admin/procurement?trip=2&view=items&d1=1');
  expect(screen.queryByText('Cherries')).toBeNull();
  expect(api.patchProduct).not.toHaveBeenCalled();
});
it('keeps same-name variants separate and stops a pending confirmation when a poll changes its version',async()=>{
  const versions=[board(),board(3)];
  for(const data of versions){
    Object.assign(data.rows[1],{itemName:'Cherries',skuId:'secret0',snapshots:[{itemName:'Cherries',spec:'500g'}]});
    request.mockResolvedValueOnce(response(data));
  }
  render(view());
  await screen.findByText('500g');
  const variants=screen.getAllByRole('region',{name:'Cherries'});
  const first=within(variants[0]);
  fireEvent.change(first.getByRole('textbox'),{target:{value:'8'}});
  fireEvent.click(first.getByText('Review'));
  expect(within(variants[1]).getByRole('textbox')).toHaveValue('');
  fireEvent(document,new Event('visibilitychange'));
  expect(await first.findByText(/Previous entry 8/)).toBeVisible();
  expect(screen.queryByRole('button',{name:'Confirm'})).toBeNull();
  expect(request).toHaveBeenCalledTimes(2);
});
it('ignores an earlier trip response after moving to a non-writable trip',async()=>{
  let finish!:(r:Response)=>void;
  request.mockImplementationOnce(()=>new Promise(r=>finish=r))
    .mockResolvedValueOnce(response({...board(9,2),writable:false}));
  const ui=render(view());ui.rerender(view(2));
  await screen.findByText('Cherries');
  await act(async()=>finish(response(board())));
  expect(row().getByText('9')).toBeVisible();
  expect(row().queryByRole('textbox')).toBeNull();
});
