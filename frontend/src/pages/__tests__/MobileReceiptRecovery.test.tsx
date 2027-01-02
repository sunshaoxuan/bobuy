import {fireEvent,render,screen,waitFor} from '@testing-library/react';
import {expect,it,vi} from 'vitest';
import {I18nProvider} from '../../i18n';
import {authorizedFetch} from '../../api';
import MobileReceipts from '../MobileReceipts';

vi.mock('../../api',()=>({authorizedFetch:vi.fn()}));
vi.mock('../../merchantOperation',()=>({currentOwner:()=>'1000'}));

it.each(['','/r'])('retains the committed operation when GET %s fails',async failedPath=>{
 const ticket={id:'r',number:'123',store:'Shop',currency:'JPY',paid:400};
 const lines=[{lineId:'l',label:'Tea',quantity:1,personal:true,gross:400,discount:0,shares:[]}];
 const keys:string[]=[];
 const lookups:string[]=[];
 let fail=true;
 vi.mocked(authorizedFetch).mockImplementation(async (url,init)=>{
  const path=url.split('/receipts')[1];
  const ok=(data:unknown)=>Response.json({status:'success',data});
  if(path==='/enabled')return ok(true);
  if(path==='/confirm'){
   keys.push(new Headers(init?.headers).get('X-Operation-Id')!);
   return ok({receiptId:'r',revision:1});
  }
  if(path.startsWith('/operations/confirm/')){
   lookups.push(path.split('/').pop()!);
   return ok({receiptId:'r',revision:1});
  }
  if(path===failedPath && keys.length && fail){fail=false;return new Response(null,{status:503});}
  if(path==='')return ok({tickets:[ticket],units:[]});
  return ok({scans:[],detail:{ticket,possibleDuplicates:[],review:{receiptId:'r',revision:keys.length,lines},
   status:{reconciled:keys.length>0}}});
 });
 render(<I18nProvider><MobileReceipts trip={7} offline={false} customers={new Map()}/></I18nProvider>);
 fireEvent.click(await screen.findByText('核小票'));
 fireEvent.click(await screen.findByText(/Shop/));
 const save=await screen.findByRole('button',{name:'确认分配'});
 await waitFor(()=>expect(save).toBeEnabled());
 fireEvent.click(save);
 const retry=await screen.findByText('查询回执并重试');
 expect(save).toBeDisabled();
 fireEvent.click(retry);
 expect(await screen.findByText('已保存 · 1')).toBeVisible();
 expect(screen.getByText('已核清')).toBeVisible();
 expect(keys).toHaveLength(1);
 expect(lookups).toEqual(keys);
 expect(screen.queryByText('查询回执并重试')).toBeNull();
});
