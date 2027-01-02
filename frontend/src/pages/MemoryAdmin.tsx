import {Alert,Button,Input,Modal,Select,Spin} from 'antd';
import {useEffect,useState} from 'react';
import {api,memoryApi,type ManagedUser,type MemoryFact} from '../api';
import {useI18n} from '../i18n';
import './PlatformWork.css';

export default function MemoryAdmin(){
 const {t}=useI18n();
 const [buyers,setBuyers]=useState<ManagedUser[]>([]);
 const [buyer,setBuyer]=useState<ManagedUser>();
 const [facts,setFacts]=useState<MemoryFact[]>();
 const [failed,setFailed]=useState(false);
 const [loading,setLoading]=useState(true);
 const [confirming,setConfirming]=useState(false);
 const [confirmation,setConfirmation]=useState('');
 const phrase=buyer ? 'DELETE '+buyer.username : '';
 const target=buyer && <strong>{buyer.name} · @{buyer.username}</strong>;
 async function load(){
  setLoading(true);
  setFailed(false);
  try{setBuyers((await api.adminUsers()).filter(user=>user.roles.includes('CUSTOMER')));}
  catch{setFailed(true);}
  finally{setLoading(false);}
 }
 useEffect(()=>{void load();},[]);
 async function search(){
  if(!buyer||loading)return;
  setFacts(undefined);
  setLoading(true);
  setFailed(false);
  try{setFacts(await memoryApi.adminList(buyer.id));}
  catch{setFailed(true);}
  finally{setLoading(false);}
 }
 function close(){setConfirming(false);setConfirmation('');}
 async function clear(){
  if(!buyer||!facts?.length||!confirming||loading||confirmation!==phrase)return;
  setLoading(true);
  try{
   await memoryApi.adminClear(buyer.id,'DELETE '+buyer.id);
   setFacts([]);
  }catch{setFacts(undefined);setFailed(true);}
  finally{close();setLoading(false);}
 }
 return <section className="memory-admin">
  <header><h1>{t('memory.admin_title')}</h1><p>{t('memory.pickBuyer')}</p></header>
  {failed&&<Alert type="error" message={t('memory.unavailable')} action={!buyers.length&&<Button onClick={load}>{t('accounts.retry')}</Button>}/>}
  <div className="memory-admin-search">
   <Select showSearch optionFilterProp="label" aria-label={t('memory.pickBuyer')} placeholder={t('accounts.username')}
    value={buyer?.username} disabled={loading||confirming} popupClassName="memory-choices"
    options={buyers.map(user=>({value:user.username,label:user.name+' · @'+user.username}))}
    onChange={name=>{setBuyer(buyers.find(user=>user.username===name));setFacts(undefined);setFailed(false);close();}}/>
   <Button type="primary" disabled={!buyer||loading||confirming} onClick={search}>{t('memory.search')}</Button>
  </div>
  {target}
  {loading?<Spin/>:facts?.length?<><ul className="memory-results">{facts.map(fact=><li key={fact.id}>{fact.fact}</li>)}</ul>
   <Button danger onClick={()=>setConfirming(true)}>{t('memory.admin_clear')}</Button></>:facts?<p>{t('memory.empty')}</p>:null}
  <Modal className="memory-check" open={confirming} title={t('memory.admin_confirm')} okText={t('memory.confirm')}
   cancelText={t('memory.cancel')} confirmLoading={loading} cancelButtonProps={{disabled:loading}}
   okButtonProps={{danger:true,disabled:!phrase||confirmation!==phrase}} onOk={clear} onCancel={()=>!loading&&close()}>
   {target}
   <p>{t('memory.admin_type',{value:phrase})}</p>
   <Input aria-label={t('memory.admin_confirm')} value={confirmation} onChange={event=>setConfirmation(event.target.value)} autoComplete="off" disabled={loading}/>
  </Modal>
 </section>;
}
