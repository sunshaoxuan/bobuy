import {AppleFilled, GoogleOutlined} from '@ant-design/icons';
import {Alert, Button, Input} from 'antd';
import {useEffect, useRef, useState} from 'react';
import {api, type CustomerSsoConfig} from '../api';
import {storeAuthSession} from '../authStorage';
import type {CustomerFirebaseIntent, CustomerProvider} from '../customerFirebase';
import {useI18n} from '../i18n';
import './CustomerSso.css';

type GetToken = (provider: CustomerProvider, intent?: CustomerFirebaseIntent) => Promise<string>;
const providers = [
  {id:'google.com', enabled:'googleEnabled', label:'Google', icon:<GoogleOutlined aria-hidden />},
  {id:'apple.com', enabled:'appleEnabled', label:'Apple', icon:<AppleFilled aria-hidden />},
] as const;
let pendingConfig: Promise<CustomerSsoConfig | null> | undefined;

function discover() {
  // Share only in-flight reads. Reopening the account screen rechecks server switches.
  if (!pendingConfig) pendingConfig = Promise.resolve()
    .then(() => api.auth.customerSsoConfig())
    .catch(() => null)
    .finally(() => {pendingConfig = undefined;});
  return pendingConfig;
}

export default function CustomerSso({afterLogin, link = false, disabled = false, onBusy, onAvailability}: {
  afterLogin?: () => void;
  link?: boolean;
  disabled?: boolean;
  onBusy?: (busy: boolean) => void;
  onAvailability?: (available: boolean) => void;
}) {
  const {t} = useI18n();
  const [ready,setReady] = useState<{config:CustomerSsoConfig; token:GetToken}>();
  const [status,setStatus] = useState<{message:string; error:boolean}>();
  const [password,setPassword] = useState('');
  const [busy,setBusy] = useState<CustomerProvider>();
  const [currentProof,setCurrentProof] = useState<{provider:CustomerProvider; idToken:string}>();
  const [verifyOther,setVerifyOther] = useState(false);
  const live = useRef(false);
  const locked = useRef(false);
  useEffect(() => {
    live.current = true;
    void (async () => {
      const config = await discover();
      if (!config || (!config.googleEnabled && !config.appleEnabled)) return;
      const {appId,authDomain,apiKey,projectId} = config;
      if (!appId || !authDomain || !apiKey || !projectId || !live.current) return;
      const {prepareCustomerFirebase} = await import('../customerFirebase');
      if (live.current) {
        setReady({config,token:prepareCustomerFirebase({appId,authDomain,apiKey,projectId})});
        onAvailability?.(true);
      }
    })().catch(() => {});
    return () => {live.current = false;};
  }, [onAvailability]);
  if (!ready) return null;

  async function run(provider:CustomerProvider, getToken:GetToken, verifyCurrent = false) {
    if (locked.current || disabled || (link && !verifyCurrent && !password && !currentProof)) return;
    locked.current = true;
    setBusy(provider);
    onBusy?.(true);
    setStatus(undefined);
    try {
      let idToken:string;
      try {
        idToken = await getToken(provider, link && !verifyCurrent ? 'link' : 'sign-in');
      } catch {
        if (live.current) setStatus({message:t('sso.popup_failed'),error:true});
        return;
      }
      if (!live.current) return;
      if (verifyCurrent) {
        setCurrentProof({provider,idToken});
        setPassword('');
        setStatus({message:t('sso.current_confirmed'),error:false});
      } else if (link) {
        const proof = currentProof ? {currentProvider:currentProof.provider,currentIdToken:currentProof.idToken} : {password};
        await api.auth.linkCustomerSso({provider,idToken,...proof});
        if (live.current) setStatus({message:t('sso.linked'),error:false});
      } else {
        const session = await api.auth.customerSsoSession({provider,idToken});
        if (!live.current) return;
        storeAuthSession(session);
        afterLogin?.();
      }
    } catch (error) {
      if (live.current) setStatus({message:error instanceof Error ? error.message : t('errors.request_failed'),error:true});
    } finally {
      locked.current = false;
      onBusy?.(false);
      if (live.current) {
        setBusy(undefined);
        setPassword('');
        if (!verifyCurrent) setCurrentProof(undefined);
      }
    }
  }

  const enabledProviders = providers.filter(provider => ready.config[provider.enabled]);

  return <section className="customer-sso" aria-label={t(link ? 'sso.link_title' : 'sso.title')}>
    {link && <>
      <h3>{t('sso.link_title')}</h3>
      <p>{t('sso.link_help')}</p>
      {!verifyOther && <label className="customer-sso-password">{t('sso.current_password')}
        <Input.Password autoComplete="current-password" maxLength={72} value={password}
          disabled={!!busy} onChange={event => setPassword(event.target.value)} />
      </label>}
      {enabledProviders.length > 1 && <>
        <Button className="customer-sso-switch" type="link" disabled={!!busy} onClick={() => {
          setVerifyOther(!verifyOther);
          setPassword('');
          setCurrentProof(undefined);
          setStatus(undefined);
        }}>{t(verifyOther ? 'sso.use_password' : 'sso.use_linked_provider')}</Button>
        {verifyOther && !currentProof && <div className="customer-sso-buttons">
          {enabledProviders.map(provider =>
            <Button key={provider.id} icon={provider.icon} loading={busy === provider.id} disabled={!!busy}
              onClick={() => void run(provider.id,ready.token,true)}>
              {t('sso.verify_provider',{provider:provider.label})}
            </Button>
          )}
        </div>}
      </>}
    </>}
    {status && <Alert type={status.error ? 'error' : 'success'} message={status.message} />}
    {(!verifyOther || currentProof) && <div className="customer-sso-buttons">
      {enabledProviders.filter(provider => provider.id !== currentProof?.provider).map(provider =>
        <Button key={provider.id} icon={provider.icon} loading={busy === provider.id} htmlType="button"
          disabled={disabled || !!busy || (link && !password && !currentProof)} onClick={() => void run(provider.id,ready.token)}>
          {t(link ? 'sso.link_provider' : 'sso.continue_provider',{provider:provider.label})}
        </Button>
      )}
    </div>}
  </section>;
}
