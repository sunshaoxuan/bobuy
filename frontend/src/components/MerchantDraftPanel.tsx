import {Alert,Button,Card,Form,Input,InputNumber,Modal,Select,Space,Tag} from 'antd';
import {useEffect,useRef,useState} from 'react';
import {merchantWorkflows,storefrontApi,type MerchantCustomer,type MerchantOrderDraft,type MerchantProfile,type Trip} from '../api';
import MultiDraftEditor from './MultiDraftEditor';
import {multiLabels} from './multiDraftLabels';
import {MerchantProductField} from './MerchantProductPicker';
import {useI18n} from '../i18n';

type CreateFields={tripId:number;customer:string;alias?:string};
type Details={productId:string;quantity:number;unitPrice:number};

export default function MerchantDraftPanel({trips,onSubmitted,selectedTripId}:{trips:Trip[];selectedTripId?:number|null;onSubmitted:(id:number)=>void}) {
  const {t,locale}=useI18n();
  const l=multiLabels[locale];
  const [multi,setMulti]=useState<'new'|'browse'>();
  const [form]=Form.useForm<CreateFields>();
  const customer=Form.useWatch('customer',form);
  const [profiles,setProfiles]=useState<MerchantProfile[]>([]);
  const [accounts,setAccounts]=useState<MerchantCustomer[]>([]);
  const [drafts,setDrafts]=useState<MerchantOrderDraft[]>([]);
  const [details]=Form.useForm<Details>();
  const count=Form.useWatch('quantity',details);
  const [editing,setEditing]=useState<MerchantOrderDraft>();
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState('');
  const request=useRef<{key:string;id:string}>();
  function load() {
    return Promise.all([merchantWorkflows.profiles(),storefrontApi.customers(),merchantWorkflows.drafts()])
      .then(([p,a,d])=>{setProfiles(p);setAccounts(a);setDrafts(d);});
  }
  useEffect(()=>{void load().catch(reason=>setError(reason.message));},[]);
  async function create(values:CreateFields) {
    const choice=values.customer==='new'?{newAlias:values.alias?.trim()}:
      values.customer.startsWith('profile:')?{profileId:values.customer.slice(8)}:{accountId:Number(values.customer.slice(8))};
    const payload={tripId:values.tripId,...choice};
    const key=JSON.stringify(payload);
    if(request.current?.key!==key)request.current={key,id:crypto.randomUUID()};
    setBusy(true);setError('');
    try {await merchantWorkflows.createDraft({...payload,id:request.current.id});request.current=undefined;form.resetFields();await load();}
    catch(reason){setError((reason as Error).message);}
    finally{setBusy(false);}
  }
  async function submit(values:Details) {
    if(!editing)return;
    setBusy(true);setError('');
    try {await merchantWorkflows.submitDraft(editing.id,values);setEditing(undefined);onSubmitted(editing.tripId);await load();}
    catch(reason){setError((reason as Error).message);}
    finally{setBusy(false);}
  }
  const activeTrips=trips.filter(trip=>trip.status==='PUBLISHED'&&trip.deliveryDate>=new Date().toLocaleDateString('sv-SE'));
  const profile=(draft:MerchantOrderDraft)=>profiles.find(value=>value.id===draft.profileId);
  const profileLabel=(person:MerchantProfile)=>`${person.alias} · ${t('customers.profile_number',{id:person.profileNumber})}`;
  const customerName=(draft:MerchantOrderDraft)=>{
    const person=profile(draft);
    return person?profileLabel(person):accounts.find(value=>value.customerId===draft.accountId)?.name??'';
  };
  return <Card style={{marginBlock:24}} bordered={false} title={t('workflow.drafts')}>
    <div className="md-bar md-entry">
      <Button type="primary" onClick={()=>setMulti('new')}>{l.start}</Button>
      <Button onClick={()=>setMulti('browse')}>{l.list}</Button>
    </div>
    {multi && <MultiDraftEditor amended={onSubmitted} profiles={profiles} trips={trips} browse={multi==='browse'} close={()=>setMulti(undefined)}
      profileId={customer?.startsWith('profile:')?customer.slice(8):profiles.find(p=>customer==='account:'+p.accountId)?.id}
      tripId={form.getFieldValue('tripId')??(selectedTripId && selectedTripId>0?selectedTripId:null)}/>}
    <h3>{l.legacy}</h3>
    {error&&!editing&&<Alert type="error" message={t(error)}/>}
    <Form form={form} layout="vertical" disabled={busy} onFinish={create}>
      <Form.Item name="tripId" label={t('orders.trip.select.label')} rules={[{required:true}]}>
        <Select options={activeTrips.map(trip=>({value:trip.id,label:`${trip.deliveryArea} · ${trip.deliveryDate}`}))}/>
      </Form.Item>
      <Form.Item name="customer" label={t('customers.customer')} rules={[{required:true}]}>
        <Select className="draft-customer" popupClassName="customer-options" virtual={false} options={[
          ...accounts.map(account=>({value:`account:${account.customerId}`,label:`${account.name} · ${t('customers.number',{id:account.customerId})}`})),
          ...profiles.map(person=>({value:`profile:${person.id}`,label:profileLabel(person)})),
          {value:'new',label:t('workflow.new_customer')}
        ]}/>
      </Form.Item>
      {customer==='new'&&<Form.Item name="alias" label={t('customers.name')} rules={[{required:true,whitespace:true}]}>
        <Input maxLength={120}/>
      </Form.Item>}
      <Button type="primary" htmlType="submit" loading={busy} style={{minHeight:44}}>{t('workflow.save_draft')}</Button>
    </Form>
    <ul>{drafts.filter(draft=>!draft.orderId).map(draft=><li key={draft.id}>
      <Space wrap>
        <span>{customerName(draft)} · {trips.find(trip=>trip.id===draft.tripId)?.deliveryArea} · {draft.id.slice(0,8)}</span>
        {!draft.bookable?<Tag>{t('workflow.trip_unavailable')}</Tag>:
          <Button style={{minHeight:44}} disabled={busy} onClick={()=>{setError('');setEditing(draft);}}>
            {t('workflow.details')}
          </Button>}
      </Space>
    </li>)}</ul>
    {editing&&<Modal open title={t('workflow.details')} footer={null} onCancel={()=>{setError('');setEditing(undefined);}}>
      {error&&<Alert type="error" message={t(error)}/>}
      <Form form={details} preserve={false} layout="vertical" onFinish={submit} disabled={busy}>
        <Form.Item name="productId" label={t('orders.form.item_name.label')} rules={[{required:true}]}>
          <MerchantProductField tripId={editing.tripId} quantity={count}/>
        </Form.Item>
        <Form.Item name="quantity" label={t('orders.form.quantity.label')} rules={[{required:true}]}>
          <InputNumber min={1} max={99} precision={0}/>
        </Form.Item>
        <Form.Item name="unitPrice" label={t('orders.form.unit_price.label')} rules={[{required:true}]}>
          <InputNumber min={0} precision={2}/>
        </Form.Item>
        <Button type="primary" htmlType="submit" loading={busy} style={{minHeight:44}}>{t('orders.form.submit')}</Button>
      </Form>
    </Modal>}
  </Card>;
}
