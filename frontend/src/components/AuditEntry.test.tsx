import {render, screen} from '@testing-library/react';
import {expect, it} from 'vitest';
import {I18nProvider} from '../i18n';
import AuditEntry from './AuditEntry';

const log = {
  id: 90001, tripId: 90002, createdAt: '2027-03-01T04:30:00Z', operatorName: 'SYSTEM',
  previousHash: 'secret', currentHash: 'secret', actionType: 'PRICE',
  originalValue: JSON.stringify({amount:5500, businessId:'draft-hidden', status:'NEW'}),
  modifiedValue: JSON.stringify({amount:6700, customerId:90003, paymentMethod:'CASH', status:'HIDDEN_ENUM'})
};

it.each([
  ['zh-CN','价格调整','变动前','变动后','金额'],
  ['zh-TW','價格調整','變動前','變動後','金額'],
  ['ja-JP','価格変更','変更前','変更後','金額'],
  ['en-US','Price adjustment','Before','After','Amount']
])('shows labelled audit changes without technical keys in %s', (locale,action,before,after,amount) => {
  localStorage.setItem('bobbuy_locale',locale);
  render(<I18nProvider><AuditEntry log={log}/></I18nProvider>);
  expect(screen.getByText(action)).toBeVisible();
  expect(screen.getByText(before).parentElement).toHaveTextContent('5,500');
  expect(screen.getByText(after).parentElement).toHaveTextContent('6,700');
  expect(screen.getAllByText(amount)).toHaveLength(2);
  expect(screen.getAllByRole('definition')).toHaveLength(4);
  expect(document.body).not.toHaveTextContent(/PRICE|SYSTEM|NEW|CASH|HIDDEN_ENUM|secret|9000|draft-|customerId|businessId|amount:|auditEntry|enum\./);
});

it('falls back safely for unknown events, malformed payloads and numeric operators', () => {
  localStorage.setItem('bobbuy_locale','en-US');
  render(<I18nProvider><AuditEntry log={{...log, actionType:'UNKNOWN_KEY', operatorName:'93217',
    originalValue:'receipt:13579', modifiedValue:'{"id":123456,"status":"INTERNAL_KEY"}'}}/></I18nProvider>);
  expect(screen.getByText('Other financial change')).toBeVisible();
  expect(screen.getAllByText('No details available')).toHaveLength(2);
  expect(document.body).not.toHaveTextContent(/93217|13579|123456|KEY/);
});

it.each(['operator-79321', 'AGENT_8877', 'v4321', 'INTERNAL_ACTOR'])('omits generated actor %s', operatorName => {
  render(<I18nProvider><AuditEntry log={{...log,operatorName}}/></I18nProvider>);
  expect(document.body).not.toHaveTextContent(operatorName);
});
