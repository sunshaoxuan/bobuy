import {useState} from 'react';
import {Alert,Button,Input,Table} from 'antd';
import {recommendationApi,type RecommendationDetail,type LocalizationRow} from '../api';
import {useI18n} from '../i18n';
const languageLabels={'ja-JP':'日本語','zh-CN':'简体中文','zh-TW':'繁體中文','en-US':'English'} as const;
export default function RecommendationLocalization({detail,onChange}:{detail:RecommendationDetail;onChange:(v:RecommendationDetail)=>void}){
 const {t}=useI18n();const [value,setValue]=useState(''),[rows,setRows]=useState<LocalizationRow[]>([]),[busy,setBusy]=useState(false),[error,setError]=useState('');
 function exportRows(){setValue(JSON.stringify(detail.items.map(item=>{const source=item.sourceFacts??item;return {itemId:item.id,sourceHash:source.translationSource,source:{postId:detail.post.id,itemNumber:source.itemNumber??null,jaName:source.name},specification:source.specification??'',description:source.description??'',translations:source.translations&&Object.keys(source.translations).length?source.translations:Object.fromEntries(['zh-CN','zh-TW','en-US'].map(locale=>[locale,{name:item.catalogDriven?source.name:'',specification:item.catalogDriven?(source.specification??''):'',description:item.catalogDriven?(source.description??''):'',offerNotes:''}]))};}),null,2));setRows([]);}
 function preview(){setError('');try{const values=JSON.parse(value) as LocalizationRow[];if(!Array.isArray(values)||!values.length||values.length>200)throw Error(t('translation.invalid'));
  const seen=new Set<number>();for(const row of values){const item=detail.items.find(i=>i.id===row.itemId);if(!item||seen.has(row.itemId)||row.sourceHash!==(item.sourceFacts?.translationSource??item.translationSource)||!row.translations||!Object.keys(row.translations).length||Object.entries(row.translations).some(([locale,text])=>!['zh-CN','zh-TW','en-US'].includes(locale)||!text?.name?.trim()))throw Error(t('translation.invalid'));seen.add(row.itemId);}setRows(values.map(row=>({itemId:row.itemId,sourceHash:row.sourceHash,specification:row.specification,description:row.description,translations:row.translations})));
 }catch(e){setRows([]);setError((e as Error).message);}}
 async function save(){setBusy(true);setError('');try{onChange(await recommendationApi.localize(detail.post.id,{rows,version:detail.post.version,reviewed:true}));setRows([]);setValue('');}catch(e){setError((e as Error).message);}finally{setBusy(false);}}
 return <section className="rec-localization"><h2>{t('translation.title')}</h2><Alert type="info" message={t('translation.hint')} showIcon/>
  {detail.items.some(i=>i.catalogDriven)&&<Alert type="info" message={t('master.offer_only')}/>}<Button onClick={exportRows}>{t('translation.export')}</Button><Input.TextArea aria-label={t('translation.json')} value={value} rows={7} onChange={e=>{setValue(e.target.value);setRows([]);}}/>
  <Button disabled={!value.trim()||busy} onClick={preview}>{t('rec.batch_preview')}</Button>{error&&<Alert type="error" message={error}/>}
  {rows.length>0&&<><Table rowKey="itemId" pagination={{pageSize:8,showSizeChanger:false}} dataSource={rows} scroll={{x:650}} columns={[{title:t('rec.code'),dataIndex:'itemId'},{title:languageLabels['ja-JP'],render:(_,row)=>detail.items.find(i=>i.id===row.itemId)?.name},...(['zh-CN','zh-TW','en-US'] as const).map(locale=>({title:languageLabels[locale],render:(_:unknown,row:LocalizationRow)=><>{row.translations[locale]?.name||'—'}</>}))]}/><Button type="primary" loading={busy} onClick={()=>void save()}>{t('translation.save')}</Button></>}
 </section>;
}
