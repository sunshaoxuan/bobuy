import {act,cleanup,fireEvent,render,screen,waitFor} from '@testing-library/react';
import {createBrowserRouter,Link,Route,RouterProvider,Routes} from 'react-router-dom';
import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {I18nProvider} from '../i18n';
import {RequestListButton} from './RequestList';

// jsdom cannot parse the sibling selector in Ant Design's customer dropdown CSS.
vi.mock('antd',async()=>({...await vi.importActual<typeof import('antd')>('antd'),Select:()=>null}));
vi.mock('./MerchantProductPicker',()=>({
  MerchantProductRow:({onChoose}:{onChoose:(item:object)=>void})=>
    <button onClick={()=>onChoose({id:'SKU1',unit:'box',name:{'en-US':'Milk'}})}>Pick milk</button>
}));

const send=vi.fn();
const ok=(data:unknown)=>new Response(JSON.stringify({status:'success',data}));
let router:ReturnType<typeof createBrowserRouter>;
const trips='/admin/trips';

beforeEach(async()=>{
  // Node's Request needs a compatible signal when the router navigates in jsdom.
  const {transferableAbortController}=await vi.importActual<{transferableAbortController:()=>AbortController}>('node:util');
  vi.stubGlobal('AbortController',class {constructor(){return transferableAbortController();}});
  vi.stubGlobal('fetch',send);
  send.mockImplementation(async()=>ok([]));
  vi.spyOn(window,'confirm').mockReturnValue(false);
  localStorage.setItem('bobbuy_locale','en-US');
  localStorage.setItem('bobbuy_auth_user',JSON.stringify({id:1,username:'a',name:'a',roles:['AGENT']}));
  window.history.replaceState({idx:0,key:'start'},'','/admin/start');
  router=createBrowserRouter([{path:'*',element:<Routes>
    <Route path={trips} element={<><RequestListButton/><Link to="/admin/other">Other</Link></>}/>
    <Route path="*" element={<h1>Outside</h1>}/>
  </Routes>}]);
  await router.navigate(trips);
  render(<I18nProvider><RouterProvider router={router}/></I18nProvider>);
  fireEvent.click(screen.getByText('Request list'));
  fireEvent.click(await screen.findByText('New request'));
  fireEvent.click(screen.getByText('Pick milk'));
  fireEvent.change(screen.getByLabelText(/Source note/),{target:{value:'Two cartons'}});
});
afterEach(()=>{
  cleanup();router.dispose();vi.restoreAllMocks();vi.unstubAllGlobals();send.mockReset();localStorage.clear();
});

async function backAndStay() {
  // POP rollback is asynchronous. Wait for the browser to restore the trips URL.
  const restored=new Promise<void>(resolve=>{
    function pop() {
      if (location.pathname===trips) {
        window.removeEventListener('popstate',pop);
        resolve();
      }
    }
    window.addEventListener('popstate',pop);
  });
  await act(async()=>{window.history.back();await restored;});
  expect(router.state.location.pathname).toBe(trips);
  expect(screen.getByDisplayValue('Two cartons')).toBeInTheDocument();
}

it('keeps edits on cancelled Back, link and drawer close, then honors confirmed navigation',async()=>{
  await backAndStay();
  fireEvent.click(screen.getByText('Other'));
  fireEvent.click(screen.getByText('Close'));
  expect(window.confirm).toHaveBeenCalledTimes(3);
  expect(screen.getByDisplayValue('Two cartons')).toBeInTheDocument();
  expect(window.dispatchEvent(new Event('beforeunload',{cancelable:true}))).toBe(false);
  vi.mocked(window.confirm).mockReturnValueOnce(true);
  fireEvent.click(screen.getByText('Other'));
  await screen.findByText('Outside');
  expect(location.pathname).toBe('/admin/other');
  expect(window.dispatchEvent(new Event('beforeunload',{cancelable:true}))).toBe(true);
});

it('blocks navigation during POST and missing receipt, then recovers the original id without replay',async()=>{
  let finish!:(response:Response)=>void;
  send.mockReturnValueOnce(new Promise<Response>(resolve=>{finish=resolve;}))
    .mockResolvedValueOnce(new Response(null,{status:404}));
  fireEvent.click(screen.getByText('Save request'));
  const writes=()=>send.mock.calls.filter(([,init])=>init?.method==='POST');
  const id=writes()[0][1].headers.get('X-Operation-Id');
  expect(id).toBeTruthy();
  await act(async()=>{await router.navigate('/admin/other',{replace:true});});
  expect(location.pathname).toBe(trips);
  finish(new Response(null,{status:503}));
  await screen.findByText('Check and retry');
  await backAndStay();
  fireEvent.click(screen.getByText('Other'));
  expect(screen.getByRole('button',{name:'Close'})).toBeDisabled();
  expect(window.confirm).not.toHaveBeenCalled();
  expect(screen.getByText('Operation ID '+id)).toBeInTheDocument();
  expect(window.dispatchEvent(new Event('beforeunload',{cancelable:true}))).toBe(false);
  send.mockResolvedValueOnce(ok({state:'PENDING',units:[{requestUnitId:'unit',revision:1}]}));
  fireEvent.click(screen.getByText('Check and retry'));
  await screen.findByText(/Saved · Pending/);
  expect(send.mock.calls.filter(([url])=>url.includes('/operations/')).map(([url])=>url))
    .toEqual(Array(2).fill('/api/merchant/requests/operations/create/'+id));
  expect(writes()).toHaveLength(1);
  fireEvent.click(screen.getByText('Other'));
  await waitFor(()=>expect(location.pathname).toBe('/admin/other'));
  expect(window.confirm).not.toHaveBeenCalled();
});
