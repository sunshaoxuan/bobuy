import {Badge} from 'antd';
import {MailOutlined} from '@ant-design/icons';
import {useEffect,useState} from 'react';
import {Link} from 'react-router-dom';
import {supportApi} from '../api';

export default function SupportUnreadBadge({label}:{label:string}){
 const [count,setCount]=useState(0);
 useEffect(()=>{
  let active=true;
  const refresh=()=>supportApi.mine().then(value=>{if(active)setCount(value.buyerUnread);}).catch(()=>undefined);
  const visible=()=>{if(document.visibilityState==='visible')void refresh();};
  void refresh();
  const timer=window.setInterval(visible,30000);
  window.addEventListener('focus',visible);
  document.addEventListener('visibilitychange',visible);
  return()=>{active=false;clearInterval(timer);window.removeEventListener('focus',visible);document.removeEventListener('visibilitychange',visible);};
 },[]);
 return <Badge count={count} size="small" className="support-unread-badge"><Link className="support-header-link" to="/support" aria-label={label}><MailOutlined/></Link></Badge>;
}
