import './PlatformWork.css';
import {Alert,Badge,Empty,Input,Spin} from 'antd';
import {SearchOutlined} from '@ant-design/icons';
import {useCallback,useEffect,useMemo,useRef,useState} from 'react';
import {supportApi,type MemoryFact,type SupportConversation} from '../api';
import SupportThread from '../components/SupportThread';
import {useI18n} from '../i18n';

export default function SupportWorkspace(){
 const {t,locale}=useI18n();
 const [rows,setRows]=useState<SupportConversation[]>([]),[selected,setSelected]=useState<SupportConversation>(),[search,setSearch]=useState(''),[error,setError]=useState(''),[loading,setLoading]=useState(true),[facts,setFacts]=useState<MemoryFact[]>(),[memoryError,setMemoryError]=useState(false);
 const selectedId=selected?.id;
 const memoryRequest=useRef(0);
 const refresh=useCallback(()=>supportApi.inbox(search).then(value=>{setRows(value);setError('');}).catch(()=>setError('errors.request_failed')).finally(()=>setLoading(false)),[search]);
 const updateConversation=useCallback((value:SupportConversation)=>{
  setSelected(current=>current?.id===value.id?value:current);
  setRows(old=>old.map(item=>item.id===value.id?value:item));
 },[]);
 useEffect(()=>{const timer=setTimeout(refresh,250);return()=>clearTimeout(timer);},[refresh]);
 useEffect(()=>{const visible=()=>{if(document.visibilityState==='visible')void refresh();};window.addEventListener('focus',visible);document.addEventListener('visibilitychange',visible);const timer=setInterval(visible,30000);return()=>{clearInterval(timer);window.removeEventListener('focus',visible);document.removeEventListener('visibilitychange',visible);};},[refresh]);
 useEffect(()=>{
  const request=++memoryRequest.current;
  setFacts(undefined);
  setMemoryError(false);
  if(selectedId===undefined)return;
  supportApi.memories(selectedId).then(value=>{if(request===memoryRequest.current&&selectedId===selected?.id)setFacts(value);}).catch(()=>{if(request===memoryRequest.current&&selectedId===selected?.id)setMemoryError(true);});
  return()=>{memoryRequest.current++;};
 },[selectedId]);
 const thread=useMemo(()=>selected?<SupportThread key={selected.id} conversation={selected} viewer="SUPPORT" onChanged={updateConversation}/>:<Empty description={t('support.choose')}/>,[selected?.id,updateConversation,t]);
 return <div className="support-workspace">
  <header>
   <h1>{t('support.workspace')}</h1>
   <Input className="support-search" allowClear prefix={<SearchOutlined/>} value={search}
    onChange={event=>setSearch(event.target.value)} aria-label={t('support.search')} placeholder={t('support.search')}/>
  </header>
  {error&&<Alert type="error" message={t(error)}/>}<div className="support-workspace-grid"><nav aria-label={t('support.conversations')}><h2>{t('support.conversations')}</h2>{loading?<Spin/>:rows.length?rows.map((row,i)=><button type="button" aria-current={selectedId===row.id} className={selectedId===row.id?'active':''} key={row.id} onClick={()=>setSelected(row)}><strong>{t('support.buyer')} {i+1}</strong><Badge count={row.supportUnread}/><time>{new Date(row.lastMessageAt).toLocaleString(locale)}</time></button>):<Empty description={t('support.no_conversations')}/>}</nav>{(selected || rows.length > 0) && <main>{thread}</main>}{selected && <aside><h2>{t('support.memory')}</h2>{memoryError?<Alert type="warning" message={t('support.memory_unavailable')}/>:facts===undefined&&selected?<Spin/>:facts?.length?<ul>{facts.map(f=><li key={f.id}><span>{f.fact}</span>{(f.updatedAt||f.createdAt)&&<time dateTime={f.updatedAt||f.createdAt}>{t('memory.updated',{date:new Date(f.updatedAt||f.createdAt||'').toLocaleString(locale)})}</time>}</li>)}</ul>:selected?<p>{t('support.memory_empty')}</p>:null}</aside>}</div></div>;
}
