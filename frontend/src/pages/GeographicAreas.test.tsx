import {act,fireEvent,render as mount,screen,waitFor} from '@testing-library/react';
import {StyleProvider} from '@ant-design/cssinjs';
import {I18nProvider} from '../i18n';
import {japanTree} from './japanWards';
import GeographicAreas from './GeographicAreas';
import {Rule} from '../fees/FeeDrawer';
import {authorizedFetch,type GeographicArea} from '../api';

const api=vi.hoisted(()=>({geographicAreas:vi.fn()}));
vi.mock('../context/UserRoleContext',()=>({useUserRole:()=>({user:{platformAdmin:false}})}));
vi.mock('../api',()=>({masterDataApi:api,authorizedFetch:vi.fn(async()=>({ok:true,json:async()=>({data:{prefecture:'JP-13',rows:[{areaCode:'JP-13101',version:0,yen:null}],areaCode:'JP-13101',base:null}})}))}));
const area=(code:string,parentCode:string|null,level:1|2|3,name:string):GeographicArea=>({code,parentCode,level,name,reading:null});
const roots=[area('JP',null,1,'Japan'),area('US',null,1,'United States')];
const prefectures=[area('JP-13','JP',2,'東京都'),area('JP-01','JP',2,'北海道')];
const tokyo=[area('JP-13101','JP-13',3,'千代田区')];
function show(){localStorage.setItem('bobbuy_locale','en-US');return mount(<StyleProvider container={document.createElement('div')}><I18nProvider><GeographicAreas/></I18nProvider></StyleProvider>);}
async function select(field:string,label:string){fireEvent.mouseDown(screen.getByRole('combobox',{name:field}));const option=await waitFor(()=>{const node=document.querySelector(`.ant-select-dropdown:not(.ant-select-dropdown-hidden) [title="${label}"]`);expect(node).toBeTruthy();return node!;});fireEvent.click(option);}
beforeEach(()=>{vi.clearAllMocks();api.geographicAreas.mockImplementation((parent?:string)=>Promise.resolve(parent===undefined?roots:parent==='JP'?prefectures:parent==='JP-13'?tokyo:[]));});

it('loads Japan by default and selects a municipality by its stable code',async()=>{
 show();await screen.findByText('東京都');
 await select('Prefecture','東京都');
 await screen.findByText('千代田区');
 await select('City/ward','千代田区');
 expect(document.querySelector('.geo-selection')).toHaveTextContent('Japan / 東京都 / 千代田区');
 expect(api.geographicAreas).toHaveBeenCalledWith('JP-13');
});

it('clears descendants and ignores a late result after changing country',async()=>{
 let resolveCities!:(rows:GeographicArea[])=>void;
 api.geographicAreas.mockImplementation((parent?:string)=>parent==='JP-13'?new Promise(resolve=>{resolveCities=resolve;}):Promise.resolve(parent===undefined?roots:parent==='JP'?prefectures:[]));
 show();await screen.findByText('東京都');await select('Prefecture','東京都');
 await waitFor(()=>expect(resolveCities).toBeTypeOf('function'));
 await select('Country/region','United States');
 await screen.findByText('Only country-level reference data is currently provided for this country/region.');
 await act(async()=>{resolveCities(tokyo);});
 expect(screen.queryByText('千代田区')).not.toBeInTheDocument();
 expect(screen.getByRole('combobox',{name:'City/ward'})).toBeDisabled();
 expect(document.querySelector('.geo-selection')).toHaveTextContent('United States');
 expect(document.querySelector('.geo-selection')).not.toHaveTextContent('東京都');
});

it('shows a failed read and retries it without mutating any records',async()=>{
 api.geographicAreas.mockRejectedValueOnce(new Error('Directory unavailable'));
 show();await screen.findByText('Request failed, please try again later.');
 const button=await screen.findByRole('button',{name:'Reload'});
 await waitFor(()=>expect(button).not.toHaveClass('ant-btn-loading'));fireEvent.click(button);
 await waitFor(()=>expect(screen.queryByText('Request failed, please try again later.')).not.toBeInTheDocument());
 expect(api.geographicAreas).toHaveBeenCalledTimes(4);
});

it('uses designated-city codes, not the shared name prefix or a code range',()=>{
 const osaka=(code:string,name:string)=>area('JP-'+code,'JP-27',3,name);
 const city=osaka('27100','大阪市'), ward=osaka('27102','大阪市都島区');
 const unrelated=osaka('27101','大阪市別区');
 const tree=japanTree([city,ward,unrelated,...tokyo],'JP-27');
 expect(tree.wards.get(city.code)).toEqual([ward]);
 expect(tree.roots).toEqual([city,unrelated]);
 expect(japanTree(tokyo,'JP-13').roots).toEqual(tokyo);
});

it('keeps customer-scoped agreements separate from the directory default',async()=>{
 localStorage.setItem('bobbuy_locale','en-US');
 mount(<I18nProvider><Rule profileId="customer" area="JP-13101" admin={false} locked={false} lock={()=>{}}/></I18nProvider>);
 await screen.findByText('Customer rate');
 expect(authorizedFetch).toHaveBeenCalledWith('/api/fees/rules?areaCode=JP-13101&profileId=customer',expect.anything());
 expect(screen.queryByText('Edit shop default')).toBeNull();
});
