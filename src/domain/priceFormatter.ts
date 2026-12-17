export function formatPrice(price: number | undefined | null): string {
  if (price === undefined || price === null || !Number.isFinite(price)) return '0.00';
  const abs = Math.abs(price);
  if (abs === 0) return '0.00';
  if (abs >= 10000) return price.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  if (abs >= 100) return price.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  if (abs >= 1) return price.toLocaleString('en-US', { minimumFractionDigits: 3, maximumFractionDigits: 4 });
  if (abs >= 0.01) return price.toFixed(4);
  if (abs >= 0.0001) return price.toFixed(6);
  return price.toFixed(8);
}

export function formatRawPrice(price: number): string {
  if (!Number.isFinite(price) || price === 0) return '0.00';
  const abs = Math.abs(price);
  if (abs >= 100) return price.toFixed(2);
  if (abs >= 1) return price.toFixed(4);
  if (abs >= 0.01) return price.toFixed(5);
  return price.toFixed(6);
}

export function formatCurrency(amount: number, currency: 'USDT' | 'USD' = 'USDT', compact = false): string {
  if (!Number.isFinite(amount)) return currency === 'USD' ? '$0.00' : '0.00 USDT';
  const sign = amount < 0 ? '-' : '';
  const abs = Math.abs(amount);
  let numStr: string;
  if (compact && abs >= 1_000_000_000) {
    numStr = `${(abs / 1_000_000_000).toFixed(2)}B`;
  } else if (compact && abs >= 1_000_000) {
    numStr = `${(abs / 1_000_000).toFixed(2)}M`;
  } else if (compact && abs >= 100_000) {
    numStr = `${(abs / 1_000).toFixed(1)}K`;
  } else {
    numStr = abs.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  }
  return currency === 'USD' ? `${sign}$${numStr}` : `${sign}${numStr} USDT`;
}

export function formatPct(pct: number, includePlus = true): string {
  if (!Number.isFinite(pct)) return '0.00%';
  const prefix = includePlus && pct > 0 ? '+' : '';
  return `${prefix}${pct.toFixed(2)}%`;
}

export function formatVolume(quoteVolume: number): string {
  if (!Number.isFinite(quoteVolume)) return '$0';
  if (quoteVolume >= 1_000_000_000) return `$${(quoteVolume / 1_000_000_000).toFixed(2)}B`;
  if (quoteVolume >= 1_000_000) return `$${(quoteVolume / 1_000_000).toFixed(2)}M`;
  if (quoteVolume >= 1_000) return `$${(quoteVolume / 1_000).toFixed(1)}K`;
  return `$${quoteVolume.toFixed(0)}`;
}

export function formatQty(qty: number): string {
  if (!Number.isFinite(qty)) return '0';
  if (qty >= 1000) return qty.toFixed(1);
  if (qty >= 10) return qty.toFixed(2);
  if (qty >= 1) return qty.toFixed(3);
  return qty.toFixed(4);
}

export function formatTimeShort(ts: number): string {
  return new Date(ts).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });
}

export function formatDateTime(ts: number): string {
  return new Date(ts).toLocaleString([], {
    month: 'short',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  });
}
