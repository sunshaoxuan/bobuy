import { useEffect, useRef, useState } from 'react';
import { Alert, Button, Empty, Form, Input, Select, Space, Spin, Tag } from 'antd';
import { CheckOutlined } from '@ant-design/icons';
import { storefrontApi, merchantWorkflows, type MerchantCustomer, type MerchantProfile } from '../api';
import { useI18n } from '../i18n';

export default function MerchantCustomers() {
  const { t } = useI18n();
  const [customers, setCustomers] = useState<MerchantCustomer[] | null>(null);
  const [profiles,setProfiles]=useState<MerchantProfile[]>([]);
  const [profileBusy,setProfileBusy]=useState(false);
  const [form]=Form.useForm<{alias:string}>();
  const request=useRef<{alias:string;id:string}>();
  const [links,setLinks]=useState<Record<string,number>>({});
  const [error, setError] = useState('');
  const [busy, setBusy] = useState<number>();
  const load = () => storefrontApi.customers().then(setCustomers).catch(e => setError(e.message));
  const loadProfiles=()=>merchantWorkflows.profiles().then(setProfiles);
  useEffect(() => { void load();void loadProfiles().catch(e=>setError(e.message)); }, []);
  async function saveProfile(alias:string) {
    const value=alias.trim();
    if(request.current?.alias!==value)request.current={alias:value,id:crypto.randomUUID()};
    setProfileBusy(true);setError('');
    try {await merchantWorkflows.createProfile(request.current.id,value);request.current=undefined;form.resetFields();await loadProfiles();}
    catch(e){setError((e as Error).message);}
    finally{setProfileBusy(false);}
  }
  async function link(profile:MerchantProfile) {
    setProfileBusy(true);setError('');
    try {await merchantWorkflows.linkProfile(profile.id,links[profile.id]);await loadProfiles();}
    catch(e){setError((e as Error).message);}
    finally{setProfileBusy(false);}
  }
  async function approve(id: number) {
    setBusy(id); setError('');
    try { await storefrontApi.approve(id); await load(); } catch (e) { setError((e as Error).message); }
    finally { setBusy(undefined); }
  }
  return <section><h1>{t('nav.customers')}</h1>{error && <Alert type="error" message={t(error)} />}
    <Form layout="vertical" form={form} onFinish={values=>void saveProfile(values.alias)}>
      <Form.Item name="alias" label={t('workflow.alias')} rules={[{required:true,whitespace:true}]}>
        <Input maxLength={120}/>
      </Form.Item>
      <Button type="primary" htmlType="submit" style={{minHeight:44}} loading={profileBusy}>{t('workflow.new_customer')}</Button>
    </Form>
    <ul>{profiles.map(profile=><li key={profile.id}>
      <Space wrap>
        <strong>{profile.alias}</strong><small>{profile.id.slice(0,8)}</small>
        {profile.accountId?<Tag>{customers?.find(customer=>customer.customerId===profile.accountId)?.name??profile.accountId}</Tag>:
          <>
            <Select placeholder={t('workflow.link_account')} aria-label={t('workflow.link_account')} style={{minWidth:170}}
              value={links[profile.id]} onChange={id=>setLinks(previous=>({...previous,[profile.id]:id}))}
              options={customers?.filter(customer=>customer.emailVerified&&customer.merchantApproved)
                .map(customer=>({value:customer.customerId,label:`${customer.name} · ${customer.customerId}`}))}/>
            <Button style={{minHeight:44}} disabled={profileBusy||!links[profile.id]} onClick={()=>void link(profile)}>{t('workflow.link_account')}</Button>
          </>}
      </Space>
    </li>)}</ul>
    {!customers ? <Spin /> : customers.length === 0 ? <Empty description={t('customers.empty')} /> :
      <div className="customer-relations">{customers.map(c => <article key={c.customerId}>
        <div><h2>{c.name}</h2><small>{t('customers.number',{id:c.customerId})}</small></div>
        <Tag color={c.emailVerified ? 'green' : 'default'}>{c.emailVerified ? t('store.verified') : t('customers.unverified')}</Tag>
        {c.merchantApproved ? <Tag color="green">{t('customers.approved')}</Tag> :
          <Button icon={<CheckOutlined />} loading={busy === c.customerId} onClick={() => void approve(c.customerId)}>{t('customers.approve')}</Button>}
      </article>)}</div>}
  </section>;
}
