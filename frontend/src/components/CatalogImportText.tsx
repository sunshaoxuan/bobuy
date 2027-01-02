import {Button} from 'antd';
import {useLayoutEffect,useRef,useState} from 'react';
import {useI18n} from '../i18n';

export function downloadCatalogText(text:string,filename:string) {
  const url=URL.createObjectURL(new Blob([text],{type:'application/json'}));
  const link=document.createElement('a');
  link.href=url;
  link.download=filename;
  link.click();
  window.setTimeout(()=>URL.revokeObjectURL(url),1000);
}

// Keep the matching fields in the import payload, never echo them in the form.
export function CatalogImportText({label,loaded,disabled,onReplace}:{
  label:string;loaded:boolean;disabled?:boolean;onReplace:(value:string)=>void;
}) {
  const {t}=useI18n();
  const [help,setHelp]=useState(false);
  const request=useRef(0);
  // Ignore clipboard reads that finish after a new payload, another action or close.
  useLayoutEffect(()=>()=>{request.current++;},[onReplace,disabled]);

  function accept(text:string) {
    if(disabled)return;
    request.current++;
    setHelp(!text.trim());
    if(text.trim())onReplace(text);
  }

  async function readClipboard() {
    const ticket=++request.current;
    try {
      const text=await navigator.clipboard.readText();
      if(ticket===request.current)accept(text);
    } catch {
      if(ticket===request.current)setHelp(true);
    }
  }

  return <div role="group" aria-label={label} style={{marginBlock:12,overflowWrap:'anywhere'}}>
    <strong>{label}</strong>
    <div style={{display:'flex',flexWrap:'wrap',gap:8,marginBlock:6}}>
      <Button disabled={disabled} style={{minHeight:44,height:'auto',whiteSpace:'normal'}}
        onPaste={event=>{event.preventDefault();accept(event.clipboardData.getData('text/plain'));}}
        onKeyDown={event=>{if(event.key===' ')event.preventDefault();}}
        onClick={()=>void readClipboard()}>{t('catalog.paste')}</Button>
      {loaded&&<Button disabled={disabled} style={{minHeight:44}}
        onClick={()=>{request.current++;setHelp(false);onReplace('');}}>{t('catalog.clearPaste')}</Button>}
    </div>
    <div role="status">{t(loaded?'catalog.received':'catalog.waiting')}
      {help&&<div>{t('catalog.pasteHelp')}</div>}
    </div>
  </div>;
}
