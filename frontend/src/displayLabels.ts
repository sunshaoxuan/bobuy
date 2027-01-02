// Only accept descriptive fields. Internal references stay in keys and action payloads.
type ProductSummary = {
  skuId?: string;
  itemName?: string | null;
  itemNumber?: string | null;
  name?: string | null;
};

// Some legacy snapshots use the product key as the name when translations are missing.
export function productSummary(line?: ProductSummary, localized?: string) {
  const name = localized || line?.itemName?.trim() || line?.name?.trim();
  return name && name !== line?.skuId ? name : line?.itemNumber || '';
}

type Summary = {
  merchantCustomerAlias?: string | null;
  customerName?: string | null;
  lines?: readonly ProductSummary[] | null;
};

export function orderLabel(order: Summary | undefined, index: number, fallback: string) {
  const customer = order?.merchantCustomerAlias?.trim() || order?.customerName?.trim();
  const product = order?.lines?.find(line => productSummary(line));
  const summary = [customer, productSummary(product)].filter(Boolean).join(' · ');
  return (summary || fallback) + ' · ' + (index + 1);
}

export function formatAuditPayload(raw?: string | null): string {
  try {
    const parsed = JSON.parse(raw ?? '') as Record<string, unknown>;
    return Object.entries(parsed)
      .filter(([key,value]) => (
        ['quantity','unitPrice','amount','purchasedQuantity','checked','totalAmount'].includes(key)
        && (typeof value === 'number' || typeof value === 'boolean')
      ) || (['status','processingStatus','paymentMethod'].includes(key) && typeof value === 'string'
        && /^[A-Z_]+$/.test(value)))
      .map(([key, value]) => `${key}:${String(value)}`)
      .join(', ') || '—';
  } catch {
    return '—';
  }
}
