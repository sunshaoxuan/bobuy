import {useEffect,useState,type ComponentType} from 'react';

type VoiceProps = {onTranscript:(text:string)=>void};
type VoiceWindow = Window & {__bobuyPurchaseVoice?:ComponentType<VoiceProps>};

/** Filled by the voice batch when recording is approved. Otherwise nothing is shown. */
export default function PurchaseVoiceHost({onTranscript}:{onTranscript:(text:string)=>void}) {
 const [Recorder,setRecorder]=useState<ComponentType<VoiceProps>|null>(null);
 useEffect(()=>{
  const read=()=>setRecorder(()=>(window as VoiceWindow).__bobuyPurchaseVoice??null);
  read();
  window.addEventListener('bobuy-purchase-voice',read);
  return ()=>window.removeEventListener('bobuy-purchase-voice',read);
 },[]);
 return Recorder?<Recorder onTranscript={onTranscript}/>:null;
}
