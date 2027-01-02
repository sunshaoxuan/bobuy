import {afterEach,beforeEach,expect,it,vi} from 'vitest';
import {saveEarlier,submitEarlier,type EarlierSave} from './earlierDraftApi';

const fetchMock=vi.fn();
const op:EarlierSave={action:'saveItems',id:'saved',create:false,revision:2,accountId:5,tripId:1,
  content:{source:'MANUAL',currency:'JPY',lines:[],fragments:[]}};
beforeEach(()=>{
  vi.stubGlobal('fetch',fetchMock);
  localStorage.setItem('bobbuy_auth_user',JSON.stringify({id:1,name:'test',username:'test',roles:['AGENT']}));
});
afterEach(()=>{vi.unstubAllGlobals();fetchMock.mockReset();localStorage.removeItem('bobbuy_auth_user');});

it('stops on forbidden item saves without retrying the draft or changing owner',async()=>{
  fetchMock.mockResolvedValueOnce(new Response(null,{status:403}));
  await expect(saveEarlier('1',op,vi.fn())).rejects.toMatchObject({state:'forbidden'});
  expect(fetchMock).toHaveBeenCalledTimes(1);
  expect(fetchMock.mock.calls[0][1].method).toBe('PUT');
});
it('rejects a newer draft before replaying a submit with a missing response',async()=>{
  const draft={id:'saved',tripId:1,accountId:5,revision:2,bookable:true};
  fetchMock.mockResolvedValueOnce(new Response(JSON.stringify({status:'success',data:[{...draft,revision:3}]})));
  await expect(submitEarlier('1',draft,true)).rejects.toMatchObject({state:'conflict'});
  expect(fetchMock).toHaveBeenCalledTimes(1);
  expect(fetchMock.mock.calls[0][0]).toEqual('/api/merchant/order-drafts');
});
