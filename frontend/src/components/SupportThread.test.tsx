import {fireEvent,render,screen,waitFor} from '@testing-library/react';
import {beforeEach,describe,expect,it,vi} from 'vitest';
import SupportThread from './SupportThread';
import {supportApi} from '../api';
import {I18nProvider} from '../i18n';

let socketOptions:{onMessage:()=>void;onConnect:(value:{reconnected:boolean})=>void}|undefined;
vi.mock('../hooks/useChatWebSocket',()=>({useChatWebSocket:(options:typeof socketOptions)=>{socketOptions=options;}}));
vi.mock('../api',async original=>{const value=await original<typeof import('../api')>();return{...value,supportApi:{thread:vi.fn(),read:vi.fn(),send:vi.fn()}};});
const conversation={id:7,buyerId:12,status:'OPEN',lastMessageAt:'2026-12-01T00:00:00Z',buyerUnread:0,supportUnread:1,buyerReadMessageId:null,supportReadMessageId:null};
const message=(id:number,text=`message ${id}`,conversationId=7)=>({id,conversationId,senderType:'BUYER' as const,senderId:12,text,order:null,createdAt:'2026-12-01T00:00:00Z'});
const deferred=<T,>()=>{let resolve!:(value:T)=>void;const promise=new Promise<T>(done=>{resolve=done;});return{promise,resolve};};

describe('SupportThread',()=>{
 beforeEach(()=>{
  vi.clearAllMocks();socketOptions=undefined;
  vi.mocked(supportApi.thread).mockResolvedValue({conversation,messages:[message(2,'plain <b>text</b>')],hasMore:false,cursor:2});
  vi.mocked(supportApi.read).mockResolvedValue({...conversation,supportUnread:0});
  vi.mocked(supportApi.send).mockResolvedValue(message(3,'reply'));
 });
 it('renders text safely, rejects duplicate send, and preserves text typed during the request',async()=>{
  const pending=deferred<ReturnType<typeof message>>();
  vi.mocked(supportApi.send).mockReturnValueOnce(pending.promise);
  render(<I18nProvider><SupportThread conversation={conversation}/></I18nProvider>);
  expect(await screen.findByText('plain <b>text</b>')).toBeInTheDocument();
  expect(document.querySelector('b')).toBeNull();
  const input=screen.getByPlaceholderText(/4,000|4000/);
  fireEvent.change(input,{target:{value:'reply'}});
  const sendButton=screen.getByRole('button');
  fireEvent.click(sendButton);
  fireEvent.click(sendButton);
  fireEvent.change(input,{target:{value:'next draft'}});
  pending.resolve(message(3,'reply'));
  expect(await screen.findByText('reply')).toBeInTheDocument();
  expect(supportApi.send).toHaveBeenCalledTimes(1);
  expect(input).toHaveValue('next draft');
 });
 it('loads every initial page and resumes from the complete cursor after reconnect',async()=>{
  vi.mocked(supportApi.thread)
   .mockResolvedValueOnce({conversation,messages:[message(1)],hasMore:true,cursor:1})
   .mockResolvedValueOnce({conversation,messages:[message(2)],hasMore:false,cursor:2})
   .mockResolvedValueOnce({conversation,messages:[message(3)],hasMore:false,cursor:3});
  render(<I18nProvider><SupportThread conversation={conversation}/></I18nProvider>);
  expect(await screen.findByText('message 2')).toBeInTheDocument();
  expect(supportApi.thread).toHaveBeenNthCalledWith(1,7,0);
  expect(supportApi.thread).toHaveBeenNthCalledWith(2,7,1);
  socketOptions?.onConnect({reconnected:true});
  await waitFor(()=>expect(supportApi.thread).toHaveBeenNthCalledWith(3,7,2));
  expect(await screen.findByText('message 3')).toBeInTheDocument();
 });
 it('shows the other party’s read receipt without re-posting the same cursor',async()=>{
  localStorage.setItem('bobbuy_locale','en-US');
  const alreadyRead={...conversation,buyerReadMessageId:2};
  vi.mocked(supportApi.thread)
   .mockResolvedValueOnce({conversation:alreadyRead,messages:[message(2)],hasMore:false,cursor:2})
   .mockResolvedValueOnce({conversation:{...alreadyRead,supportReadMessageId:2},messages:[],hasMore:false,cursor:2});
  render(<I18nProvider><SupportThread conversation={conversation}/></I18nProvider>);

  expect(await screen.findByText('message 2')).toBeInTheDocument();
  expect(screen.queryByText('Read',{exact:true})).not.toBeInTheDocument();
  socketOptions?.onMessage();

  expect(await screen.findByText('Read',{exact:true})).toBeInTheDocument();
  expect(supportApi.read).not.toHaveBeenCalled();
 });
 it('does not let an old read complete update a newly selected conversation',async()=>{
  const oldRead=deferred<typeof conversation>();
  vi.mocked(supportApi.read).mockReturnValueOnce(oldRead.promise).mockResolvedValue({...conversation,id:8});
  const changed=vi.fn();
  const view=render(<I18nProvider><SupportThread conversation={conversation} onChanged={changed}/></I18nProvider>);
  await waitFor(()=>expect(supportApi.read).toHaveBeenCalledWith(7,2));
  view.rerender(<I18nProvider><SupportThread conversation={{...conversation,id:8}} onChanged={changed}/></I18nProvider>);
  oldRead.resolve(conversation);
  await waitFor(()=>expect(supportApi.read).toHaveBeenCalledWith(8,2));
  expect(changed).not.toHaveBeenCalledWith(conversation);
 });
});
