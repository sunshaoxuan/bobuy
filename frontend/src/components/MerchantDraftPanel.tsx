import {Alert,Button,Card} from 'antd';
import {useEffect,useState} from 'react';
import {merchantWorkflows,storefrontApi,type Order,type MerchantCustomer,type MerchantProfile,type Trip} from '../api';
import MultiDraftEditor from './MultiDraftEditor';
import {multiLabels} from './multiDraftLabels';
import {useI18n} from '../i18n';

export default function MerchantDraftPanel({orders,trips,onSubmitted,selectedTripId}:{orders?:Order[];trips:Trip[];selectedTripId?:number|null;onSubmitted:(id:number)=>void}) {
  const {t,locale}=useI18n();
  const l=multiLabels[locale];
  const [multi,setMulti]=useState<'new'|'browse'>();
  const [profiles,setProfiles]=useState<MerchantProfile[]>([]);
  const [accounts,setAccounts]=useState<MerchantCustomer[]>([]);
  const [failed,setFailed]=useState(false);
  const [attempt,retry]=useState(0);
  useEffect(()=>{
    let active=true;
    setFailed(false);
    const fail=()=>{if(active)setFailed(true);};
    merchantWorkflows.profiles().then(rows=>{if(active)setProfiles(rows);}).catch(fail);
    storefrontApi.customers().then(rows=>{if(active)setAccounts(rows);}).catch(fail);
    return ()=>{active=false;};
  },[attempt]);
  return <Card style={{marginBlock:24}} bordered={false}>
    <div className="md-bar md-entry">
      <Button type="primary" onClick={()=>setMulti('new')}>{l.start}</Button>
      <Button onClick={()=>setMulti('browse')}>{l.list}</Button>
    </div>
    {failed && <Alert type="error" message={l.failed} action={<Button onClick={()=>retry(n=>n+1)}>{t('tripNav.retry')}</Button>}/>}
    {multi && <MultiDraftEditor orders={orders} amended={onSubmitted} profiles={profiles} trips={trips} accounts={accounts}
      onProfile={p=>setProfiles(prev=>[...prev.filter(old=>old.id!==p.id),p])}
      browse={multi==='browse'} close={()=>setMulti(undefined)}
      tripId={trips.find(trip=>trip.id===selectedTripId && trip.status==='PUBLISHED' &&
        !trip.settlementFrozen && trip.deliveryDate>=new Date().toLocaleDateString('sv-SE'))?.id??null}/>}
  </Card>;
}
