import {Alert,Button,Empty,Input,Spin,Tag} from 'antd';
import {useCallback,useEffect,useRef,useState} from 'react';
import {supportApi,type SupportConversation,type SupportMessage} from '../api';
import {useI18n} from '../i18n';
import {useChatWebSocket} from '../hooks/useChatWebSocket';

export default function SupportThread({conversation,orderId,onChanged}:{conversation:SupportConversation;orderId?:number;onChanged?:(value:SupportConversation)=>void}){
 const {t,locale}=useI18n(),[messages,setMessages]=useState<SupportMessage[]>([]),[text,setText]=useState(''),[error,setError]=useState(''),[loading,setLoading]=useState(true),[sending,setSending]=useState(false);const cursor=useRef(0),generation=useRef(0);
 const merge=useCallback((incoming:SupportMessage[])=>setMessages(old=>[...new Map([...old,...incoming].map(item=>[item.id,item])).values()].sort((a,b)=>a.id-b.id)),[]);
 const sync=useCallback(async(reset=false)=>{const run=generation.current;try{const view=await supportApi.thread(conversation.id,reset?0:cursor.current);if(run!==generation.current)return;merge(view.messages);cursor.current=Math.max(cursor.current,view.cursor);if(view.cursor)onChanged?.(await supportApi.read(conversation.id,view.cursor));setError('');}catch(e){if(run===generation.current)setError((e as Error).message);}finally{if(run===generation.current)setLoading(false);}},[conversation.id,merge,onChanged]);
 useEffect(()=>{generation.current++;cursor.current=0;setMessages([]);setLoading(true);void sync(true);return()=>{generation.current++;};},[conversation.id,sync]);
 useChatWebSocket({enabled:true,destination:`/topic/support/${conversation.id}`,onMessage:()=>void sync(),onConnect:({reconnected})=>{if(reconnected)void sync();}});
 async function send(){const value=text.trim();if(!value||value.length>4000)return;setSending(true);setError('');try{const message=await supportApi.send(conversation.id,value,orderId);merge([message]);cursor.current=Math.max(cursor.current,message.id);setText('');void sync();}catch(e){setError((e as Error).message);}finally{setSending(false);}}
 return <section className="support-thread" aria-label={t('support.thread')}>
  {error&&<Alert type="error" message={error} action={<Button onClick={()=>void sync()}>{t('support.retry')}</Button>}/>} {loading?<Spin/>:messages.length===0?<Empty description={t('support.empty')}/>:<div className="support-messages" aria-live="polite">{messages.map(message=><article key={message.id} className={'support-message '+(message.senderType==='BUYER'?'buyer':'agent')}><div>{message.text}</div>{message.order&&<aside className="support-order"><strong>{t('support.order')} {message.order.businessId||'#'+message.order.id}</strong><Tag>{message.order.status}</Tag><span>{new Intl.NumberFormat(locale,{style:'currency',currency:message.order.currency}).format(Number(message.order.totalAmount))}</span></aside>}<time dateTime={message.createdAt}>{new Intl.DateTimeFormat(locale,{dateStyle:'short',timeStyle:'short'}).format(new Date(message.createdAt))}</time></article>)}</div>}
  <div className="support-composer"><Input.TextArea value={text} maxLength={4000} showCount autoSize={{minRows:2,maxRows:6}} placeholder={t('support.placeholder')} onChange={e=>setText(e.target.value)} onPressEnter={e=>{if(!e.shiftKey){e.preventDefault();void send();}}}/><Button type="primary" loading={sending} disabled={!text.trim()} onClick={()=>void send()}>{t('support.send')}</Button></div>
 </section>;
}
