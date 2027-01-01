import { Grid } from 'antd';
import { Link, useSearchParams } from 'react-router-dom';
import type { Trip } from '../api';
import { useI18n } from '../i18n';
import './mobile-work-nav.css';

const labels = {
  'zh-CN': ['作业', '录单', '采购', '拣货', '交付'],
  'zh-TW': ['作業', '錄單', '採購', '揀貨', '交付'],
  'en-US': ['Work', 'Entry', 'Buy', 'Pick', 'Ship'],
  'ja-JP': ['作業', '受注', '仕入', '品出し', '配送']
};
const steps = ['work', 'entry', 'buy', 'pick', 'ship'] as const;
export type Step = typeof steps[number];

export function editableTrip(trip: Trip) {
  return !trip.settlementFrozen && ['PUBLISHED', 'IN_PROGRESS'].includes(trip.status);
}

export function workTarget(params: URLSearchParams, step: Step, trip?: Trip) {
  const query = new URLSearchParams(params);
  for (const key of ['trip', 'view', 'section', 'nextStep']) query.delete(key);
  const to = (path: string) => ({ pathname: '/admin/' + path, search: query.toString() });
  if (!trip) {
    if (step === 'work') return to('trips');
    query.set('view', 'trips');
    query.set('nextStep', step);
    return to('procurement');
  }
  if (!editableTrip(trip) || step === 'work' || step === 'ship') {
    const sections = { work: 'orders', entry: 'orders', buy: 'deficit', pick: 'picking', ship: 'delivery' };
    query.set('section', sections[step]);
    return to('trips/' + trip.id);
  }
  query.set('trip', String(trip.id));
  if (step === 'pick') return to('picking');
  query.set('view', step === 'buy' ? 'items' : 'people');
  return to('procurement');
}

export function requestedStep(params: URLSearchParams) {
  return steps.find(step => step === params.get('nextStep')) ?? 'work';
}

export default function MobileWorkNav({ trip, active }: { trip?: Trip; active: Step }) {
  const { locale, t } = useI18n();
  const [params] = useSearchParams();
  const screens = Grid.useBreakpoint();
  if (screens.md !== false) return null;
  return <div className="work-dock">
    <nav aria-label={t('admin.workspace')}>
      {steps.map((step, i) => <Link key={step}
        to={workTarget(params, step, step === 'work' && trip && !editableTrip(trip) ? undefined : trip)}
        aria-current={active === step ? 'page' : undefined}
        onClick={() => window.scrollTo(0, 0)}>{labels[locale][i]}</Link>)}
    </nav>
  </div>;
}
