import {Alert,Button,Space} from 'antd';
import {useEffect,useRef,useState} from 'react';
import {cartAudioApi,type AudioCapability} from '../cartAudioApi';
import {useI18n} from '../i18n';
import {voiceText} from '../purchaseVoiceText';

type Phase = 'idle'|'requesting'|'recording'|'ready'|'sending';

export default function PurchaseRequestRecorder({onTranscript}:{onTranscript:(text:string)=>void}) {
 const {locale}=useI18n();
 const text=voiceText(locale);
 const [capability,setCapability]=useState<AudioCapability>();
 const [phase,setPhase]=useState<Phase>('idle');
 const [error,setError]=useState('');
 const [elapsed,setElapsed]=useState(0);
 const recorder=useRef<MediaRecorder>();
 const stream=useRef<MediaStream>();
 const chunks=useRef<Blob[]>([]);
 const clip=useRef<{blob:Blob;seconds:number}>();
 const started=useRef(0);
 const timer=useRef<number>();
 const request=useRef<AbortController>();
 const capture=useRef(0);
 const release=()=>{capture.current++;if(recorder.current){recorder.current.onstop=null;recorder.current.onerror=null;recorder.current.ondataavailable=null;if(recorder.current.state!=='inactive')recorder.current.stop();}if (timer.current) window.clearInterval(timer.current);timer.current=undefined;stream.current?.getTracks().forEach(track=>track.stop());stream.current=undefined;recorder.current=undefined;};
 const clear=()=>{request.current?.abort();request.current=undefined;release();chunks.current=[];clip.current=undefined;setElapsed(0);setPhase('idle');setError('');};
 useEffect(()=>{
  let current=true;
  void cartAudioApi.capability().then(value=>{if (current) setCapability(value);}).catch(()=>{if (current) setCapability({enabled:false,mimeTypes:[],maxDurationSeconds:60,maxBytes:0});});
  const leave=clear;
  const onHide=()=>{if (document.visibilityState==='hidden') leave();};
  window.addEventListener('pagehide',leave);
  document.addEventListener('visibilitychange',onHide);
  return ()=>{current=false;window.removeEventListener('pagehide',leave);document.removeEventListener('visibilitychange',onHide);request.current?.abort();release();chunks.current=[];clip.current=undefined;};
 },[]);
 if (!capability?.enabled) return null;
 const config=capability;
 const stop=()=>{if (recorder.current?.state==='recording') recorder.current.stop();};
 async function start() {
  clear();
  if (!navigator.mediaDevices?.getUserMedia||typeof MediaRecorder==='undefined') {setError(text.unsupported);return;}
  const mime=config.mimeTypes.find(type=>MediaRecorder.isTypeSupported(type));
  if (!mime) {setError(text.format);return;}
  const attempt=++capture.current;
  setPhase('requesting');
  try {
   const media=await navigator.mediaDevices.getUserMedia({audio:true});
   if (attempt!==capture.current) {media.getTracks().forEach(track=>track.stop());return;}
   stream.current=media;
   const active=new MediaRecorder(media,{mimeType:mime});
   recorder.current=active;chunks.current=[];started.current=performance.now();
   active.ondataavailable=event=>{if (event.data.size) chunks.current.push(event.data);};
   active.onerror=()=>{release();setPhase('idle');setError(text.failed);};
   active.onstop=()=>{
    const seconds=Math.min(config.maxDurationSeconds,(performance.now()-started.current)/1000);
    const blob=new Blob(chunks.current,{type:mime});
    release();
    if (!blob.size||blob.size>config.maxBytes) {chunks.current=[];setPhase('idle');setError(text.size);return;}
    clip.current={blob,seconds};chunks.current=[];setElapsed(Math.ceil(seconds));setPhase('ready');
   };
   active.start(250);setPhase('recording');
   timer.current=window.setInterval(()=>{const seconds=Math.ceil((performance.now()-started.current)/1000);setElapsed(seconds);if (seconds>=config.maxDurationSeconds) stop();},250);
  } catch { if(attempt===capture.current){release();setPhase('idle');setError(text.permission);} }
 }
 async function send() {
  if (!clip.current) return;
  setPhase('sending');setError('');
  const controller=new AbortController();request.current=controller;
  try {
   const result=await cartAudioApi.transcribe(clip.current.blob,clip.current.seconds,locale,controller.signal);
   if (!controller.signal.aborted) {onTranscript(result.text);clear();}
  } catch { if (!controller.signal.aborted) {setPhase('ready');setError(text.failed);} }
  finally { if (request.current===controller) request.current=undefined; }
 }
 return <div className="purchase-recorder">
  {error&&<Alert type="warning" message={error}/>}
  <p>{text.disclosure}</p>
  <Space wrap>
   {phase==='idle'&&<Button onClick={()=>void start()}>{text.start}</Button>}
   {phase==='requesting'&&<Button onClick={clear}>{text.cancel}</Button>}
   {phase==='recording'&&<><Button danger onClick={stop}>{text.stop} ({elapsed}s)</Button><Button onClick={clear}>{text.cancel}</Button></>}
   {phase==='ready'&&<><Button type="primary" onClick={()=>void send()}>{text.send} ({elapsed}s)</Button><Button onClick={clear}>{text.cancel}</Button></>}
   {phase==='sending'&&<><Button loading disabled>{text.sending}</Button><Button onClick={clear}>{text.cancel}</Button></>}
  </Space>
 </div>;
}
