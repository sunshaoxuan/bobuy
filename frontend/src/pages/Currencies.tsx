import './referencePages.css';
import {useEffect,useState} from 'react';
import {Alert,Button,Table,Tag} from 'antd';
import {masterDataApi,type CurrencyDefinition} from '../api';
import {useI18n} from '../i18n';

export default function Currencies(){
 const {t}=useI18n();
 const [rows,setRows]=useState<CurrencyDefinition[]>([]),[busy,setBusy]=useState(true),[error,setError]=useState(''),[reload,setReload]=useState(0);
 useEffect(()=>{let active=true;setBusy(true);setError('');void masterDataApi.currencies().then(value=>{if(active)setRows(value);}).catch(e=>{if(active)setError((e as Error).message);}).finally(()=>{if(active)setBusy(false);});return()=>{active=false;};},[reload]);
 return <section className="currency-master reference-page"><header><div><h1>{t('currency.title')}</h1><p>{t('reference.hint')}</p></div>
   <Button onClick={()=>setReload(value=>value+1)} loading={busy}>{t('currency.reload')}</Button>
  </header>
  {error&&<Alert type="error" message={t('errors.request_failed')}/>}
  <Table rowKey="code" loading={busy} pagination={false} dataSource={rows} tableLayout="fixed" columns={[
   {title:t('sale.currency'),dataIndex:'code',render:value=><strong>{value}</strong>},
   {title:t('sale.symbol'),dataIndex:'symbol'},
   {title:t('sale.digits'),dataIndex:'fractionDigits',align:'center'},
   {title:t('currency.status'),width:'36%',render:(_,value)=><Tag className={value.saleEnabled?'currency-active':''}>{t(value.saleEnabled?'reference.enabled':'reference.reserved')}</Tag>}
  ]}/>
 </section>;
}
