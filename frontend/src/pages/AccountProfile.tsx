import {useCallback, useEffect, useRef, useState} from 'react';
import {Alert, Button, Form, Input, Select, Spin} from 'antd';
import {socialPlatformGroups,socialPlatformValue} from '../socialPlatforms';
import {api, storefrontApi, type SelfProfile, type SelfProfilePatch} from '../api';
import {getStoredAccessToken, getStoredAccessTokenExpiresAt, getStoredRefreshTokenExpiresAt, getStoredUser, storeAuthSession} from '../authStorage';
import {useI18n} from '../i18n';
import {Link} from 'react-router-dom';
import {EnvironmentOutlined, TeamOutlined, UserOutlined} from '@ant-design/icons';
import '../account.css';
import MemoryControls from '../components/MemoryControls';
import CustomerSso from '../components/CustomerSso';

export function AccountProfile({userId, verification, showBuyerMemory = false, compact = false, passwordChangeAvailable = false, allowSsoLink = false}: {userId:number; verification:(refresh:()=>Promise<void>, profile:SelfProfile)=>React.ReactNode; showBuyerMemory?:boolean; compact?:boolean; passwordChangeAvailable?:boolean; allowSsoLink?:boolean}) {
  const {t} = useI18n();
  const [form] = Form.useForm<SelfProfilePatch>();
  const [profile,setProfile] = useState<SelfProfile>();
  const [busy,setBusy] = useState(false), [error,setError] = useState(''), [saved,setSaved] = useState(false);
  const live = useRef(false);
  const refreshSequence = useRef(0);
  const current = useCallback(()=>live.current && !!getStoredAccessToken() && getStoredUser()?.id===userId,[userId]);
  const refresh = useCallback(async()=>{
    const sequence=++refreshSequence.current;
    const active=()=>current() && sequence===refreshSequence.current;
    try {
      // Independent reads can straddle an email change or verification. Accept
      // only an agreeing server pair; one fresh pair is the retry limit.
      for(let attempt=0;attempt<2;attempt++) {
        if(!active())return;
        const [next,session] = await Promise.all([storefrontApi.profile(),api.auth.me()]);
        if(!active())return;
        if(next.id!==userId || session.id!==userId)throw new Error(t('errors.request_failed'));
        if(next.email!==session.email || next.emailVerified!==session.emailVerified || next.username!==session.username || next.name!==session.name) {
          setProfile(undefined);setSaved(false);
          if(attempt===0)continue;
          throw new Error(t('errors.request_failed'));
        }
        setError('');setProfile(next);
        form.resetFields();
        form.setFieldsValue({...next,defaultAddress:next.defaultAddress??undefined,socialAccounts:next.socialAccounts.map(({platform,handle,displayName})=>({platform,handle,displayName}))});
        storeAuthSession({accessToken:getStoredAccessToken()!,accessTokenExpiresAt:getStoredAccessTokenExpiresAt(),refreshTokenExpiresAt:getStoredRefreshTokenExpiresAt(),user:session});
        return;
      }
    } catch(e) {
      if(!active())return;
      setProfile(undefined);setSaved(false);setError((e as Error).message);
      throw e;
    }
  },[current,form,t,userId]);
  useEffect(()=>{
    live.current=true;
    void refresh().catch(()=>{});
    return ()=>{live.current=false;};
  },[refresh,current]);
  async function submit(values:SelfProfilePatch) {
    if(!current())return;
    setBusy(true);setError('');setSaved(false);
    try {
      // Send only editable social fields, never the trusted verification flag.
      const socialAccounts=(values.socialAccounts??[]).map(({platform,handle,displayName})=>({platform,handle,displayName}));
      const defaultAddress=values.defaultAddress && Object.values(values.defaultAddress).some(value=>value!=null && String(value).trim()) ? values.defaultAddress : null;
      if(compact) await storefrontApi.saveProfile({email:values.email});
      else await storefrontApi.saveProfile({name:values.name,email:values.email,phone:values.phone??null,defaultAddress,socialAccounts});
      if(!current())return;
      const refreshed=refresh(), sequence=refreshSequence.current;
      await refreshed;
      if(current() && sequence===refreshSequence.current)setSaved(true);
    } catch(e) {if(current())setError((e as Error).message);}
    finally {if(current())setBusy(false);}
  }
  if (compact) return <section className="account-profile compact-account-profile" aria-label={t('profile.title')}>
    {error&&<Alert type="error" message={t(error)}/>}
    {saved&&<Alert type="success" message={t('profile.saved')}/>}
    {!profile ? error?<Button onClick={()=>void refresh().catch(()=>{})}>{t('maintenance.retry')}</Button>:<Spin/> : <>
      <p>{t('store.username')} · <strong>{profile.username}</strong></p>
      {passwordChangeAvailable&&<Link to="/forgot-password">{t('mobile.change_password')}</Link>}
      <Form form={form} layout="vertical" requiredMark={false} onFinish={submit} disabled={busy}>
        <Form.Item name="email" label={t('store.email')} rules={[{required:true,type:'email',max:254,message:t('store.email_required')}]}>
          <Input type="email" autoComplete="email" maxLength={254}/>
        </Form.Item>
        <Button type="primary" htmlType="submit" loading={busy}>{t('profile.save')}</Button>
      </Form>
      {verification(refresh,profile)}
      {allowSsoLink && <CustomerSso link />}
      <Link to="/account/addresses">{t('mobile.addresses')}</Link>
    </>}
  </section>;
  return <section className="account-profile" aria-label={t('profile.title')}>
    <header className="profile-heading"><h2>{t('profile.title')}</h2>{profile&&<span>{t('store.username')} · {profile.username}</span>}</header>
    {error&&<Alert type="error" message={error}/>}
    {saved&&<Alert type="success" message={t('profile.saved')}/>}
    {!profile?error?<Button onClick={()=>void refresh().catch(()=>{})}>{t('maintenance.retry')}</Button>:<Spin/>:<>
      <div className="profile-layout">
      <Form className="profile-edit-form" form={form} layout="vertical" requiredMark={false} onFinish={submit} disabled={busy} scrollToFirstError={{block:'center',scrollMode:'always'}}>
        <section className="profile-block profile-basic" aria-labelledby="profile-basic-title">
        <header className="profile-block-heading"><UserOutlined/><h3 id="profile-basic-title">{t('profile.basics')}</h3></header>
        <div className="profile-basic-fields">
        <Form.Item name="name" label={t('profile.name')} rules={[{required:true,whitespace:true,max:100,message:t('profile.required')}]}><Input autoComplete="name" maxLength={100}/></Form.Item>
        <Form.Item name="phone" label={t('profile.phone')}><Input autoComplete="tel" maxLength={50}/></Form.Item>
        <Form.Item name="email" label={t('store.email')} rules={[{required:true,type:'email',max:254,message:t('store.email_required')}]}><Input type="email" autoComplete="email" maxLength={254}/></Form.Item>
        </div>
        <p className="profile-hint">{t('profile.email_hint')}</p>
        </section>
        <section className="profile-block profile-address" aria-labelledby="profile-address-title">
        <header className="profile-block-heading"><EnvironmentOutlined/><h3 id="profile-address-title">{t('profile.address')}</h3></header><p className="profile-hint">{t('profile.optional')}</p>
          <div className="profile-address-fields">
          {(['contactName','phone','countryRegion','city','addressLine','postalCode'] as const).map(field=><Form.Item key={field} name={['defaultAddress',field]} label={t('profile.'+field)}><Input maxLength={field==='addressLine'?1000:field==='postalCode'?30:field==='phone'?50:100}/></Form.Item>)}
          </div><div className="profile-block-actions"><Button type="text" danger onClick={()=>form.setFieldValue('defaultAddress',null)}>{t('profile.clear_address')}</Button></div>
        </section>
        <section className="profile-block profile-social" aria-labelledby="profile-social-title">
          <header className="profile-block-heading"><TeamOutlined/><h3 id="profile-social-title">{t('profile.social')}</h3></header><p className="profile-hint">{t('profile.optional')}</p>
          <Form.List name="socialAccounts">{(fields,{add,remove})=><>
            {!fields.length&&<p className="profile-empty">{t('profile.social_empty')}</p>}
            {fields.map(field=><fieldset className="profile-social-account" key={field.key}>
              <legend>{t('profile.social')} {field.name+1}</legend>
              <Form.Item name={[field.name,'platform']} label={t('profile.platform')} getValueProps={value=>({value:socialPlatformValue(value)})} rules={[{validator:(_,value)=>socialPlatformValue(value)?Promise.resolve():Promise.reject(new Error(t('profile.choose_platform')))}]}>
                <Select showSearch virtual={false} optionFilterProp="label" placeholder={t('profile.choose_platform')} notFoundContent={<span className="profile-platform-empty">{t('profile.platform_not_found')}</span>} options={socialPlatformGroups.map(group=>({label:t('profile.platform_group_'+group.key),options:group.options.map(({value,label})=>({value,label}))}))} popupClassName="profile-platform-menu" listHeight={264}/>
              </Form.Item>
              {(['handle','displayName'] as const).map(name=><Form.Item key={name} name={[field.name,name]} label={t('profile.'+name)} rules={name==='displayName'?[]:[{required:true,whitespace:true,message:t('profile.required')}]}><Input maxLength={name==='handle'?200:100}/></Form.Item>)}
              <Button type="text" danger onClick={()=>remove(field.name)}>{t('profile.remove')}</Button>
            </fieldset>)}
            <Button disabled={busy||fields.length>=10} onClick={()=>add({platform:'',handle:'',displayName:''})}>{t('profile.add_social')}</Button>
          </>}</Form.List>
        </section>
        <div className="profile-save"><Button type="primary" htmlType="submit" loading={busy}>{t('profile.save')}</Button></div>
      </Form>
      <div className="profile-verification">{verification(refresh,profile)}{allowSsoLink && <CustomerSso link />}{showBuyerMemory && <MemoryControls/>}</div>
      </div>
    </>}
  </section>;
}
