import {Alert,Button,Input,Modal,Spin} from 'antd';
import {useCallback,useEffect,useRef,useState} from 'react';
import {memoryApi,type MemoryFact} from '../api';
import {useI18n} from '../i18n';
import {useUserRole} from '../context/UserRoleContext';

const POLLABLE=new Set(['PENDING','DELETE_PENDING','DELETE_RETRY']);
export default function MemoryControls(){
 const {t,locale}=useI18n(),{user,logout}=useUserRole();
 const [facts,setFacts]=useState<MemoryFact[]>(),[error,setError]=useState(''),[mode,setMode]=useState<'clear'|'account'>(),[confirmation,setConfirmation]=useState(''),[state,setState]=useState(''),[busy,setBusy]=useState(false);
 const timer=useRef<number>(),cancelled=useRef(false),pollCount=useRef(0),accountRequest=useRef(false);
 const load=useCallback(async()=>{const value=await memoryApi.mine();if(!cancelled.current)setFacts(value);},[]);
 useEffect(()=>{cancelled.current=false;load().catch(e=>setError((e as Error).message));return()=>{cancelled.current=true;clearTimeout(timer.current);};},[load]);
 const poll=useCallback(async()=>{
  try{
   const value=await memoryApi.deletionStatus();
   if(cancelled.current)return;
   setState(value.state);
   if(value.accountDeleteRequested)accountRequest.current=true;
   if(['DELETED','COMPLETED'].includes(value.state)){
    await load();
    if(accountRequest.current)await logout();
    return;
   }
   if(POLLABLE.has(value.state)&&pollCount.current<15){pollCount.current++;timer.current=window.setTimeout(()=>void poll(),2000);}
  }catch(e){if(!cancelled.current)setError((e as Error).message);}
 },[load,logout]);
 async function submit(){
  if(!mode||confirmation!==user?.username)return;
  setBusy(true);setError('');clearTimeout(timer.current);pollCount.current=0;accountRequest.current=mode==='account';
  try{
   const value=await(mode==='clear'?memoryApi.clear(confirmation):memoryApi.deleteAccount(confirmation));
   setFacts([]);setState(value.state);setMode(undefined);setConfirmation('');
   if(POLLABLE.has(value.state))void poll();
   else if(['DELETED','COMPLETED'].includes(value.state)){await load();if(accountRequest.current)await logout();}
  }catch(e){setError((e as Error).message);}finally{setBusy(false);}
 }
 return <section className="memory-controls"><h2>{t('memory.title')}</h2><p>{t('memory.explanation')}</p>{error&&<Alert type="error" message={error}/>} {state&&<Alert type={state==='UNAVAILABLE'?'warning':'info'} message={t(state==='DELETED'||state==='COMPLETED'?'memory.completed':state==='UNAVAILABLE'?'memory.unavailable':'memory.accepted')}/>} {facts===undefined&&!error?<Spin/>:facts?.length?<ul>{facts.map(f=><li key={f.id}><span>{f.fact}</span>{(f.updatedAt||f.createdAt)&&<time>{t('memory.updated',{date:new Date(f.updatedAt||f.createdAt||'').toLocaleString(locale)})}</time>}</li>)}</ul>:<p>{t('memory.empty')}</p>}<div className="memory-actions"><Button danger onClick={()=>setMode('clear')}>{t('memory.clear')}</Button><Button danger type="text" onClick={()=>setMode('account')}>{t('memory.delete_account')}</Button></div><Modal open={!!mode} title={t(mode==='account'?'memory.confirm_account':'memory.confirm_clear')} onCancel={()=>{setMode(undefined);setConfirmation('');}} onOk={()=>void submit()} okButtonProps={{danger:true,disabled:confirmation!==user?.username,loading:busy}} okText={t('memory.confirm')} cancelText={t('memory.cancel')}><p>{t('memory.type_username',{username:user?.username??''})}</p><Input value={confirmation} onChange={e=>setConfirmation(e.target.value)} autoComplete="off"/></Modal></section>;
}
