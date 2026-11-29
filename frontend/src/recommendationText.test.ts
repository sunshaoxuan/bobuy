import {describe,it,expect} from 'vitest';
import {recommendationText} from './recommendationText';
import {formatMoney} from './currency';
import type {RecommendationItem} from './api';
const item:RecommendationItem={id:1,name:'日本語商品 MODEL-1',imageUrl:'/source.png',itemNumber:'000123',priceUnit:'100g',translationStatus:'REVIEWED',translations:{'zh-CN':{name:'中文商品 MODEL-1',description:'介绍'},'zh-TW':{name:'繁體商品 MODEL-1'},'en-US':{name:'English item MODEL-1'}}};
describe('source-bound product language and stable currency',()=>{
 it('uses an exact reviewed specification translation without claiming the field is still Japanese',()=>{
  expect(recommendationText({...item,specification:'ショート'},'en-US')).toMatchObject({specification:'Short',sourceFields:[],missing:false});
  const unknown=recommendationText({...item,specification:'未知の仕様'},'en-US');expect(unknown.specification).toBe('未知の仕様');expect(unknown.sourceFields).toContain('specification');
 });
 it('shows translated name followed by Japanese while Japanese remains unduplicated',()=>{expect(recommendationText(item,'zh-CN').name).toBe('中文商品 MODEL-1（日本語商品 MODEL-1）');expect(recommendationText(item,'zh-TW').name).toContain('繁體');expect(recommendationText(item,'en-US').name).toContain('English item');expect(recommendationText(item,'ja-JP').name).toBe(item.name);});
 it('shows a stored language even when the review marker is stale, and falls back when that language is missing or blank',()=>{
  expect(recommendationText({...item,translationStatus:'STALE'},'zh-CN')).toMatchObject({primaryName:'中文商品 MODEL-1',description:'介绍'});
  expect(recommendationText({...item,translations:{}},'en-US').name).toBe(item.name);
  expect(recommendationText({...item,translations:{'zh-CN':{name:'  ',description:''}}},'zh-CN').primaryName).toBe(item.name);
  expect(recommendationText({...item,name:'',translations:{'en-US':{name:'English only'}}},'zh-CN').primaryName).toBe('English only');
  expect(item.itemNumber).toBe('000123');expect(item.priceUnit).toBe('100g');
 });
 it('never changes the selling currency when language changes',()=>{for(const locale of ['ja-JP','zh-CN','zh-TW','en-US']){expect(formatMoney(858,'JPY',locale)).toMatch(/^JPY ¥858$/);expect(formatMoney(12.5,'USD',locale)).toContain('USD $12.50');expect(formatMoney(12.5,'TWD',locale)).toContain('TWD NT$12.50');}});
});
