import * as transfer from './CatalogImportText';
vi.mock('./ProductPhotoHistory',()=>({default:()=>null}));
import {fireEvent,render,screen,waitFor} from '@testing-library/react';
import {beforeEach,expect,it,vi} from 'vitest';
import ProductCatalogPanel from './ProductCatalogPanel';
import {I18nProvider,translate,type Locale} from '../i18n';
// jsdom's selector engine cannot parse Ant Select's :has sibling selector.
// Exercise the panel contract here; real Select behavior is covered in browser acceptance.
vi.mock('antd',async()=>{const actual=await vi.importActual<typeof import('antd')>('antd');return {...actual,TreeSelect:(await import('../test/CategoryTreeSelectMock')).CategoryTreeSelectMock,Select:({options=[],value,onChange,...props}:any)=><select aria-label={props['aria-label']} value={value??''} onChange={event=>onChange?.(event.target.value)}><option value=""/>{options.map((option:any)=><option key={option.value} value={option.value}>{option.label}</option>)}</select>};});
const mock=vi.hoisted(()=>({get:vi.fn(),restore:vi.fn(),audit:vi.fn(),proposals:vi.fn(),preview:vi.fn(),save:vi.fn(),saveManagementNote:vi.fn(),upload:vi.fn(),options:vi.fn()}));
const tree=vi.hoisted(()=>({list:vi.fn(),product:vi.fn(),assign:vi.fn()}));
vi.mock('../api',()=>({productCatalogApi:mock,recommendationTaxonomyApi:{options:mock.options},categoryTreeApi:tree}));
beforeEach(()=>{tree.list.mockResolvedValue([{id:'rec-cat-private',parentId:null,name:{'ja-JP':'食品'},fullPath:['rec-cat-private'],sortOrder:0,productCount:1}]);tree.product.mockResolvedValue({productId:'p1',categoryNodeId:'rec-cat-private',categoryNodeIds:['rec-cat-private'],revision:0});tree.assign.mockResolvedValue({productId:'p1',categoryNodeId:null,categoryNodeIds:[],revision:1});});
const value={productId:'p1',version:7,name:{'ja-JP':'日本商品','zh-CN':'中文商品','zh-TW':'繁體商品','en-US':'Product'},description:{},itemNumber:'000123',brand:null,specification:{'ja-JP':'2個'},model:null,packaging:null,categoryIds:[],supplierId:null,gallery:[],translationsReviewed:true};
it('saves an explicitly cleared primary path and never displays internal category keys',async()=>{
 render(<I18nProvider><ProductCatalogPanel entries={[]} id="p1" onChoose={vi.fn()} onSaved={vi.fn()}/></I18nProvider>);
 await screen.findByDisplayValue('000123');expect(document.body.textContent).not.toContain('rec-cat-private');
 fireEvent.click(screen.getByRole('button',{name:'Clear to Uncategorized'}));
 const checks=screen.getAllByRole('checkbox');fireEvent.click(checks[checks.length-1]);
 fireEvent.click(screen.getByRole('button',{name:/confirm and save/i}));
 await waitFor(()=>expect(tree.assign).toHaveBeenCalledWith('p1',[],null,0));
});
beforeEach(()=>{vi.clearAllMocks();localStorage.setItem('bobbuy_locale','en-US');mock.get.mockResolvedValue({value,canonical:false,sourceItemIds:[1]});mock.options.mockResolvedValue({categories:[],suppliers:[]});mock.proposals.mockResolvedValue([{value,changes:['master.canonical_save'],warnings:[]}]);mock.preview.mockImplementation(async rows=>rows.map((value:unknown)=>({value,changes:[],warnings:[]})));mock.save.mockResolvedValue([{value:{...value,version:8},canonical:true}]);});
it('saves only categories for a legacy master missing ja-JP without catalog validation or writes',async()=>{
 const legacyValue={...value,name:{...value.name,'ja-JP':''}};mock.get.mockResolvedValue({value:legacyValue,canonical:false,sourceItemIds:[1]});
 render(<I18nProvider><ProductCatalogPanel entries={[]} id="p1" onChoose={vi.fn()} onSaved={vi.fn()}/></I18nProvider>);
 await screen.findByDisplayValue('000123');fireEvent.click(screen.getByRole('button',{name:'Clear to Uncategorized'}));
 const checks=screen.getAllByRole('checkbox');fireEvent.click(checks[checks.length-1]);fireEvent.click(screen.getByRole('button',{name:/confirm and save/i}));
 await waitFor(()=>expect(tree.assign).toHaveBeenCalledWith('p1',[],null,0));expect(screen.queryByText('Japanese source name is required')).not.toBeInTheDocument();expect(mock.preview).not.toHaveBeenCalled();expect(mock.save).not.toHaveBeenCalled();
});
it('edits four languages and saves once after review',async()=>{
 const onSaved=vi.fn();render(<I18nProvider><ProductCatalogPanel entries={[]} id="p1" onChoose={vi.fn()} onSaved={onSaved}/></I18nProvider>);
 await screen.findByDisplayValue('000123');fireEvent.click(screen.getByRole('tab',{name:'Languages & descriptions'}));await screen.findByDisplayValue('日本商品');expect(screen.getByRole('radio',{name:'繁體中文'})).toBeInTheDocument();
 const save=screen.getByRole('button',{name:/confirm and save/i});expect(save).toBeDisabled();
 const checks=screen.getAllByRole('checkbox');fireEvent.click(checks[checks.length-1]);fireEvent.click(save);
 await waitFor(()=>expect(onSaved).toHaveBeenCalled());expect(mock.preview).not.toHaveBeenCalled();expect(mock.save).toHaveBeenCalledWith([value]);
 expect(mock.save.mock.calls[0][0][0]).not.toHaveProperty('basePrice');expect(mock.save.mock.calls[0][0][0]).not.toHaveProperty('sale');
});
it('saves and clears a private note without reviewing or saving the other product changes',async()=>{
 mock.get.mockResolvedValue({value:{...value,managementNote:'Follow up privately'},canonical:true,sourceItemIds:[1]});
 render(<I18nProvider><ProductCatalogPanel entries={[]} id="p1" onChoose={vi.fn()} onSaved={vi.fn()}/></I18nProvider>);
 const note=await screen.findByRole('textbox',{name:'Management note'});expect(note).toHaveValue('Follow up privately');expect(note).not.toHaveAttribute('maxlength');
 const expanded='Follow up privately\n'+ 'Additional notes.\n'.repeat(200);
 mock.saveManagementNote.mockResolvedValueOnce({managementNote:expanded}).mockResolvedValueOnce({managementNote:null});
 fireEvent.change(screen.getByLabelText('Brand'),{target:{value:'Separate unsaved draft'}});
 fireEvent.change(note,{target:{value:expanded}});
 expect(screen.getByRole('button',{name:/confirm and save/i})).toBeDisabled();
 const saveNote=screen.getByRole('button',{name:'Save management note'});
 fireEvent.click(saveNote);
 await screen.findByText('Management note saved.');
 expect(mock.saveManagementNote).toHaveBeenCalledWith('p1','Follow up privately',expanded);
 expect(screen.getByDisplayValue('Separate unsaved draft')).toBeInTheDocument();
 fireEvent.change(note,{target:{value:''}});fireEvent.click(saveNote);
 await screen.findByText('Management note saved.');
 expect(mock.saveManagementNote).toHaveBeenLastCalledWith('p1',expanded,'');
 expect(mock.save).not.toHaveBeenCalled();expect(mock.preview).not.toHaveBeenCalled();expect(tree.assign).not.toHaveBeenCalled();
});
it.each<[Locale,string]>([
 ['zh-CN','简短填写当前状态或待核事项'],
 ['zh-TW','簡短填寫目前狀態或待確認事項'],
 ['ja-JP','現在の状況や確認事項を簡潔に入力'],
 ['en-US','Briefly note the current status or items to review']
])('shows a compact multiline management note hint only while empty in %s',async(locale,placeholder)=>{
 localStorage.setItem('bobbuy_locale',locale);mock.get.mockResolvedValue({value:{...value,managementNote:null},canonical:true,sourceItemIds:[1]});
 render(<I18nProvider><ProductCatalogPanel entries={[]} id="p1" onChoose={vi.fn()} onSaved={vi.fn()}/></I18nProvider>);
 const note=await screen.findByRole('textbox',{name:translate(locale,'master.management_note')});
 expect(note).toHaveAttribute('rows','1');expect(note).toHaveAttribute('placeholder',placeholder);expect(note).toHaveValue('');expect(note).not.toHaveAttribute('maxlength');
 fireEvent.change(note,{target:{value:'first line\nsecond line'}});
 expect(note).toHaveValue('first line\nsecond line');expect(note).not.toHaveDisplayValue(placeholder);
});
it('exports actual audit originals without previewing or canonicalizing legacy masters',async()=>{
 const download=vi.spyOn(transfer,'downloadCatalogText').mockImplementation(()=>{});
 const original={current:{value,canonical:false,sourceItemIds:[248]},originalCatalogData:null,sources:[{itemId:248,postId:7,referencePrice:1234}]};mock.audit.mockResolvedValue([original]);
 render(<I18nProvider><ProductCatalogPanel entries={[]} onChoose={vi.fn()} onSaved={vi.fn()}/></I18nProvider>);
 fireEvent.click(screen.getByRole('button',{name:/review and complete/i}));fireEvent.click(await screen.findByRole('button',{name:'Read original masters and linked issues (read only)'}));
 await waitFor(()=>expect(download).toHaveBeenCalledWith(JSON.stringify([original],null,2),'product-audit.json'));
 expect(screen.queryByDisplayValue(/sourceItemIds/)).not.toBeInTheDocument();
 download.mockRestore();
 expect(mock.preview).not.toHaveBeenCalled();expect(mock.save).not.toHaveBeenCalled();
});
it('restores a complete checkpoint explicitly and reports legacy state without saving it as canonical',async()=>{
 mock.get.mockResolvedValue({value,canonical:true,sourceItemIds:[1],recoveryId:'checkpoint-1'});
 mock.restore.mockResolvedValue({value:{...value,version:8},canonical:false,sourceItemIds:[1],recoveryId:'redo-1'});
 const onSaved=vi.fn();render(<I18nProvider><ProductCatalogPanel entries={[]} id="p1" onChoose={vi.fn()} onSaved={onSaved}/></I18nProvider>);
 fireEvent.click(await screen.findByRole('button',{name:'Restore previous master'}));
 expect(screen.getByRole('dialog',{name:'Restore previous master'}).closest('.ant-modal-wrap')).toHaveStyle({zIndex:'1200'});
 expect(mock.restore).not.toHaveBeenCalled();fireEvent.click(screen.getByRole('button',{name:'OK'}));
 await waitFor(()=>expect(mock.restore).toHaveBeenCalledWith('p1','checkpoint-1',7));
 await waitFor(()=>expect(onSaved).toHaveBeenCalledWith([{...value,version:8}],false));expect(mock.save).not.toHaveBeenCalled();
});
it('requires a successful preview again after bulk JSON correction',async()=>{
 mock.proposals.mockResolvedValue([{value,changes:['master.canonical_save'],warnings:[]},{value:{...value,productId:'unrelated-no-source'},changes:[],warnings:['master.no_source']}]);
 render(<I18nProvider><ProductCatalogPanel entries={[]} onChoose={vi.fn()} onSaved={vi.fn()}/></I18nProvider>);
 fireEvent.click(screen.getByRole('button',{name:/review and complete/i}));fireEvent.click(await screen.findByRole('button',{name:/suggest/i}));
 const input=await screen.findByRole('button',{name:'Paste full contents'});await screen.findByText(/Received. Paste again/);
 expect(document.body.textContent).not.toContain('unrelated-no-source');
 fireEvent.paste(input,{clipboardData:{getData:()=>'invalid'}});fireEvent.click(screen.getByRole('button',{name:/preview/i}));
 await waitFor(()=>expect(screen.getByRole('button',{name:/confirm and save/i})).toBeDisabled());expect(mock.save).not.toHaveBeenCalled();
});
it('previews translation-only changes in every language and saves with one confirmation',async()=>{
 const translated={...value,description:{'en-US':'Verified English description','ja-JP':'商品説明'}};
 mock.preview.mockResolvedValue([{value:translated,changes:[],warnings:[],translationOnly:true}]);
 render(<I18nProvider><ProductCatalogPanel entries={[]} onChoose={vi.fn()} onSaved={vi.fn()}/></I18nProvider>);
 fireEvent.click(screen.getByRole('button',{name:/review and complete/i}));
 fireEvent.paste(await screen.findByRole('button',{name:'Paste full contents'}),{clipboardData:{getData:()=>JSON.stringify([translated])}});
 fireEvent.click(screen.getByRole('button',{name:/preview/i}));
 await screen.findByText(/Verified English description/);
 expect(screen.queryByRole('checkbox',{name:/reviewed/i})).not.toBeInTheDocument();
 const save=screen.getByRole('button',{name:/confirm and save/i});
 await waitFor(()=>{
  expect(save).toBeEnabled();
  expect(save).not.toHaveClass('ant-btn-loading');
 });
 fireEvent.click(save);
 await waitFor(()=>expect(mock.save).toHaveBeenCalledWith([translated],true));
});
it('keeps draft values across tabs and requires explicit discard on close',async()=>{
 const choose=vi.fn();render(<I18nProvider><ProductCatalogPanel entries={[]} id="p1" onChoose={choose} onSaved={vi.fn()}/></I18nProvider>);
 await screen.findByDisplayValue('000123');fireEvent.change(screen.getByLabelText('Brand'),{target:{value:'Draft brand'}});
 fireEvent.click(screen.getByRole('tab',{name:'Languages & descriptions'}));fireEvent.click(screen.getByRole('tab',{name:'Product details'}));expect(screen.getByDisplayValue('Draft brand')).toBeInTheDocument();
 fireEvent.click(screen.getByRole('button',{name:'Close'}));await screen.findByText('Unsaved changes');expect(choose).not.toHaveBeenCalled();fireEvent.click(screen.getByRole('button',{name:'Keep editing'}));expect(screen.getByDisplayValue('Draft brand')).toBeInTheDocument();
 fireEvent.click(screen.getByRole('button',{name:'Close'}));fireEvent.click(await screen.findByRole('button',{name:'Discard changes'}));await waitFor(()=>expect(choose).toHaveBeenCalledWith(undefined));expect(mock.save).not.toHaveBeenCalled();
});
it('locates the Japanese required-name error in the copy tab without an API write',async()=>{
 render(<I18nProvider><ProductCatalogPanel entries={[]} id="p1" onChoose={vi.fn()} onSaved={vi.fn()}/></I18nProvider>);
 await screen.findByDisplayValue('000123');fireEvent.click(screen.getByRole('tab',{name:'Languages & descriptions'}));fireEvent.change(screen.getByRole('textbox',{name:'Name (translation only; no Japanese suffix) ja-JP'}),{target:{value:''}});
 fireEvent.click(screen.getByRole('tab',{name:'Product details'}));const checks=screen.getAllByRole('checkbox');fireEvent.click(checks[checks.length-1]);fireEvent.click(screen.getByRole('button',{name:/confirm and save/i}));
 await screen.findByText('Japanese source name is required');expect(screen.getByRole('tab',{name:'Languages & descriptions'})).toHaveAttribute('aria-selected','true');expect(screen.getByRole('textbox',{name:'Name (translation only; no Japanese suffix) ja-JP'})).toHaveFocus();expect(mock.preview).not.toHaveBeenCalled();expect(mock.save).not.toHaveBeenCalled();
});

it('reports every rejected import row and keeps confirmation disabled',async()=>{
 mock.preview.mockRejectedValue(new Error('master.conflict'));
 render(<I18nProvider><ProductCatalogPanel entries={[]} onChoose={vi.fn()} onSaved={vi.fn()}/></I18nProvider>);
 fireEvent.click(screen.getByRole('button',{name:/review and complete/i}));
 fireEvent.paste(await screen.findByRole('button',{name:'Paste full contents'}),{clipboardData:{getData:()=>JSON.stringify([value,{...value,productId:'p2'}])}});
 fireEvent.click(screen.getByRole('button',{name:/preview/i}));
 await waitFor(()=>expect(screen.getByRole('alert')).toHaveTextContent(/1:.*2:/));
 expect(screen.getByRole('button',{name:/confirm and save/i})).toBeDisabled();expect(mock.save).not.toHaveBeenCalled();
});
