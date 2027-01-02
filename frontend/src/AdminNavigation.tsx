import {useId, useLayoutEffect, useRef, useState} from 'react';
import {Link} from 'react-router-dom';
import {AppstoreOutlined, CalendarOutlined, DownOutlined, SettingOutlined, ShopOutlined, TagsOutlined, TeamOutlined, DatabaseOutlined} from '@ant-design/icons';
import {useI18n} from './i18n';
import {adminNavLabels} from './adminNavLabels';
import './adminNavigation.css';

const sections = [
  ['operations', CalendarOutlined], ['customers', TeamOutlined], ['catalog', TagsOutlined],
  ['store', ShopOutlined], ['basic', DatabaseOutlined], ['platform', SettingOutlined]
] as const;

type Section = typeof sections[number][0];
type Page = readonly [string, string, unknown, Section | 'home'];

export default function AdminNavigation({pages, current, onNavigate, label}:{
  pages:readonly Page[];
  current:string;
  onNavigate:()=>void;
  label:string;
}) {
  const {locale,t}=useI18n();
  const names=adminNavLabels[locale];
  const id=useId();
  const nav=useRef<HTMLElement>(null);
  const home=pages.find(page=>page[3]==='home');
  const active=pages.find(([path])=>current==='/admin/'+path)?.[3];
  const [expanded,setExpanded]=useState(active);

  // Only scroll the menu. Opening a group must not move the form behind it.
  useLayoutEffect(()=>{
    const el=nav.current;
    if (!el) return;
    const reveal=()=>{
      const panel=el.querySelector<HTMLElement>('[data-open="true"]');
      const item=panel?.querySelector<HTMLElement>('[aria-current="page"]') ?? panel?.querySelector('button');
      if (!panel || !item || !el.clientHeight) return;
      const target=(panel.offsetHeight<=el.clientHeight ? panel : item).getBoundingClientRect();
      const box=el.getBoundingClientRect();
      if (target.top<box.top) el.scrollTop+=target.top-box.top;
      else if (target.bottom>box.bottom) el.scrollTop+=target.bottom-box.bottom;
    };
    reveal();
    if (typeof ResizeObserver==='undefined') return;
    const observer=new ResizeObserver(reveal);
    observer.observe(el);
    return ()=>observer.disconnect();
  },[expanded,locale]);

  const link=([path,key,,section]:Page)=>{
    const to='/admin/'+path;
    return <Link key={path} className="admin-nav-row" to={to} onClick={onNavigate}
      aria-current={current===to?'page':undefined}>
      {section==='home' && <AppstoreOutlined aria-hidden/>}
      <span>{t(key)}</span>
    </Link>;
  };
  return <nav ref={nav} className="admin-nav" aria-label={label}>
    {home && link(home)}
    {sections.map(([section,Icon])=>{
      const children=pages.filter(page=>page[3]===section);
      if (!children.length) return null;
      const open=expanded===section;
      const panelId=id+section;
      return <div key={section} data-open={open} data-current={active===section}>
        <button type="button" className="admin-nav-row" aria-expanded={open} aria-controls={panelId}
          onClick={()=>setExpanded(open?undefined:section)}>
          <Icon aria-hidden/>
          <span>{section==='basic'?t('nav.basic_data'):names[section]}</span>
          <DownOutlined className="admin-nav-chevron" aria-hidden/>
        </button>
        <div className="admin-nav-links" id={panelId} hidden={!open}>{children.map(link)}</div>
      </div>;
    })}
  </nav>;
}
