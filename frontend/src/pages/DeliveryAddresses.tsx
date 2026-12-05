import {useEffect, useRef, useState} from 'react';
import {Alert, Button, Form, Input, Modal, Select, Spin} from 'antd';
import {addressBookApi, type SavedDeliveryAddress, type SelfAddress} from '../api';
import {useI18n} from '../i18n';

const fields = [
  ['contactName', 100, 'name'], ['phone', 50, 'tel'], ['countryRegion', 100, 'country-name'],
  ['city', 100, 'address-level2'], ['addressLine', 1000, 'street-address'], ['postalCode', 30, 'postal-code'],
] as const;

export default function DeliveryAddresses({onChange}: {onChange: (postal?: string | null) => void}) {
  const {t} = useI18n();
  const [form] = Form.useForm<SelfAddress>();
  const [addresses, setAddresses] = useState<SavedDeliveryAddress[]>();
  const [editing, setEditing] = useState<SavedDeliveryAddress | 'new'>();
  const [deleting, setDeleting] = useState<SavedDeliveryAddress>();
  const [replacement, setReplacement] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [attempt, setAttempt] = useState(0);
  const pending = useRef(false);
  const alive = useRef(false);
  const alternatives = addresses?.filter(entry => entry.id !== deleting?.id) ?? [];
  const needsReplacement = !!deleting?.primary && alternatives.length > 0;
  const summary = (address: SelfAddress) => [address.city, address.addressLine, address.postalCode].filter(Boolean).join(' · ');

  useEffect(() => {
    alive.current = true;
    let current = true;
    void addressBookApi.list().then(next => {if (current) setAddresses(next);})
      .catch(e => {if (current) setError((e as Error).message);});
    return () => {current = false; alive.current = false;};
  }, [attempt]);

  async function apply(work: () => Promise<SavedDeliveryAddress[]>) {
    if (pending.current) return;
    pending.current = true;
    setBusy(true); setError('');
    try {
      const next = await work();
      if (!alive.current) return;
      setAddresses(next); setEditing(undefined); setDeleting(undefined);
      onChange(next.find(entry => entry.primary)?.address.postalCode);
    } catch (e) {if (alive.current) setError((e as Error).message);}
    finally {pending.current = false; if (alive.current) setBusy(false);}
  }

  function edit(entry: SavedDeliveryAddress | 'new') {
    form.resetFields();
    if (entry !== 'new') form.setFieldsValue(entry.address);
    setEditing(entry); setError('');
  }

  return <section className="account-page delivery-addresses">
    <h1>{t('mobile.addresses')}</h1>
    {error && !deleting && <Alert type="error" message={t(error)}/>}
    {!addresses ? error ? <Button onClick={() => {setError(''); setAttempt(n => n + 1);}}>{t('maintenance.retry')}</Button> : <Spin/> : <>
      {addresses.map(entry => <article className="delivery-address" key={entry.id}>
        <strong>{entry.address.contactName}</strong> {entry.primary && <span>{t('mobile.primary')}</span>}
        <p>{summary(entry.address)}</p>
        <div className="action-row">
          <Button disabled={busy} onClick={() => edit(entry)}>{t('mobile.edit')}</Button>
          {!entry.primary && <Button disabled={busy} onClick={() => void apply(() => addressBookApi.makePrimary(entry.id))}>{t('mobile.set_primary')}</Button>}
          <Button danger disabled={busy} onClick={() => {setDeleting(entry); setReplacement(undefined); setError('');}}>{t('store.remove')}</Button>
        </div>
      </article>)}
      {!editing && <Button type="primary" disabled={busy || addresses.length >= 20} onClick={() => edit('new')}>{t('mobile.add_address')}</Button>}
      <Form form={form} layout="vertical" hidden={!editing} disabled={busy}
        onFinish={values => void apply(() => addressBookApi.save(typeof editing === 'object' ? editing.id : undefined, values))}>
        {fields.map(([name, max, autoComplete]) => <Form.Item key={name} name={name} label={t('profile.' + name)}
          rules={name === 'phone' || name === 'postalCode' ? [] : [{required: true, whitespace: true, message: t('profile.required')}]}>
          <Input maxLength={max} autoComplete={autoComplete}/>
        </Form.Item>)}
        <div className="action-row">
          <Button type="primary" htmlType="submit" loading={busy}>{t('profile.save')}</Button>
          <Button onClick={() => {setEditing(undefined); setError('');}}>{t('mobile.cancel')}</Button>
        </div>
      </Form>
    </>}
    <Modal title={t('mobile.remove_address')} open={!!deleting}
      okText={t('store.remove')} cancelText={t('mobile.cancel')}
      okButtonProps={{danger: true, disabled: needsReplacement && !replacement}}
      confirmLoading={busy} onCancel={() => {if (!busy) {setDeleting(undefined); setError('');}}}
      onOk={() => {if (deleting) void apply(() => addressBookApi.remove(deleting.id, replacement));}}>
      {error && <Alert type="error" message={t(error)}/>}
      {deleting && <p>{summary(deleting.address)}</p>}
      {needsReplacement && <Select aria-label={t('profile.address_replacement')} placeholder={t('profile.address_replacement')}
        style={{width: '100%'}} value={replacement} onChange={setReplacement}
        options={alternatives.map(entry => ({value: entry.id, label: summary(entry.address)}))}/>}
    </Modal>
  </section>;
}
