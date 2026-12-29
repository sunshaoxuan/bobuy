import { useEffect, useRef, useState } from 'react';
import { Alert, Button, Form, Input, Select, Spin, Tag } from 'antd';
import { CheckOutlined, EditOutlined, EnvironmentOutlined, LinkOutlined, MessageOutlined, PhoneOutlined, PlusOutlined } from '@ant-design/icons';
import { storefrontApi, merchantWorkflows, type MerchantCustomer, type MerchantProfile, type MerchantProfileFields } from '../api';
import { useI18n } from '../i18n';
import './merchant-customers.css';

function ProfileEditor({ profile, onSaved, onCancel }: {
  profile: MerchantProfile | null;
  onSaved: (saved: MerchantProfile) => void;
  onCancel: () => void;
}) {
  const { t } = useI18n();
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(false);
  const request = useRef<{ key: string; id: string }>();
  const required = { required: true, whitespace: true, message: t('customers.required') };
  async function save(values: MerchantProfileFields) {
    const fields = {
      alias: values.alias.trim(), phone: values.phone?.trim() || null,
      addresses: values.addresses.map(address => address.trim()),
      socials: values.socials.map(({ platform, handle }) => ({ platform: platform.trim(), handle: handle.trim() }))
    };
    setBusy(true);
    setFailed(false);
    try {
      if (profile) {
        onSaved(await merchantWorkflows.updateProfile(profile.id, fields));
      } else {
        const key = JSON.stringify(fields);
        if (request.current?.key !== key) request.current = { key, id: crypto.randomUUID() };
        onSaved(await merchantWorkflows.createProfile(request.current.id, fields));
      }
    } catch {
      setFailed(true);
    } finally {
      setBusy(false);
    }
  }
  return <Form<MerchantProfileFields> className="customer-editor" layout="vertical" disabled={busy}
    autoComplete="off" onFinish={save} scrollToFirstError
    initialValues={{ alias: profile?.alias, phone: profile?.phone ?? '', addresses: profile?.addresses ?? [], socials: profile?.socials ?? [] }}>
    <div className="customer-bar">
      <h2>{t(profile ? 'customers.edit' : 'customers.new')}</h2>
      {profile && <span>{t('customers.profile_number', { id: profile.profileNumber })}</span>}
    </div>
    <div className="customer-fields">
      <Form.Item name="alias" label={t('customers.name')} rules={[{ ...required, message: t('customers.name_required') }]}>
        <Input autoFocus maxLength={120} />
      </Form.Item>
      <Form.Item name="phone" label={t('customers.phone')} rules={[{
        transform: value => value?.trim(), pattern: /^[+]?(?=.*[0-9])[0-9 ()-]+$/, message: t('customers.invalid_phone')
      }]}>
        <Input type="tel" maxLength={40} />
      </Form.Item>
    </div>
    <Form.List name="addresses">{(fields, { add, remove }) => <>
      {fields.map(({ key, name }) => <div className="customer-entry" key={key}>
        <Form.Item name={name} label={t('customers.address') + ' ' + (name + 1)} rules={[required]}>
          <Input maxLength={500} />
        </Form.Item>
        <Button onClick={() => remove(name)}>{t('customers.remove')}</Button>
      </div>)}
      {fields.length < 20 && <Button icon={<PlusOutlined />} onClick={() => add('')}>{t('customers.add_address')}</Button>}
    </>}</Form.List>
    <Form.List name="socials">{(fields, { add, remove }) => <>
      {fields.map(({ key, name }) => <div className="customer-entry" key={key}>
        <Form.Item name={[name, 'platform']} label={t('customers.platform') + ' ' + (name + 1)} rules={[required]}>
          <Input maxLength={60} />
        </Form.Item>
        <Form.Item name={[name, 'handle']} label={t('customers.handle') + ' ' + (name + 1)} rules={[required]}>
          <Input maxLength={120} />
        </Form.Item>
        <Button onClick={() => remove(name)}>{t('customers.remove')}</Button>
      </div>)}
      {fields.length < 20 && <Button icon={<PlusOutlined />} onClick={() => add({})}>{t('customers.add_social')}</Button>}
    </>}</Form.List>
    {failed && <Alert type="error" message={t('customers.failed')} />}
    <div className="customer-actions">
      <Button onClick={onCancel}>{t('customers.cancel')}</Button>
      <Button type="primary" htmlType="submit" loading={busy}>{t('customers.save')}</Button>
    </div>
  </Form>;
}

export default function MerchantCustomers() {
  const { t } = useI18n();
  const [customers, setCustomers] = useState<MerchantCustomer[]>();
  const [profiles, setProfiles] = useState<MerchantProfile[]>();
  const [editor, setEditor] = useState<MerchantProfile | null>();
  const [link, setLink] = useState<{ id: string; account?: number }>();
  const [loadFailed, setLoadFailed] = useState(false);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    let active = true;
    const failed = () => { if (active) setLoadFailed(true); };
    void storefrontApi.customers().then(rows => { if (active) setCustomers(rows); }, failed);
    void merchantWorkflows.profiles().then(rows => { if (active) setProfiles(rows); }, failed);
    return () => { active = false; };
  }, []);

  function saved(profile: MerchantProfile) {
    setProfiles(rows => [profile, ...(rows ?? []).filter(row => row.id !== profile.id)]);
    setEditor(undefined);
    setLink(undefined);
  }
  async function act(operation: () => Promise<void>) {
    setBusy(true);
    setError('');
    try { await operation(); }
    catch { setError('customers.failed'); }
    finally { setBusy(false); }
  }
  const linked = new Set(profiles?.map(row => row.accountId));
  const options = customers?.filter(c => c.emailVerified && c.merchantApproved && !linked.has(c.customerId))
    .map(c => ({ value: c.customerId, label: c.name + ' · ' + t('customers.number', { id: c.customerId }) })) ?? [];
  return <section className="merchant-customers">
    <h1 className="section-title">{t('nav.customers')}</h1>
    <p>{t('customers.hint')}</p>
    {loadFailed && <Alert type="error" message={t('customers.load_failed')} />}
    {error && <Alert type="error" message={t(error)} />}
    {editor !== undefined ? <ProfileEditor profile={editor} onSaved={saved} onCancel={() => setEditor(undefined)} /> : <>
      <div className="customer-bar">
        <h2>{t('customers.profiles')}</h2>
        <Button type="primary" icon={<PlusOutlined />} disabled={busy || !profiles} onClick={() => setEditor(null)}>{t('customers.new')}</Button>
      </div>
      {!profiles ? !loadFailed && <Spin /> : !profiles.length ? <div className="customer-empty">{t('customers.no_profiles')}</div> :
        profiles.map(profile => <article key={profile.id}>
          <div className="customer-bar">
            <div>
              <h3>{profile.alias}</h3>
              <span>{t('customers.profile_number', { id: profile.profileNumber })}</span>
            </div>
            <div className="customer-actions">
              {profile.accountId ? <span><LinkOutlined /> {t('customers.linked')} · {t('customers.number', { id: profile.accountId })}</span> :
                options.length > 0 && link?.id !== profile.id &&
                <Button disabled={busy} onClick={() => setLink({ id: profile.id })}>{t('customers.link')}</Button>}
              <Button icon={<EditOutlined />} disabled={busy} onClick={() => setEditor(profile)}>{t('customers.edit')}</Button>
            </div>
          </div>
          {profile.phone && <div className="customer-detail"><PhoneOutlined />{profile.phone}</div>}
          {profile.addresses.map((address, i) => <div key={i} className="customer-detail"><EnvironmentOutlined />{address}</div>)}
          {profile.socials.map((s, i) => <div key={i} className="customer-detail"><MessageOutlined />{s.platform} · {s.handle}</div>)}
          {link?.id === profile.id && <div className="customer-actions customer-link">
            <Select aria-label={t('customers.choose')} placeholder={t('customers.choose')} options={options}
              popupClassName="customer-options" virtual={false} disabled={busy} value={link.account}
              onChange={account => setLink({ id: profile.id, account })} />
            <Button disabled={busy} onClick={() => setLink(undefined)}>{t('customers.cancel')}</Button>
            {link.account != null && <Button type="primary" loading={busy} onClick={() => {
              const account = link.account;
              if (account != null) void act(async () => saved(await merchantWorkflows.linkProfile(profile.id, account)));
            }}>{t('customers.link')}</Button>}
          </div>}
        </article>)}
      <h2 className="registered-heading">{t('customers.registered')}</h2>
      <p>{t('customers.scope')}</p>
      {!customers ? !loadFailed && <Spin /> : !customers.length ? <div className="customer-empty">{t('customers.empty')}</div> :
        customers.map(c => <article className="customer-bar" key={c.customerId}>
          <div><h3>{c.name}</h3><span>{t('customers.number', { id: c.customerId })}</span></div>
          <div className="customer-actions">
            <Tag>{t(c.emailVerified ? 'store.verified' : 'customers.unverified')}</Tag>
            {c.merchantApproved ? <Tag>{t('customers.approved')}</Tag> :
              <Button icon={<CheckOutlined />} disabled={busy} onClick={() => void act(async () => {
                await storefrontApi.approve(c.customerId);
                setCustomers(customers.map(row => row.customerId === c.customerId ? { ...row, merchantApproved: true } : row));
              })}>{t('customers.approve')}</Button>}
          </div>
        </article>)}
    </>}
  </section>;
}
