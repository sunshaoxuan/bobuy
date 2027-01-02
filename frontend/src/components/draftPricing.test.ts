import {expect,it} from 'vitest';
import {draftCounts,linePrice,pricingIssue} from './draftPricing';
import type {Line} from './multiDraftApi';

const line:Line={draftLineId:'x',fragmentIds:['f'],productId:'p',unit:'pack',quantity:2,spec:'large',
  pricing:'PENDING',unitPrice:null,match:'MATCHED'};
const gift:Line={...line,pricing:'GIFT',quantity:1,giftReason:'sample'};
const weight:Line={...line,priceMode:'PER_100G',pricing:'MANUAL',unitPrice:500,quantity:3};

it('counts shares once with gift and pending taking priority over missing weight',()=>{
  expect(draftCounts([{...line,priceMode:'PER_100G'},{...gift,priceMode:'PER_100G'},weight]))
    .toEqual({pendingCount:2,giftCount:1,missingWeightCount:3});
});
it('requires an explicit gift reason up to 500 characters',()=>{
  for(const giftReason of [undefined,'   ','a'.repeat(501)])
    expect(pricingIssue([{...gift,giftReason}],'JPY','en-US')).toMatch(/reason/);
  expect(pricingIssue([{...gift,giftReason:'a'.repeat(500)}],'JPY','en-US')).toBe('');
});
it('keeps per-100g rates distinct from package totals and does not infer gifts from zero',()=>{
  expect(linePrice(weight,'JPY','en-US')).toBe('Per 100 g · JPY 500');
  expect(linePrice(line,'JPY','en-US')).toContain('Unpriced');
  expect(linePrice(gift,'JPY','en-US')).toContain('Gift · sample');
  for(const unitPrice of [0,-1,0.5,1000000001,null])
    expect(pricingIssue([{...weight,unitPrice}],'JPY','en-US')).not.toBe('');
  expect(pricingIssue([weight],'JPY','en-US')).toBe('');
});
