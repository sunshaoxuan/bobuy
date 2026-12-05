import {Alert, Button, Form, Input, Modal, Select, Space, Spin, Tag} from 'antd';
import {useEffect,useState} from 'react';
import {merchantWorkflows,type MerchantTripImpact,type Trip} from '../api';
import {useI18n} from '../i18n';

export default function TripCancellationPanel({trip,trips,onDismiss,onChanged}:{
  trip:Trip;trips:Trip[];onDismiss:()=>void;onChanged:()=>void;
}) {
  const {t}=useI18n();
  const [impact,setImpact]=useState<MerchantTripImpact>();
  const [error,setError]=useState('');
  const [busy,setBusy]=useState(false);
  const [targets,setTargets]=useState<Record<number,number>>({});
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
  const counts=new Map<string,number>();
  impact?.orders.forEach(order=>counts.set(order.status,(counts.get(order.status)??0)+1));
  const candidates=trips.filter(other=>other.id!==trip.id&&other.status==='PUBLISHED');
  return <Modal open title={t(cancelled?'workflow.cancellation_record':'workflow.cancel_trip')} footer={null} onCancel={onDismiss} width={680}>
    {error&&<Alert type="error" message={t(error)}/>}
    {!impact&&!error&&<Spin/>}
    {impact&&<Space direction="vertical" style={{display:'flex'}} size="middle">
      <div>{trip.deliveryArea} · {trip.deliveryDate}</div>
      <div>{t('workflow.affected_orders')} <strong>{impact.orders.length}</strong></div>
      <Space wrap>{[...counts].map(([status,count])=><Tag key={status}>{t(`enum.order_status.${status}`)} · {count}</Tag>)}</Space>
      {cancelled&&<div>{impact.reason} · {impact.cancelledAt} · {impact.cancelledBy}</div>}
      {impact.orders.length>0&&<details open={cancelled}><summary>{t('workflow.affected_orders')}</summary>
        <ul>{impact.orders.map(order=><li key={order.id}>
          <Space wrap>
            <strong>{order.businessId}</strong>
            <span>{t(`enum.order_status.${order.status}`)}</span>
            {order.held&&<Tag color="orange">{t('workflow.held')}</Tag>}
            {order.held&&<Select aria-label={t('workflow.target_trip')} style={{minWidth:160}}
              placeholder={t('workflow.target_trip')} value={targets[order.id]}
              onChange={id=>setTargets(previous=>({...previous,[order.id]:id}))}
              options={candidates.map(candidate=>({value:candidate.id,label:`${candidate.deliveryArea} · ${candidate.deliveryDate}`}))}/>}
            {order.held&&<Button style={{minHeight:44}} disabled={busy||!targets[order.id]}
              onClick={()=>void write(()=>merchantWorkflows.resolveOrder(trip.id,order.id,targets[order.id]))}>{t('workflow.resume')}</Button>}
            {order.held&&order.cancellable&&<Button danger style={{minHeight:44}} disabled={busy}
              onClick={()=>void write(()=>merchantWorkflows.resolveOrder(trip.id,order.id))}>{t('workflow.cancel_order')}</Button>}
          </Space>
        </li>)}</ul>
      </details>}
      {!cancelled&&<Form layout="vertical" onFinish={(values:{reason:string;action?:'HOLD'|'CANCEL_ELIGIBLE'})=>
        void write(()=>merchantWorkflows.cancelTrip(trip.id,values))}>
        <Form.Item label={t('workflow.reason')} name="reason" rules={[{required:true,whitespace:true}]}>
          <Input.TextArea maxLength={500}/>
        </Form.Item>
        {impact.orders.some(order=>order.status!=='SETTLED'&&order.status!=='CANCELLED')&&
          <Form.Item label={t('workflow.order_action')} name="action" rules={[{required:true}]}>
            <Select options={[{value:'HOLD',label:t('workflow.hold')},{value:'CANCEL_ELIGIBLE',label:t('workflow.cancel_eligible')}]}/>
          </Form.Item>}
        <Button type="primary" danger htmlType="submit" loading={busy} style={{minHeight:44}}>{t('workflow.cancel_trip')}</Button>
      </Form>}
    </Space>}
  </Modal>;
}
