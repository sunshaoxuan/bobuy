import { expect, it } from 'vitest';
import { orderLabel, productSummary } from './displayLabels';

it('uses catalog numbers and preserves user text even when it resembles a generated key', () => {
  const line = {skuId:'prd-172', itemName:'prd-172', itemNumber:'00882'};
  expect(productSummary(line)).toBe('00882');
  expect(orderLabel({merchantCustomerAlias:'draft-Teacher',lines:[line]},1,'Order')).toBe('draft-Teacher · 00882 · 2');
});
