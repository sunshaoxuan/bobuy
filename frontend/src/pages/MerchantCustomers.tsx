import { clientLabels } from './clientLabels';
import SettlementEntry from '../statements/SettlementEntry';
import { type ReactNode, useEffect, useMemo, useRef, useState } from 'react';
import { Alert, Button, Form, Input, Select, Spin, Tag, Tooltip } from 'antd';
import {
  ArrowDownOutlined, ArrowUpOutlined, CheckOutlined, DownOutlined, EditOutlined, EnvironmentOutlined,
  LinkOutlined, MessageOutlined, PhoneOutlined, PlusOutlined, SwapOutlined, UpOutlined
} from '@ant-design/icons';
import { storefrontApi, merchantWorkflows, type MerchantCustomer, type MerchantProfile, type MerchantProfileFields } from '../api';
import { useI18n } from '../i18n';
import './merchant-customers.css';
import FeeDrawer from '../fees/FeeDrawer';
import { copy } from '../fees/copy';

export function ProfileEditor({ profile, displayName, onSaved, onCancel, checkRevision, onSavingChange }: {
  onSavingChange?: (saving: boolean) => void;
  displayName?: string;
  checkRevision?: boolean;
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
    onSavingChange?.(true);
    setFailed(false);
    try {
      if (profile) {
        onSaved(await (checkRevision ? merchantWorkflows.updateProfile(profile.id, fields, profile) : merchantWorkflows.updateProfile(profile.id, fields)));
      } else {
        const key = JSON.stringify(fields);
        if (request.current?.key !== key) request.current = { key, id: crypto.randomUUID() };
        onSaved(await merchantWorkflows.createProfile(request.current.id, fields));
      }
    } catch {
      setFailed(true);
    } finally {
      setBusy(false);
      onSavingChange?.(false);
    }
  }
  return <Form<MerchantProfileFields> className="customer-editor" layout="vertical" disabled={busy}
    autoComplete="off" onFinish={save} scrollToFirstError
    initialValues={{ alias: profile?.alias, phone: profile?.phone ?? '', addresses: profile?.addresses ?? [], socials: profile?.socials ?? [] }}>
    <div className="customer-bar">
      <h2>{t(profile ? 'customers.edit' : 'customers.new')}</h2>
      {profile && displayName && <span>{displayName}</span>}
    </div>
    {!profile && <p>{t('customers.hint')}</p>}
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

function RowAction({ label, context, icon, disabled, onClick, expanded }: {
  label: string; context: string; icon: ReactNode; disabled?: boolean; onClick: () => void; expanded?: boolean;
}) {
  return <Tooltip title={label} trigger={['hover', 'focus']}>
    <Button type="text" className="customer-icon" icon={icon} aria-label={label + ' · ' + context}
      aria-expanded={expanded} disabled={disabled} onClick={onClick} />
  </Tooltip>;
}

function profileContext(profile: MerchantProfile) {
  return [profile.alias,profile.addresses[0]?.trim(),profile.phone,profile.socials[0]?.handle].filter(Boolean).join(' · ');
}

function ProfileRow({ profile, account, children, actions }: {
  profile: MerchantProfile; account?: string; children: ReactNode; actions: ReactNode;
}) {
  const { t } = useI18n();
  const row = useRef<HTMLTableRowElement>(null);
  const [expanded, setExpanded] = useState(false);
  const [clipped, setClipped] = useState<string[]>([]);
  const { alias, addresses, phone, socials, accountId } = profile;
  const linked = accountId != null ? [t('customers.linked'),account].filter(Boolean).join(' · ') : '';
  const contacts = [
    ...(linked ? [{ icon: <LinkOutlined />, text: linked }] : []),
    ...(phone ? [{ icon: <PhoneOutlined />, text: phone }] : []),
    ...socials.map(s => ({ icon: <MessageOutlined />, text: s.platform + ' · ' + s.handle }))
  ];
  const contactLimit = phone || linked ? 2 : 1;
  const more = addresses.length > 1 || contacts.length > contactLimit;

  // A single value can also need disclosure, depending on the available column width.
  useEffect(() => {
    if (expanded || !row.current) return;
    const previews = Array.from(row.current.querySelectorAll<HTMLElement>('.customer-preview'));
    const measure = () => setClipped(previews.filter(el =>
      el.scrollHeight > el.clientHeight || el.scrollWidth > el.clientWidth
    ).map(el => el.innerText));
    const observer = new ResizeObserver(measure);
    previews.forEach(el => observer.observe(el));
    measure();
    return () => observer.disconnect();
  }, [expanded, profile, linked]);

  function preview(value: string) {
    const truncated = !expanded && clipped.includes(value);
    return <Tooltip title={truncated ? value : null} trigger={['hover', 'focus']}>
      <span className="customer-preview" tabIndex={truncated ? 0 : undefined}>{value}</span>
    </Tooltip>;
  }

  return <tbody className="customer-profile">
    <tr ref={row} className={expanded ? 'is-expanded' : undefined}>
      <th scope="row">
        <div className="customer-identity">
          <span className="customer-avatar" aria-hidden="true">{Array.from(alias)[0]}</span>
          <div>
            <strong>{preview(alias)}</strong>
          </div>
        </div>
      </th>
      <td className="customer-address">
        {(expanded ? addresses : addresses.slice(0, 1)).map((address, i) =>
          <div className="customer-detail" key={i}>
            <EnvironmentOutlined />{preview(address)}
            {!expanded && addresses.length > 1 && <small>+{addresses.length - 1}</small>}
          </div>)}
      </td>
      <td className="customer-contact">
        {(expanded ? contacts : contacts.slice(0, contactLimit)).map(({ icon, text }, i) =>
          <div className="customer-detail" key={i}>
            {icon}{preview(text)}
            {!expanded && i === contactLimit - 1 && contacts.length > contactLimit && <small>+{contacts.length - contactLimit}</small>}
          </div>)}
      </td>
      <td className="customer-tools">
        <div className="customer-actions">
          {(more || clipped.length > 0 || expanded) && <RowAction label={t(expanded ? 'customers.collapse' : 'customers.expand')}
            context={profileContext(profile)} icon={expanded ? <UpOutlined /> : <DownOutlined />}
            expanded={expanded} onClick={() => setExpanded(!expanded)} />}
          {actions}
        </div>
      </td>
    </tr>
    {children && <tr><td colSpan={4}>{children}</td></tr>}
  </tbody>;
}

const sortFields = ['number', 'name', 'address'] as const;
type ProfileSort = { field: typeof sortFields[number]; ascending: boolean };

function sortProfiles(profiles: MerchantProfile[], locale: string, { field, ascending }: ProfileSort) {
  const { compare } = new Intl.Collator(locale, { numeric: true });
  const direction = ascending ? 1 : -1;
  return [...profiles].sort((a, b) => {
    // Profile numbers have a common C prefix and a variable-length decimal suffix.
    const byNumber = compare(a.profileNumber, b.profileNumber);
    if (field === 'number') return direction * byNumber;
    const left = field === 'name' ? a.alias : a.addresses[0]?.trim();
    const right = field === 'name' ? b.alias : b.addresses[0]?.trim();
    if (!left || !right) return Number(!left) - Number(!right) || byNumber;
    return direction * compare(left, right) || byNumber;
  });
}

export default function MerchantCustomers() {
  const { t, locale } = useI18n();
  const [fees, setFees] = useState(false);
  const [customers, setCustomers] = useState<MerchantCustomer[]>();
  const [profiles, setProfiles] = useState<MerchantProfile[]>();
  const [sort, setSort] = useState<ProfileSort>({ field: 'number', ascending: false });
  const sortedProfiles = useMemo(() => profiles && sortProfiles(profiles, locale, sort), [profiles, locale, sort]);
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
  const accountNames = new Map(customers?.map((c,i) => [c.customerId,
    customers.some(other => other.customerId !== c.customerId && other.name === c.name)
      ? c.name + ' · ' + (i+1) : c.name]));
  const options = customers?.filter(c => c.emailVerified && c.merchantApproved && !linked.has(c.customerId))
    .map(c => ({ value: c.customerId, label: accountNames.get(c.customerId) })) ?? [];
  return <section className="merchant-customers">
    <div className="customer-bar">
      <h1 className="section-title">{t('nav.customers')}</h1>
      {editor && <SettlementEntry profile={editor}/>}
      {editor && <Button disabled={busy} onClick={() => setFees(true)}>{copy(locale)('title')}</Button>}
      {editor === undefined && <Button type="primary" icon={<PlusOutlined />} disabled={busy || !profiles}
        onClick={() => setEditor(null)}>{t('customers.new')}</Button>}
    </div>
    {editor && fees && <FeeDrawer key={editor.id} profile={editor} close={() => setFees(false)} />}
    {loadFailed && <Alert type="error" message={t('customers.load_failed')} />}
    {error && <Alert type="error" message={t(error)} />}
    {editor !== undefined ? <ProfileEditor onSavingChange={setBusy} profile={editor} onSaved={saved} onCancel={() => setEditor(undefined)} /> : <>
      <div id="customer-profiles">
        <h2 id="customer-profiles-title">{t('customers.profiles')}{profiles && <span>{profiles.length}</span>}</h2>
        {!!profiles?.length && <div className="customer-sort" role="group" aria-label={t('customers.sort')}>
          {sortFields.map(field => {
            const active = sort.field === field;
            const label = field === 'number' ? clientLabels[locale].created : t('customers.sort_' + field);
            const direction = t(sort.ascending ? 'customers.ascending' : 'customers.descending');
            return <Button key={field} type="text" aria-pressed={active}
              aria-label={active ? label + ' · ' + direction : label}
              onClick={() => setSort({ field, ascending: !active || !sort.ascending })}>
              <span>{label}</span>
              {!active ? <SwapOutlined rotate={90} /> : sort.ascending ? <ArrowUpOutlined /> : <ArrowDownOutlined />}
            </Button>;
          })}
        </div>}
      </div>
      {!sortedProfiles ? !loadFailed && <Spin /> : !sortedProfiles.length ? <div className="customer-empty">{t('customers.no_profiles')}</div> :
        <table className="customer-table" aria-labelledby="customer-profiles-title">
          <thead><tr>
            <th scope="col">{t('customers.customer')}</th>
            <th scope="col">{t('customers.address')}</th>
            <th scope="col">{t('customers.contact')}</th>
            <th scope="col">{t('common.actions')}</th>
          </tr></thead>
          {sortedProfiles.map(profile => {
            const context = profileContext(profile);
            return <ProfileRow key={profile.id} profile={profile} account={accountNames.get(profile.accountId!)} actions={<>
              {!profile.accountId && options.length > 0 && link?.id !== profile.id &&
                <RowAction label={t('customers.link')} context={context} icon={<LinkOutlined />}
                  disabled={busy} onClick={() => setLink({ id: profile.id })} />}
              <RowAction label={t('customers.edit')} context={context} icon={<EditOutlined />}
                disabled={busy} onClick={() => setEditor(profile)} />
            </>}>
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
            </ProfileRow>;
          })}
        </table>}
      <h2 className="registered-heading">{t('customers.registered')}</h2>
      <p>{t('customers.scope')}</p>
      {!customers ? !loadFailed && <Spin /> : !customers.length ? <div className="customer-empty">{t('customers.empty')}</div> :
        <ul className="customer-accounts">{customers.map(c => <li className="customer-bar" key={c.customerId}>
          <div><h3>{accountNames.get(c.customerId)}</h3></div>
          <div className="customer-actions">
            <Tag>{t(c.emailVerified ? 'store.verified' : 'customers.unverified')}</Tag>
            {c.merchantApproved ? <Tag>{t('customers.approved')}</Tag> :
              <Button icon={<CheckOutlined />} aria-label={t('customers.approve') + ' · ' + accountNames.get(c.customerId)} disabled={busy} onClick={() => void act(async () => {
                await storefrontApi.approve(c.customerId);
                setCustomers(customers.map(row => row.customerId === c.customerId ? { ...row, merchantApproved: true } : row));
              })}>{t('customers.approve')}</Button>}
          </div>
        </li>)}</ul>}
    </>}
  </section>;
}
