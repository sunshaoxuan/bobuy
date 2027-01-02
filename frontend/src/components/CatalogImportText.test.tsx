import {fireEvent,render,screen} from '@testing-library/react';
import {expect,it,vi} from 'vitest';
import {I18nProvider} from '../i18n';
import type {RecommendationDetail} from '../api';
import RecommendationGallery from './RecommendationGallery';
import RecommendationLocalization from './RecommendationLocalization';

const detail={post:{id:123,version:99},items:[{id:71821,itemNumber:'008031',name:'Green tea',gallery:[]}]} as unknown as RecommendationDetail;

it.each([['translation',RecommendationLocalization],['gallery',RecommendationGallery]] as const)('%s keeps internal fields and parse errors out of import previews',(_,Component)=>{
  localStorage.setItem('bobbuy_locale','zh-CN');
  const onChange=vi.fn();
  const {container}=render(<I18nProvider><Component detail={detail} onChange={onChange}/></I18nProvider>);
  const file=container.querySelector('input[type=file]');
  if(file)fireEvent.change(file,{target:{files:[new File(['sample'],'tea.jpg',{type:'image/jpeg'})]}});
  const field=container.querySelector('textarea')!;
  fireEvent.change(field,{target:{value:'[{"itemId":71821,"sourceHash":"synthetic"'}});
  expect(field).toHaveValue('');
  fireEvent.click(screen.getByText('校验并加入预览'));
  expect(container.textContent).toMatch(/请用最新|请核对商品货号/);
  expect(container.textContent).not.toMatch(/71821|sourceHash|SyntaxError|itemId/);
  expect(onChange).not.toHaveBeenCalled();
});
