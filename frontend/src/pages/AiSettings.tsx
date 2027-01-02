import { useEffect, useState } from 'react';
import { Alert, Button, Form, Input, Popconfirm, Select, Skeleton, Tag } from 'antd';
import { ReloadOutlined, RobotOutlined, SaveOutlined, SearchOutlined, UndoOutlined } from '@ant-design/icons';
import { api, type AiSettingsView } from '../api';
import { useI18n } from '../i18n';

type FormValue={endpoint:string;apiKey:string;model:string};
export default function AiSettings(){
 const {locale,t}=useI18n();const [form]=Form.useForm<FormValue>();const [saved,setSaved]=useState<AiSettingsView|null>(null);
 const [models,setModels]=useState<string[]>([]);const [busy,setBusy]=useState<'load'|'models'|'save'|'restore'|null>('load');
 const [loadFailed,setLoadFailed]=useState(false);const [notice,setNotice]=useState<{type:'success'|'error'|'warning';key:string}>();
 const apply=(value:AiSettingsView)=>{setSaved(value);setModels(value.model?[value.model]:[]);form.setFieldsValue({endpoint:value.endpoint,model:value.model,apiKey:''});};
 const load=async()=>{setBusy('load');setLoadFailed(false);setNotice(undefined);try{const value=await api.aiSettings();if(!value)throw new Error();apply(value);}catch{setLoadFailed(true);}finally{setBusy(null);}};
 useEffect(()=>{void load();},[]);
 const changed=()=>{setModels([]);form.setFieldValue('model',undefined);setNotice(undefined);};
 const discover=async()=>{try{const {endpoint,apiKey=''}=await form.validateFields(['endpoint','apiKey']);const selected=form.getFieldValue('model');setBusy('models');setNotice(undefined);const value=await api.discoverAiModels(endpoint,apiKey);const candidates=value?.models??[];setModels(candidates);form.setFieldValue('model',candidates.includes(selected)?selected:undefined);setNotice({type:'success',key:'ai.models_loaded'});}catch{setModels([]);form.setFieldValue('model',undefined);setNotice({type:'error',key:'ai.discovery_failed'});}finally{setBusy(null);}};
 const save=async(values:FormValue)=>{if(!saved||!models.includes(values.model))return;setBusy('save');setNotice(undefined);try{const value=await api.saveAiSettings({revision:saved.revision,...values,apiKey:values.apiKey||''});apply(value);setNotice({type:'success',key:'ai.saved'});}catch{setNotice({type:'error',key:'ai.save_failed'});}finally{setBusy(null);}};
 const restore=async()=>{if(!saved)return;setBusy('restore');setNotice(undefined);try{apply(await api.restoreAiSettings(saved.revision));setNotice({type:'success',key:'ai.restored'});}catch{setNotice({type:'error',key:'ai.restore_failed'});}finally{setBusy(null);}};
 return <section className="mail-settings-page ai-settings-page" aria-busy={!!busy}>
  <header className="mail-page-heading"><div><div className="mail-eyebrow"><RobotOutlined/>{t('ai.eyebrow')}</div><h1>{t('ai.title')}</h1><p>{t('ai.subtitle')}</p></div>{saved&&<Tag>{t(saved.updatedAt?'ai.saved_state':'ai.baseline_state')}</Tag>}</header>
  {loadFailed&&<Alert type="error" showIcon message={t('ai.load_failed')} action={<Button aria-label={t('ai.retry')} onClick={()=>void load()}>{t('accounts.retry')}</Button>}/>}
  {notice&&<Alert type={notice.type} showIcon message={t(notice.key)}/>} {!saved&&busy==='load'&&<div className="mail-panel"><Skeleton active/></div>}
  {saved&&<Form form={form} layout="vertical" requiredMark={false} onFinish={save} className="mail-panel mail-config">
   {!saved.secretKeyReady&&<Alert type="warning" showIcon message={t('ai.key_missing')} description={t('ai.key_missing_help')}/>}
   <Form.Item name="endpoint" label={t('ai.endpoint')} rules={[{required:true,message:t('mail.required')},{type:'url',message:t('ai.endpoint_invalid')}]}><Input autoComplete="url" maxLength={2048} onChange={changed}/></Form.Item>
   <Form.Item name="apiKey" label={t('ai.api_key')} extra={t(saved.apiKeyStored?'ai.key_keep':'ai.key_optional')}><Input.Password visibilityToggle={false} autoComplete="new-password" maxLength={4096} onChange={changed}/></Form.Item>
   <Button icon={<SearchOutlined/>} loading={busy==='models'} disabled={!!busy} onClick={()=>void discover()}>{t('ai.discover')}</Button>
   <Form.Item name="model" label={t('ai.primary_model')} rules={[{required:true,message:t('ai.select_model')}]}><Select aria-label={t('ai.primary_model')} disabled={!models.length||!!busy} options={models.map(value=>({value,label:value}))} placeholder={t(models.length?'ai.select_model':'ai.discover_first')}/></Form.Item>
   <p className="mail-small">{t('ai.scope')}</p><footer className="mail-form-actions"><Button type="primary" htmlType="submit" icon={<SaveOutlined/>} loading={busy==='save'} disabled={!!busy||!models.length}>{t('ai.save')}</Button>
    <Button icon={<ReloadOutlined/>} disabled={!!busy} onClick={()=>void load()}>{t('mail.reload')}</Button><Popconfirm overlayClassName="config-check" title={t('ai.confirmRestore')} okText={t('ai.restore')} cancelText={t('common.cancel')} onConfirm={restore} disabled={!!busy}>
     <Button loading={busy==='restore'} disabled={!!busy}><span className={locale==='en-US'?'ai-restore-content':undefined}><UndoOutlined/><span>{t('ai.restore')}</span></span></Button>
    </Popconfirm></footer>
  </Form>}
 </section>;
}
