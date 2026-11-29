import {fireEvent,render,screen,waitFor} from '@testing-library/react';
import {beforeEach,describe,expect,it,vi} from 'vitest';
import {I18nProvider} from '../i18n';
import {recommendationApi,type RecommendationDetail,type RecommendationItem} from '../api';
import RecommendationLocalization from './RecommendationLocalization';
vi.mock('../api',()=>({recommendationApi:{localize:vi.fn()}}));
const item={id:7,name:'ざくろ',imageUrl:'',translationSource:'hash',translations:{}} as RecommendationItem;
const detail:RecommendationDetail={post:{id:1,title:'Issue',published:false,version:3,updatedAt:''},body:'',items:[item]};
const payload=JSON.stringify([{itemId:7,sourceHash:'hash',translations:{'zh-CN':{name:'美国石榴',specification:'4个',offerNotes:'会员价'}}}]);
beforeEach(()=>{vi.clearAllMocks();localStorage.setItem('bobuy_locale','zh-CN');});
describe('recommendation language import confirmation',()=>{
 it('keeps save disabled until the preview, including offer notes, is confirmed',async()=>{
  vi.mocked(recommendationApi.localize).mockResolvedValue(detail);
  render(<I18nProvider><RecommendationLocalization detail={detail} onChange={vi.fn()}/></I18nProvider>);
  fireEvent.change(screen.getByLabelText(/多语 JSON/),{target:{value:payload}});
  fireEvent.click(screen.getByRole('button',{name:'校验并加入预览'}));
  expect(await screen.findAllByText(/会员价/)).not.toHaveLength(0);
  const save=screen.getByRole('button',{name:'保存多语文本'});
  expect(save).toBeDisabled();
  expect(screen.getByRole('status')).toHaveTextContent('请先勾选确认，再保存本次导入');
  fireEvent.click(save);
  expect(recommendationApi.localize).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('checkbox',{name:'我确认把预览中的名称、规格、介绍和适用条件写入'}));
  expect(save).toBeEnabled();
  fireEvent.click(save);
  await waitFor(()=>expect(recommendationApi.localize).toHaveBeenCalledWith(1,{rows:JSON.parse(payload),version:3,reviewed:true}));
 });
});
