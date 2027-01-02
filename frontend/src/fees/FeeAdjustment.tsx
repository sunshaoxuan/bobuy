import { Button, Input } from 'antd';
import { useState } from 'react';
import type { Locale } from '../i18n';
import { copy } from './copy';
import './fees.css';

export const validYen = (value: string) => /^\d+$/.test(value) && Number.isSafeInteger(Number(value));

// Mount once per bill and source. Only the parent owns the temporary overrides.
export function FeeAdjustment({locale, label, originalYen, overrideYen, onChange, disabled}: {
  locale: Locale; label: string; originalYen: number | null; overrideYen: number | null;
  onChange: (amount: number | null) => void; disabled?: boolean;
}) {
  const feeText = copy(locale);
  const [draft, setDraft] = useState<string>();
  const value = draft ?? overrideYen?.toString() ?? '';
  return <div className="fee-ui fee-stack">
    <strong>{label} · {originalYen == null ? feeText('missing') : '¥' + originalYen.toLocaleString(locale)}</strong>
    <label>{feeText('once')} (¥)
      <Input inputMode="numeric" disabled={disabled} value={value} onChange={e => setDraft(e.target.value)} />
    </label>
    {!validYen(value) && <small>{feeText('invalid')}</small>}
    <div className="fee-row">
      <Button disabled={disabled || !validYen(value)} onClick={() => onChange(Number(value))}>{feeText('apply')}</Button>
      {(overrideYen != null || draft != null) && <Button disabled={disabled} onClick={() => {
        setDraft(undefined);
        onChange(null);
      }}>{feeText('remove')}</Button>}
    </div>
  </div>;
}
