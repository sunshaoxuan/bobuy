import { render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { I18nProvider } from '../../i18n';
import type { TripEntry } from '../../api';
import TripPersonSummary from '../TripPersonSummary';

function entry(status: string, name: string, price: number): TripEntry {
  return {editable:false, order:{id:12345, businessId:'internal', customerId:null, currency:'JPY',
    status, totalAmount:0, lines:[{skuId:'private', itemName:name, unitPrice:price, quantity:3, saleUnit:'盒'}]}};
}
function show(orders: TripEntry[], counts?: {reserved:number;shared:number}) {
  localStorage.setItem('bobbuy_locale','zh-CN');
  render(<I18nProvider><TripPersonSummary person={{name:'陈琳 · C102',key:'private',orders}}
    counts={counts} describe={line=>line.itemName} /></I18nProvider>);
}

it('prioritizes a price check, keeps other pending work and excludes cancellations', () => {
  show([entry('CANCELLED','旧货',0), entry('NEW','牛奶',200), entry('CONFIRMED','茶叶',0)],{reserved:0,shared:4});
  expect(screen.getByText('陈琳 · C102')).toBeVisible();
  expect(document.body).toHaveTextContent('专属 0 · 公用 4');
  expect(document.body).toHaveTextContent(/茶叶.*× 3 盒.*\+1/);
  expect(document.body).toHaveTextContent(/待确认.*核价/);
  expect(document.body).not.toHaveTextContent(/旧货|internal|private|12345/);
});
it('does not invent zero stock or label an empty active order cancelled', () => {
  const empty = entry('NEW','',0);
  empty.order.lines=[];
  show([empty]);
  expect(document.body).toHaveTextContent('核对商品');
  expect(document.body).not.toHaveTextContent(/专属|公用|已取消/);
});
