import {Alert,Button,Empty,Input,Spin,Tag} from 'antd';
import {useCallback,useEffect,useRef,useState} from 'react';
import {supportApi,type SupportConversation,type SupportMessage} from '../api';
import {useI18n} from '../i18n';
import {useChatWebSocket} from '../hooks/useChatWebSocket';

function formatMoney(locale:string,amount:string,currency:string){
 const value=Number(amount);
 if(!Number.isFinite(value))return amount;
 try{return new Intl.NumberFormat(locale,{style:'currency',currency}).format(value);}
 catch{return `${amount} ${currency}`.trim();}
}

export default function SupportThread({conversation,orderId,onChanged,viewer='BUYER'}:{conversation:SupportConversation;orderId?:number;onChanged?:(value:SupportConversation)=>void;viewer?:'BUYER'|'SUPPORT'}){
 const {t,locale}=useI18n();
 const [messages,setMessages]=useState<SupportMessage[]>([]);
 const [text,setText]=useState('');
 const [error,setError]=useState('');
 const [loading,setLoading]=useState(true);
 const [sending,setSending]=useState(false);
 const [peerReadId,setPeerReadId]=useState(0);
 const cursor=useRef(0),generation=useRef(0),sendingRef=useRef(false),changedRef=useRef(onChanged);
 changedRef.current=onChanged;
 const merge=useCallback((incoming:SupportMessage[])=>setMessages(old=>[...new Map([...old,...incoming].map(item=>[item.id,item])).values()].sort((a,b)=>a.id-b.id)),[]);
 const sync=useCallback(async(reset=false)=>{
  const run=generation.current;
  let after=reset?0:cursor.current;
  let viewerReadId=0;
  try{
   while(true){
    const view=await supportApi.thread(conversation.id,after);
    if(run!==generation.current)return;
    merge(view.messages);
    const peerReceipt=viewer==='BUYER'?view.conversation.supportReadMessageId:view.conversation.buyerReadMessageId;
    viewerReadId=viewer==='BUYER'?view.conversation.buyerReadMessageId??0:view.conversation.supportReadMessageId??0;
    if(peerReceipt)setPeerReadId(previous=>Math.max(previous,peerReceipt));
    after=Math.max(after,view.cursor);
    cursor.current=Math.max(cursor.current,after);
    if(!view.hasMore)break;
   }
   if(after>viewerReadId){
    const updated=await supportApi.read(conversation.id,after);
    if(run!==generation.current)return;
    changedRef.current?.(updated);
   }
   setError('');
  }catch(e){if(run===generation.current)setError((e as Error).message);}
  finally{if(run===generation.current)setLoading(false);}
 },[conversation.id,merge,viewer]);
 useEffect(()=>{
  generation.current++;
  cursor.current=0;
  sendingRef.current=false;
  setMessages([]);
  setPeerReadId(0);
  setLoading(true);
  setSending(false);
  setError('');
  void sync(true);
  return()=>{generation.current++;};
 },[conversation.id,sync]);
 useChatWebSocket({enabled:true,destination:`/topic/support/${conversation.id}`,onMessage:()=>void sync(),onConnect:({reconnected})=>{if(reconnected)void sync();}});
 async function send(){
  const value=text.trim();
  if(sendingRef.current||!value||value.length>4000)return;
  const run=generation.current,targetConversation=conversation.id,submittedText=text;
  sendingRef.current=true;
  setSending(true);
  setError('');
  try{
   const message=await supportApi.send(targetConversation,value,orderId);
   if(run!==generation.current)return;
   merge([message]);
   setText(current=>current===submittedText?'':current);
   await sync();
  }catch(e){if(run===generation.current)setError((e as Error).message);}
  finally{if(run===generation.current){sendingRef.current=false;setSending(false);}}
 }
 return <section className="support-thread" aria-label={t('support.thread')}>
  {error&&<Alert type="error" message={viewer==='SUPPORT'?t('errors.request_failed'):error} action={<Button onClick={()=>void sync()}>{t('support.retry')}</Button>}/>}
  {loading?<Spin/>:messages.length===0?<Empty description={t('support.empty')}/>:<div className="support-messages" aria-live="polite">{messages.map(message=><article key={message.id} className={'support-message '+(message.senderType==='BUYER'?'buyer':'agent')}><div>{message.text}</div>{message.order&&<aside className="support-order"><strong>{t('support.order')}</strong> {viewer==='BUYER'?<Tag>{message.order.status}</Tag>:
     ['NEW','CONFIRMED','PURCHASED','DELIVERED','SETTLED','CANCELLED'].includes(message.order.status)
     && <Tag>{t('enum.order_status.'+message.order.status)}</Tag>}<span>{t('price.reference_total')}: {formatMoney(locale,message.order.totalAmount,message.order.currency)}</span></aside>}<time dateTime={message.createdAt}>{new Intl.DateTimeFormat(locale,{dateStyle:'short',timeStyle:'short'}).format(new Date(message.createdAt))}</time>{message.senderType===viewer&&message.id<=peerReadId&&<span className="support-receipt">{t('support.message_read')}</span>}</article>)}</div>}
  <div className="support-composer">
   <div className="support-composer-field">
    <Input.TextArea value={text} maxLength={4000} autoSize={{minRows:2,maxRows:6}}
     aria-label={t('support.placeholder')} placeholder={t('support.placeholder')}
     onChange={event=>setText(event.target.value)}
     onPressEnter={event=>{if(!event.shiftKey){event.preventDefault();void send();}}}/>
    <span className="support-composer-count" aria-hidden="true">{text.length} / 4000</span>
   </div>
   <Button type="primary" loading={sending} disabled={sending||!text.trim()} onClick={()=>void send()}>{t('support.send')}</Button>
  </div>
 </section>;
}
