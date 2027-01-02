import {useRef,useState} from 'react';
import '../pages/categoryPreview.css';
import type {TableColumnsType} from 'antd';
import {Alert,Button,Checkbox,Table,Upload} from 'antd';
import {authenticatedDownload,authenticatedFormPost} from '../api';
import {useI18n} from '../i18n';
type Preview={revision:string;fileHash:string;valid:boolean;rows:{row:number;id:string;parentId:string|null;name:Record<string,string>;sortOrder:number;imageUrl:string|null;action:string;errors:string[]}[]};
export default function CategoryStructureTransfer({onSaved,nodes=[]}:{onSaved:()=>Promise<void>;nodes?:{id:string;name:Record<string,string>}[]}){
 const {t,locale}=useI18n();const [file,setFile]=useState<File>(),[preview,setPreview]=useState<Preview>(),[confirmed,setConfirmed]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState(''),[done,setDone]=useState(false);const generation=useRef(0);
 function select(file?:File){generation.current++;setFile(file);setPreview(undefined);setConfirmed(false);setError('');setDone(false);}
 async function run(commit=false){if(!file||busy||commit&&(!preview?.valid||!confirmed))return;const version=generation.current;setBusy(true);setError('');setDone(false);
  try{const form=new FormData();form.append('file',file);if(commit&&preview){form.append('revision',preview.revision);form.append('fileHash',preview.fileHash);form.append('confirmed','true');}
   const result=await authenticatedFormPost<Preview>('/api/category-tree/import/'+(commit?'confirm':'preview'),form);if(version!==generation.current)return;
   setPreview(result);setConfirmed(false);if(commit){setDone(true);setPreview(undefined);await onSaved();}
  }catch(e){if(version===generation.current)setError(t('categoryImport.failed'));}finally{setBusy(false);}
 }
 async function download(template:boolean){try{await authenticatedDownload('/api/category-tree/export.csv?template='+template,template?'category-structure-template.csv':'category-structure.csv');}catch(e){setError(t('categoryImport.failed'));}}
 function describeError(message:string){
  if(message==='Invalid or duplicate ID'||message==='Duplicate ID')return t('categoryTransfer.invalidKey');
  if(message==='sortOrder must be a nonnegative integer')return t('categoryTransfer.invalidOrder');
  if(message.startsWith('Invalid name: ')){
   const language=message.slice('Invalid name: '.length);
   return t('categoryTransfer.invalidName')+(['ja-JP','zh-CN','zh-TW','en-US'].includes(language)?' · '+t('categoryTree.name.'+language):'');
  }
  return message;
 }
 const columns:TableColumnsType<Preview['rows'][number]>=[{title:t('categoryImport.row'),dataIndex:'row'},{title:t('categoryTree.parent'),render:(_,r)=>{const parent=preview?.rows.find(n=>n.id===r.parentId)||nodes.find(n=>n.id===r.parentId);return parent?(parent.name[locale]||parent.name['ja-JP']):t('categoryTree.root');}},{title:t('categoryTree.name.ja-JP'),render:(_,r)=>r.name['ja-JP']},{title:t('categoryTransfer.order'),dataIndex:'sortOrder'},{title:t('categoryImport.result'),render:(_,r)=>r.errors.map(describeError).join('; ')||t(r.action==='CREATE'?'categoryTransfer.create':'categoryTransfer.update')}];
 return <div className="category-structure-transfer"><h2>{t('categoryTransfer.title')}</h2><p>{t('categoryTransfer.help')}</p>
  <div className="category-tree-actions"><Button disabled={busy} onClick={()=>void download(true)}>{t('categoryImport.template')}</Button><Button disabled={busy} onClick={()=>void download(false)}>{t('categoryTransfer.export')}</Button>
  <Upload accept=".csv" maxCount={1} disabled={busy} beforeUpload={f=>{select(f);return false;}} onRemove={()=>select()}><Button disabled={busy}>{t('categoryImport.choose')}</Button></Upload>
  <Button disabled={!file||busy} onClick={()=>void run()}>{t('categoryImport.preview')}</Button></div>
  {error&&<Alert type="error" showIcon message={error}/>} {done&&<Alert type="success" message={t('categoryTransfer.done')}/>}
  {preview&&<><Table className="content-category-preview" rowKey="row" pagination={{pageSize:10,hideOnSinglePage:true}} scroll={{x:700}} dataSource={preview.rows} columns={columns.map(column=>({...column,onCell:()=>({'data-label':column.title} as React.TdHTMLAttributes<HTMLTableCellElement>)}))}/>
  <p>{t(!preview.valid?'categoryImport.resolveErrors':confirmed?'categoryImport.ready':'categoryImport.checkRequired')}</p>
  <Checkbox disabled={busy} checked={confirmed} onChange={e=>setConfirmed(e.target.checked)}>{t('categoryTransfer.confirm')}</Checkbox>
  <Button type="primary" disabled={!preview.valid||!confirmed||busy} onClick={()=>void run(true)}>{t('categoryImport.confirm')}</Button></>}
 </div>;
}
