const statuses = {
  trip: ['PUBLISHED', 'IN_PROGRESS', 'COMPLETED', 'SETTLED', 'CANCELLED'],
  order: ['NEW', 'CONFIRMED', 'PURCHASED', 'DELIVERED', 'SETTLED', 'CANCELLED']
};

export function homeStatus(kind: keyof typeof statuses, value: string) {
  return statuses[kind].includes(value) ? `enum.${kind}_status.${value}` : 'common.unknown';
}
