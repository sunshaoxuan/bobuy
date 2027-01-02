import {Alert,Button,Input,Modal,Spin} from 'antd';
import {useState} from 'react';
import {memoryApi,type MemoryFact} from '../api';
import {useI18n} from '../i18n';

export default function MemoryAdmin(){
 const {t}=useI18n();
 const [input,setInput]=useState(''),[buyerId,setBuyerId]=useState<number>(),[facts,setFacts]=useState<MemoryFact[]>(),[error,setError]=useState(''),[loading,setLoading]=useState(false),[confirming,setConfirming]=useState(false),[confirmation,setConfirmation]=useState('');
 const valid=/^[1-9]\d*$/.test(input)&&Number.isSafeInteger(Number(input));
 async function search(){if(!valid)return;const id=Number(input);setLoading(true);setError('');try{setFacts(await memoryApi.adminList(id));setBuyerId(id);}catch(e){setError((e as Error).message);}finally{setLoading(false);}}
 async function clear(){if(!buyerId||confirmation!==`DELETE ${buyerId}`)return;setLoading(true);setError('');try{await memoryApi.adminClear(buyerId,confirmation);setFacts([]);setConfirming(false);setConfirmation('');}catch(e){setError((e as Error).message);}finally{setLoading(false);}}
 return <section className="memory-admin"><header><h1>{t('memory.admin_title')}</h1><p>{t('memory.admin_hint')}</p></header>{error&&<Alert type="error" message={error}/>}<div className="memory-admin-search"><Input aria-label={t('memory.buyer_id')} value={input} inputMode="numeric" onChange={event=>setInput(event.target.value.trim())} placeholder={t('memory.buyer_id')} onPressEnter={()=>void search()}/><Button type="primary" disabled={!valid} onClick={()=>void search()}>{t('memory.search')}</Button></div>{loading?<Spin/>:facts?.length?<ul className="memory-results">{facts.map(fact=><li key={fact.id}>{fact.fact}</li>)}</ul>:facts?<p>{t('memory.empty')}</p>:null}{buyerId&&<Button danger disabled={loading} onClick={()=>setConfirming(true)}>{t('memory.admin_clear')}</Button>}<Modal open={confirming} title={t('memory.admin_confirm')} okText={t('memory.confirm')} cancelText={t('memory.cancel')} okButtonProps={{danger:true,disabled:confirmation!==`DELETE ${buyerId}`}} onOk={()=>void clear()} onCancel={()=>{setConfirming(false);setConfirmation('');}}><p>{t('memory.admin_type',{value:`DELETE <${t('memory.buyer_id')}>`})}</p><Input aria-label={t('memory.admin_confirm')} value={confirmation} onChange={event=>setConfirmation(event.target.value)} autoComplete="off"/></Modal></section>;
}
