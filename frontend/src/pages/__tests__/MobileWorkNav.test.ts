import { expect, it } from 'vitest';
import { workTarget, requestedStep } from '../MobileWorkNav';

const trip = {id: 88, agentId: 2, deliveryArea: 'Kita', deliveryDate: '2027-01-03',
  executionDate: '2027-01-02', status: 'PUBLISHED'};
const search = new URLSearchParams('page=3&size=20&source=desk&trip=77&view=clients&section=ledger');

it('carries filters across work steps and replaces obsolete scope', () => {
  const list = workTarget(search, 'pick');
  const params = new URLSearchParams(list.search);
  expect(requestedStep(params)).toBe('pick');
  expect(workTarget(params, 'pick', trip)).toEqual({ pathname:'/admin/picking', search:'page=3&size=20&source=desk&trip=88' });
  expect(workTarget(search, 'entry', trip).search).toBe('page=3&size=20&source=desk&trip=88&view=people');
  expect(workTarget(search, 'buy', trip).search).toContain('trip=88&view=items');
  expect(workTarget(search, 'ship', trip)).toEqual({pathname:'/admin/trips/88',search:'page=3&size=20&source=desk&section=delivery'});
});

it.each([{status:'CANCELLED'}, {status:'COMPLETED'}, {settlementFrozen:true}])('keeps ended or frozen trips in detail %o', state => {
  for (const step of ['entry', 'buy', 'pick', 'ship'] as const) {
    expect(workTarget(search, step, {...trip,...state}).pathname).toBe('/admin/trips/88');
  }
});
