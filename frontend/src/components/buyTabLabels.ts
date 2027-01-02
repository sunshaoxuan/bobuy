import type { Locale } from '../i18n';

export const groups = [
  ['overview', ['overview']],
  ['buy', ['deficit', 'receipts', 'reconcile']],
  ['dispatch', ['picking', 'delivery', 'logistics']],
  ['accounts', ['ledger', 'expenses', 'shares', 'settlement']],
  ['history', ['history']]
] as const;

export type Task = typeof groups[number][1][number];
type Key = Task | typeof groups[number][0] | 'tasks' | 'steps';

export function currentTask(value: string | null): Task {
  for (const [, tasks] of groups) {
    for (const task of tasks) if (value === task) return task;
  }
  return 'overview';
}

export const buyTabs: Record<Locale,Record<Key,string>> = {
  'zh-CN': {
    tasks:'采买作业', steps:'作业分区', overview:'概览', buy:'采买', dispatch:'交付', accounts:'账务', history:'记录',
    deficit:'待购清单', receipts:'小票核销', reconcile:'对账调配', picking:'拣货', delivery:'配送准备', logistics:'物流跟踪',
    ledger:'客户账款', expenses:'支出', shares:'分成', settlement:'结算'
  },
  'zh-TW': {
    tasks:'採買作業', steps:'作業分區', overview:'概覽', buy:'採買', dispatch:'交付', accounts:'帳務', history:'紀錄',
    deficit:'待購清單', receipts:'收據核銷', reconcile:'對帳調配', picking:'揀貨', delivery:'配送準備', logistics:'物流追蹤',
    ledger:'客戶帳款', expenses:'支出', shares:'分潤', settlement:'結算'
  },
  'ja-JP': {
    tasks:'仕入作業', steps:'作業内容', overview:'概要', buy:'仕入', dispatch:'配送', accounts:'会計', history:'履歴',
    deficit:'仕入リスト', receipts:'レシート', reconcile:'照合・振替', picking:'品出し', delivery:'配送準備', logistics:'追跡',
    ledger:'顧客台帳', expenses:'経費', shares:'配分', settlement:'精算'
  },
  'en-US': {
    tasks:'Procurement tasks', steps:'Task options', overview:'Overview', buy:'Buy', dispatch:'Ship', accounts:'Finance', history:'History',
    deficit:'Shopping list', receipts:'Receipts', reconcile:'Reconcile', picking:'Pick', delivery:'Prepare delivery', logistics:'Tracking',
    ledger:'Ledger', expenses:'Expenses', shares:'Shares', settlement:'Settle'
  }
};
