import {render,screen} from '@testing-library/react';
import {expect,it} from 'vitest';
import {I18nProvider} from '../i18n';
import OrderItemSummary from './OrderItemSummary';
import type {Line} from './multiDraftApi';

const row:Line={draftLineId:'internal-line',fragmentIds:[],productId:'internal-item',spec:'M',quantity:2,
  unit:'box',pricing:'DEFAULT',unitPrice:null,match:'MATCHED'};
const item={id:'internal-item',name:{'en-US':'Tea'},currency:'JPY',unit:'box',price:990};

it('keeps explicit prices, gifts and unpriced items separate from current offers',()=>{
  localStorage.setItem('bobbuy_locale','en-US');
  render(<I18nProvider><OrderItemSummary catalog={{[item.id]:item}} content={{currency:'JPY',source:'MANUAL',fragments:[],lines:[
    {...row,pricing:'PENDING'},
    {...row,draftLineId:'b',pricing:'GIFT',giftReason:'Sample'},
    {...row,draftLineId:'c',pricing:'MANUAL',priceMode:'PER_100G',unit:'100g',unitPrice:420},
    {...row,draftLineId:'d',unit:'bag'}
  ]}}/></I18nProvider>);
  expect(screen.getAllByText(/Unpriced/)).toHaveLength(2);
  expect(screen.getByText(/Gift · Sample/)).toBeVisible();
  expect(screen.getByText(/Per 100 g · JPY 420/)).toBeVisible();
  expect(screen.getByText('M × 2 Packages')).toBeVisible();
  expect(screen.queryByText(/990|internal-/)).toBeNull();
});
