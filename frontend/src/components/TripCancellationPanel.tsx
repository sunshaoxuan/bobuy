import { homeStatus } from '../homeStatus';
import { orderLabel } from '../displayLabels';
import {Alert, Button, Form, Input, Modal, Select, Space, Spin, Tag} from 'antd';
import {useEffect,useState} from 'react';
import {merchantWorkflows,type MerchantTripImpact,type Trip} from '../api';
import {useI18n} from '../i18n';
import OrderReassignmentForm from './OrderReassignmentForm';

export default function TripCancellationPanel({trip,trips,onDismiss,onChanged}:{
  trip:Trip;trips:Trip[];onDismiss:()=>void;onChanged:()=>void;
}) {
  const {t,locale}=useI18n();
  const [impact,setImpact]=useState<MerchantTripImpact>();
  const [error,setError]=useState('');
  const [busy,setBusy]=useState(false);
  useEffect(()=>{
    let live=true;
    merchantWorkflows.tripImpact(trip.id).then(value=>{if(live)setImpact(value);})
      .catch(reason=>{if(live)setError(reason.message);});
    return ()=>{live=false;};
  },[trip.id]);
  async function write(operation:()=>Promise<MerchantTripImpact>) {
    setBusy(true);setError('');
    try {setImpact(await operation());onChanged();}
    catch(reason) {setError((reason as Error).message);}
    finally {setBusy(false);}
  }
  const cancelled=impact?.status==='CANCELLED';
  const cancelledAt = impact?.cancelledAt ? Date.parse(impact.cancelledAt) : NaN;
  const counts=new Map<string,number>();
  impact?.orders.forEach(order=>counts.set(order.status,(counts.get(order.status)??0)+1));
  const today=new Date().toISOString().slice(0,10);
  const candidates=trips.filter(other=>other.id!==trip.id&&other.status==='PUBLISHED'&&other.deliveryDate>=today)
    .map(other=>({id:other.id,label:`${other.deliveryArea} · ${other.deliveryDate}`}));
  return <Modal open wrapClassName="trip-confirm trip-risk" title={t(cancelled?'workflow.cancellation_record':'workflow.cancel_trip')} footer={null} onCancel={()=>{if(!busy)onDismiss();}} width={680}>
    {error&&<Alert type="error" message={t(error)}/>}
    {!impact&&!error&&<Spin/>}
    {impact&&<Space direction="vertical" style={{display:'flex'}} size="middle">
      <div>{trip.deliveryArea} · {trip.deliveryDate}</div>
      <div>{t('workflow.affected_orders')} <strong>{impact.orders.length}</strong></div>
      <Space wrap>{[...counts].map(([status,count])=><Tag key={status}>{t(homeStatus('order',status))} · {count}</Tag>)}</Space>
      {cancelled&&<div>
        {impact.reason && <div>{t('workflow.reason')} · {impact.reason}</div>}
        {Number.isFinite(cancelledAt) && <time dateTime={impact.cancelledAt}>{new Date(cancelledAt).toLocaleString(locale)}</time>}
      </div>}
      {impact.orders.length>0&&<details open={cancelled}><summary>{t('workflow.affected_orders')}</summary>
        <ul>{impact.orders.map((order,i)=><li key={order.id}>
          <Space wrap>
            <strong>{orderLabel(order,i,t('support.order'))}</strong>
            <span>{t(homeStatus('order',order.status))}</span>
            {order.held&&<Tag color="orange">{t('workflow.held')}</Tag>}
            {order.held&&<OrderReassignmentForm order={{id:order.id,businessId:order.businessId,bound:order.bound,lines:(order.lines??[]).map(line=>({id:line.id,itemName:line.name,quantity:line.quantity,unitPrice:line.unitPrice}))}}
              trips={candidates} busy={busy} onSubmit={input=>write(()=>merchantWorkflows.reassignOrder(order.id,input).then(()=>merchantWorkflows.tripImpact(trip.id)))}/>}
            {order.held&&order.cancellable&&<Button danger style={{minHeight:44}} disabled={busy}
              onClick={()=>void write(()=>merchantWorkflows.resolveOrder(trip.id,order.id))}>{t('workflow.cancel_order')}</Button>}
          </Space>
        </li>)}</ul>
      </details>}
      {['PUBLISHED','IN_PROGRESS'].includes(impact.status)&&<Form layout="vertical" onFinish={(values:{reason:string;action?:'HOLD'|'CANCEL_ELIGIBLE'})=>
        void write(()=>merchantWorkflows.cancelTrip(trip.id,values))}>
        <Form.Item label={t('workflow.reason')} name="reason" rules={[{required:true,whitespace:true,message:t('workflow.reason')}]}>
          <Input.TextArea maxLength={500}/>
        </Form.Item>
        {impact.orders.some(order=>order.status!=='SETTLED'&&order.status!=='CANCELLED')&&
          <Form.Item label={t('workflow.order_action')} name="action" rules={[{required:true,message:t('workflow.order_action')}]}>
            <Select options={[{value:'HOLD',label:t('workflow.hold')},{value:'CANCEL_ELIGIBLE',label:t('workflow.cancel_eligible')}]}/>
          </Form.Item>}
        <Button type="primary" danger htmlType="submit" loading={busy} style={{minHeight:44}}>{t('workflow.cancel_trip')}</Button>
      </Form>}
    </Space>}
  </Modal>;
}
