import {describe,it,expect} from 'vitest';
import {batch,edit,validate} from './freight';

const empty={areaCode:'JP-13101',yen:null,version:0};
const zero={areaCode:'JP-13102',yen:0,version:2};
const rows=[empty,zero];
const codes=rows.map(r=>r.areaCode);

describe('prefecture freight edits',()=>{
 it('distinguishes missing from zero, sending only real changes',()=>{
  const changes=edit(edit({},empty,'0'),zero,'00');
  expect(batch(rows,changes).updates).toEqual([{...empty,yen:0}]);
  expect(batch(rows,edit(changes,empty,'')).dirty).toEqual([]);
 });
 it('rejects clearing a stored amount or partially saving invalid amounts',()=>{
  for(const input of ['','-1','1.5','1e3']){
   const result=batch(rows,edit(edit({},empty,'80'),zero,input));
   expect(result.invalid).toEqual([zero]);
   expect(result.updates).toEqual([]);
  }
 });
 it('does not rebase a retained draft on a newer server version',()=>{
  const newer={...zero,version:3,yen:50};
  const draft=edit(edit({},zero,'120'),newer,'140');
  expect(batch([empty,newer],draft).conflicts).toEqual([newer]);
  expect(batch([empty,newer],draft).updates).toEqual([]);
  expect(batch(rows,edit(draft,zero,'0')).dirty).toEqual([]);
 });
 it('requires a complete snapshot from the selected prefecture',()=>{
  const check=(list:typeof rows,prefecture='JP-13')=>validate('JP-13',codes,{prefecture,rows:list});
  expect(check(rows)).toEqual(rows);
  expect(()=>check(rows,'JP-14')).toThrow();
  expect(()=>check([zero,zero])).toThrow();
  expect(()=>check([empty])).toThrow();
  expect(()=>check([empty,{...zero,areaCode:'JP-14100'}])).toThrow();
  expect(()=>check([empty,{...zero,version:0}])).toThrow();
 });
});
