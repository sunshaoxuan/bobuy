import {customerLabels} from './customerLabels';
import {Button,Input,Modal,Select} from 'antd';
import {useRef,useState} from 'react';
import {merchantWorkflows,type MerchantProfile,type MerchantCustomer} from '../api';
import {useI18n} from '../i18n';
import {checkOwner} from './multiDraftApi';
import {multiLabels} from './multiDraftLabels';

type Props={
  owner:string|null;profiles:MerchantProfile[];accounts:MerchantCustomer[];
  profileId:string;accountId?:number;disabled:boolean;
  onProfile?:(p:MerchantProfile)=>void;
  choose:(profileId:string,accountId?:number)=>void;
};

export default function OrderCustomer({owner,profiles,accounts,profileId,accountId,disabled,onProfile,choose}:Props){
  const {t,locale}=useI18n();
  const l=multiLabels[locale];
  const [alias,setAlias]=useState<string>();
  const [busy,setBusy]=useState(false);
  const [failed,setFailed]=useState(false);
  const request=useRef<{alias:string;id:string}>();
  const names=customerLabels(profiles,t('purchase.customer'),accounts);
  const linked=new Set(profiles.map(p=>p.accountId));
  async function create(){
    const name=alias?.trim();
    if(!name||busy||!onProfile)return;
    if(request.current?.alias!==name)request.current={alias:name,id:crypto.randomUUID()};
    setBusy(true);setFailed(false);
    try{
      checkOwner(owner);
      const p=await merchantWorkflows.createProfile(request.current.id,{alias:name,phone:null,addresses:[],socials:[]});
      checkOwner(owner);
      if(p.id!==request.current.id)throw Error();
      onProfile(p);choose(p.id);setAlias(undefined);request.current=undefined;
    }catch{setFailed(true);}
    finally{setBusy(false);}
  }
  return <>
    <Select popupClassName="md-customer-options" listItemHeight={44} showSearch optionFilterProp="label" aria-label={l.profile} placeholder={l.profile}
      disabled={disabled} value={accountId?names.has('account:'+accountId)?'account:'+accountId:undefined:names.has(profileId)?profileId:undefined}
      onChange={key=>{
        if(key==='new'){setAlias('');setFailed(false);}
        else if(key.startsWith('account:'))choose('',Number(key.slice(8)));
        else choose(key);
      }}
      options={[
        ...(onProfile?[{value:'new',label:t('workflow.new_customer')}]:[]),
        ...profiles.map(p=>({value:p.id,label:names.get(p.id)})),
        ...accounts.filter(a=>!linked.has(a.customerId)).map(a=>({value:'account:'+a.customerId,
          label:names.get('account:'+a.customerId)}))
      ]}/>
    <Modal rootClassName="md-submit" open={alias!==undefined} title={t('workflow.new_customer')}
      footer={null} closable={false} onCancel={()=>{if(!busy)setAlias(undefined);}}>
      <div className="md-stack">
        <Input aria-label={t('customers.name')} placeholder={t('customers.name')} value={alias}
          disabled={busy} maxLength={120} onChange={e=>setAlias(e.target.value)}/>
        {failed && <span role="alert">{t('operation.unsaved')}</span>}
        <div className="md-bar"><Button disabled={busy} onClick={()=>setAlias(undefined)}>{t('common.cancel')}</Button>
          <Button type="primary" disabled={!alias?.trim()} loading={busy} onClick={()=>void create()}>{t('workflow.new_customer')}</Button></div>
      </div>
    </Modal>
  </>;
}
