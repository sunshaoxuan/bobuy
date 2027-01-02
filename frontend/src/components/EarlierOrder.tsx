import {Button,Modal} from 'antd';
import {useRef,useState} from 'react';
import {submitEarlier,type EarlierDraft} from './earlierDraftApi';
import {useI18n} from '../i18n';
import {choiceName} from './choiceName';
import type {ProductChoice} from './merchantProductLookup';
import {type Content} from './multiDraftApi';
import {multiLabels} from './multiDraftLabels';
import {submissionLabels} from './submissionLabels';

type Props={
  owner:string|null;draft:EarlierDraft;
  content:Content;catalog:Record<string,ProductChoice>;disabled:boolean;reviewing:boolean;
  review:(open:boolean)=>void;complete:()=>void;
};

export default function EarlierOrder({owner,draft,content,catalog,disabled,reviewing,review,complete}:Props){
  const {locale,t}=useI18n();
  const l=multiLabels[locale],s=submissionLabels[locale];
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState('');
  const [pending,setPending]=useState(false);
  const [blocked,setBlocked]=useState(false);
  const flight=useRef(false);
  async function send(){
    if(flight.current||blocked||disabled)return;
    flight.current=true;setBusy(true);setError('');
    try{
      await submitEarlier(owner,draft,pending);
      complete();
    }catch(e){
      const state=(e as {state?:string}).state;
      const stop=state==='forbidden'||state==='conflict';
      const uncertain=!stop&&state!=='unsaved';
      setBlocked(stop);setPending(uncertain);
      setError(state==='conflict'?l.conflict:state==='forbidden'?t('operation.forbidden'):uncertain?s.pending:s.failed);
    }finally{flight.current=false;setBusy(false);}
  }
  return <>
    <Button type="primary" disabled={disabled||blocked} onClick={()=>review(true)}>{s.review}</Button>
    <Modal rootClassName="md-submit" title={s.review} open={reviewing} footer={null} closable={false} keyboard={false} maskClosable={false}>
      <div className="md-stack">
        {content.lines.map((row,i)=><div key={row.draftLineId}>{i+1}. {choiceName(catalog[row.productId!],locale)||t('purchase.unnamed')} · {row.spec} × {row.quantity} {row.unit} · {content.currency} {row.unitPrice}</div>)}
        {error && <span role="alert">{error}</span>}
        <div className="md-bar">
          {!pending && <Button disabled={busy} onClick={()=>review(false)}>{t('common.cancel')}</Button>}
          {!blocked && <Button type="primary" loading={busy} onClick={()=>void send()}>{pending?s.retry:s.submit}</Button>}
        </div>
      </div>
    </Modal>
  </>;
}
