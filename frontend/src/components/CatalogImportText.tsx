import {Input} from 'antd';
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
  return <label style={{display:'block',marginBlock:12,overflowWrap:'anywhere'}}>
    <span aria-live="polite">{loaded?t('catalog.received'):t('catalog.paste')}</span>
    <Input.TextArea aria-label={label} disabled={disabled} rows={2} value="" placeholder={label}
      onChange={event=>onReplace(event.target.value)}/>
  </label>;
}
