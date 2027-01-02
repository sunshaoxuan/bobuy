import {expect,it} from 'vitest';
import {customerCaption,customerLabels,localTime,municipality} from './merchantDisplay';

it('keeps namesakes distinct without exposing keys, full contacts or addresses',()=>{
  const rows=['09000001111','09000002222','09033332222'].map((phone,i)=>({id:'hidden'+i,alias:'Lin',phone}));
  const names=customerLabels([...rows,{id:'solo',alias:'Chen',phone:'09098761234'}]);
  expect(names.get('solo')).toBe('Chen');
  expect(names.size).toBe(4);
  expect(new Set(names.values()).size).toBe(4);
  expect(names.get('hidden1')).toContain('2222');
  expect([...names.values()].join()).not.toMatch(/hidden|090|1234/);
  expect(customerCaption({id:'x',alias:'Lin',phone:'123',addresses:['東京都新宿区西新宿1-2-3']})).toBe('Lin · 東京都新宿区');
  expect(municipality('123 Private Rd')).toBeUndefined();
});

it('keeps local request times and converts instants without exposing raw timestamps',()=>{
  for(const locale of ['zh-CN','zh-TW','ja-JP','en-US'] as const) {
    expect(localTime('2027-01-01T09:15:00',locale)).toContain('9:15');
    expect(localTime('2027-01-01T09:15:00+09:00',locale)).toBe(localTime('2027-01-01T00:15:00Z',locale));
    expect(localTime('2027-01-01',locale)).not.toContain(':');
    expect(localTime('invalid',locale)).toBe('…');
  }
});
