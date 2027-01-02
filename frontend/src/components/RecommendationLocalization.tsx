import {CatalogImportText,downloadCatalogText} from './CatalogImportText';
import {useState} from 'react';
import {Alert,Button,Table} from 'antd';
import {recommendationApi,type RecommendationDetail,type LocalizationRow} from '../api';
import {useI18n} from '../i18n';
const languageLabels={'ja-JP':'日本語','zh-CN':'简体中文','zh-TW':'繁體中文','en-US':'English'} as const;
export default function RecommendationLocalization({detail,onChange}:{detail:RecommendationDetail;onChange:(v:RecommendationDetail)=>void}){
 const {t}=useI18n();const [value,setValue]=useState(''),[rows,setRows]=useState<LocalizationRow[]>([]),[busy,setBusy]=useState(false),[error,setError]=useState('');
 function exportRows(){downloadCatalogText(JSON.stringify(detail.items.map(item=>{const source=item.sourceFacts??item;return {itemId:item.id,sourceHash:source.translationSource,source:{postId:detail.post.id,itemNumber:source.itemNumber??null,jaName:source.name},specification:source.specification??'',description:source.description??'',translations:source.translations&&Object.keys(source.translations).length?source.translations:Object.fromEntries(['zh-CN','zh-TW','en-US'].map(locale=>[locale,{name:item.catalogDriven?source.name:'',specification:item.catalogDriven?(source.specification??''):'',description:item.catalogDriven?(source.description??''):'',offerNotes:''}]))};}),null,2),'translations.json');}
 function preview(){setError('');try{const values=JSON.parse(value) as LocalizationRow[];if(!Array.isArray(values)||!values.length||values.length>200)throw Error(t('translation.invalid'));
  const seen=new Set<number>();for(const row of values){const item=detail.items.find(i=>i.id===row.itemId);if(!item||seen.has(row.itemId)||row.sourceHash!==(item.sourceFacts?.translationSource??item.translationSource)||!row.translations||!Object.keys(row.translations).length||Object.entries(row.translations).some(([locale,text])=>!['zh-CN','zh-TW','en-US'].includes(locale)||!text?.name?.trim()))throw Error(t('translation.invalid'));seen.add(row.itemId);}setRows(values.map(row=>({itemId:row.itemId,sourceHash:row.sourceHash,specification:row.specification,description:row.description,translations:row.translations})));
 }catch(e){setRows([]);setError(t('translation.invalid'));}}
 function previewText(text?:LocalizationRow['translations'][string]){if(!text)return '—';const lines=[text.name?.trim(),text.specification?.trim()&&`${t('master.specifications')}: ${text.specification.trim()}`,text.description?.trim()&&`${t('master.descriptions')}: ${text.description.trim()}`,text.offerNotes?.trim()&&`${t('rec.fact.offerNotes')}: ${text.offerNotes.trim()}`].filter(Boolean);return lines.join('\n')||'—';}
 async function save(){if(!rows.length||busy)return;setBusy(true);setError('');try{onChange(await recommendationApi.localize(detail.post.id,{rows,version:detail.post.version,reviewed:true}));setRows([]);setValue('');}catch(e){setError(t('translation.invalid'));}finally{setBusy(false);}}
 return <section className="rec-localization"><h2>{t('translation.title')}</h2><Alert type="info" message={t('translation.hint')} showIcon/>
  {detail.items.some(i=>i.catalogDriven)&&<Alert type="info" message={t('master.offer_only')}/>}<Button onClick={exportRows}>{t('translation.export')}</Button><CatalogImportText label={t('translation.json')} loaded={!!value} disabled={busy} onReplace={text=>{setValue(text);setError('');setRows([]);}}/>
  <Button disabled={!value.trim()||busy} onClick={preview}>{t('rec.batch_preview')}</Button>{error&&<Alert type="error" message={error}/>}
  {rows.length>0&&<><Table<LocalizationRow> className="rec-translation-preview" rowKey="itemId"
    pagination={{pageSize:8,showSizeChanger:false}} dataSource={rows} tableLayout="fixed" columns={[
     {title:t('rec.code'),render:(_:unknown,row:LocalizationRow)=>detail.items.find(i=>i.id===row.itemId)?.itemNumber},
     {title:languageLabels['ja-JP'],render:(_:unknown,row:LocalizationRow)=>detail.items.find(i=>i.id===row.itemId)?.name},
     ...(['zh-CN','zh-TW','en-US'] as const).map(locale=>({
      title:languageLabels[locale],render:(_:unknown,row:LocalizationRow)=>previewText(row.translations[locale])
     }))
    ].map(column=>({...column,onCell:()=>({'data-label':column.title} as React.TdHTMLAttributes<HTMLTableCellElement>)}))}/>
  <Button type="primary" loading={busy} onClick={()=>void save()}>{t('translation.save')}</Button></>}
 </section>;
}
