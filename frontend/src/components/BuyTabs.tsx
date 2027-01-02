import {Link, useLocation} from 'react-router-dom';
import {useI18n} from '../i18n';
import {buyTabs, groups, type Task} from './buyTabLabels';
import './buyTabs.css';

export default function BuyTabs({task}:{task:Task}) {
  const {locale}=useI18n();
  const text=buyTabs[locale];
  const {search,hash,state}=useLocation();
  const [group,steps]=groups.find(([,items])=>items.some(item=>item===task))!;
  function target(next:Task) {
    const query=new URLSearchParams(search);
    query.set('section',next);
    return {search:query.toString(),hash};
  }
  return <div className="buy-tabs">
    <nav aria-label={text.tasks}>
      {groups.map(([key,items])=><Link key={key} state={state} data-task={key}
        aria-current={group===key?'page':undefined} to={target(group===key?task:items[0])}>{text[key]}</Link>)}
    </nav>
    {steps.length>1&&<nav aria-label={text.steps}>
      {steps.map(step=><Link key={step} state={state} data-task={step}
        aria-current={task===step?'page':undefined} to={target(step)}>{text[step]}</Link>)}
    </nav>}
  </div>;
}
