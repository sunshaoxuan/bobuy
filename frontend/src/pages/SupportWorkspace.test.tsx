import {fireEvent,render,screen,waitFor} from '@testing-library/react';
import {describe,expect,it,vi} from 'vitest';
import SupportWorkspace from './SupportWorkspace';
import {supportApi} from '../api';
import {I18nProvider} from '../i18n';

vi.mock('../components/SupportThread',()=>({default:()=> <div>thread</div>}));
vi.mock('../api',async original=>{const value=await original<typeof import('../api')>();return{...value,supportApi:{...value.supportApi,inbox:vi.fn(),memories:vi.fn()}};});
const row=(id:number)=>({id,buyerId:id*10,status:'OPEN',lastMessageAt:'2026-12-01T00:00:00Z',buyerUnread:0,supportUnread:0,buyerReadMessageId:null,supportReadMessageId:null});
const deferred=<T,>()=>{let resolve!:(value:T)=>void,reject!:(reason?:unknown)=>void;const promise=new Promise<T>((done,fail)=>{resolve=done;reject=fail;});return{promise,resolve,reject};};

describe('SupportWorkspace memory identity protection',()=>{
 it('clears on switch and ignores both late facts and late errors from the previous buyer',async()=>{
  const first=deferred<Array<{id:string;fact:string}>>(),second=deferred<Array<{id:string;fact:string}>>();
  vi.mocked(supportApi.inbox).mockResolvedValue([row(1),row(2)]);
  vi.mocked(supportApi.memories).mockReturnValueOnce(first.promise).mockReturnValueOnce(second.promise);
  render(<I18nProvider><SupportWorkspace/></I18nProvider>);
  const buyers=await screen.findAllByRole('button',{name:/买家/});
  fireEvent.click(buyers[0]);
  await waitFor(()=>expect(supportApi.memories).toHaveBeenCalledWith(1));
  fireEvent.click(buyers[1]);
  await waitFor(()=>expect(supportApi.memories).toHaveBeenCalledWith(2));
  first.resolve([{id:'a',fact:'private A'}]);
  await Promise.resolve();
  expect(screen.queryByText('private A')).not.toBeInTheDocument();
  second.resolve([{id:'b',fact:'safe B'}]);
  expect(await screen.findByText('safe B')).toBeInTheDocument();
 });
});
