import {Button, Checkbox, InputNumber, Select, Space} from 'antd';
import {useState} from 'react';
import {useI18n} from '../i18n';

export type ReassignLine = {id:number;itemName?:string;quantity:number;unitPrice:number};
export type ReassignOrder = {id:number;businessId:string;bound?:boolean;lines:ReassignLine[]};

export default function OrderReassignmentForm({order,trips,busy,onSubmit}:{
  order:ReassignOrder;
  trips:{id:number;label:string}[];
  busy:boolean;
  onSubmit:(input:{targetTripId:number|null;lines?:{lineId:number;quantity:number}[];confirmBound:boolean})=>Promise<void>;
}) {
  const {t}=useI18n();
  const [target,setTarget]=useState<number|'none'>();
  const [split,setSplit]=useState(false);
  const [quantities,setQuantities]=useState<Record<number,number>>({});
  const [confirmBound,setConfirmBound]=useState(false);
  const chosen=quantities && Object.entries(quantities).filter(([,quantity])=>quantity>0).map(([lineId,quantity])=>({lineId:Number(lineId),quantity}));
  const ready=target!==undefined && (!split || chosen.length>0) && (!split || !order.bound || confirmBound);
  return <Space direction="vertical" style={{display:'flex'}} size="small">
    <Select aria-label={t('orders.reassign_target')} placeholder={t('orders.reassign_target')} value={target}
      style={{minWidth:180,minHeight:44}} disabled={busy}
      onChange={value=>setTarget(value)}
      options={[{value:'none' as const,label:t('orders.no_trip')},...trips.map(trip=>({value:trip.id,label:trip.label}))]}/>
    <Checkbox checked={split} disabled={busy} onChange={event=>setSplit(event.target.checked)} style={{minHeight:44,display:'inline-flex',alignItems:'center'}}>
      {t('orders.split')}
    </Checkbox>
    {split&&order.lines.map((line,i)=><label key={line.id} style={{display:'flex',gap:8,alignItems:'center',minHeight:44}}>
      <span>{line.itemName} · {line.unitPrice}</span>
      <InputNumber aria-label={`${t('orders.split_quantity')} ${line.itemName || i+1}`} min={0} max={line.quantity} value={quantities[line.id]??0}
        onChange={value=>setQuantities(previous=>({...previous,[line.id]:Number(value??0)}))}/>
    </label>)}
    {split&&order.bound&&<Checkbox checked={confirmBound} disabled={busy} onChange={event=>setConfirmBound(event.target.checked)} style={{minHeight:44,display:'inline-flex',alignItems:'center'}}>
      {t('orders.confirm_bound')}
    </Checkbox>}
    <Button type="primary" style={{minHeight:44}} disabled={!ready||busy} loading={busy}
      onClick={()=>void onSubmit({targetTripId:target==='none'?null:target??null,lines:split?chosen:undefined,confirmBound})}>
      {t('orders.reassign')}
    </Button>
  </Space>;
}
