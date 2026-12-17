import { OrderEligibilityResult, SymbolFilter } from '../types/trading';

export function checkMinimumOrderEligibility(params: {
  symbol: string;
  price: number;
  availableBalance: number;
  leverage: number;
  filter?: SymbolFilter;
  maxAllocationPct?: number;
}): OrderEligibilityResult {
  const { symbol, price, availableBalance, leverage, filter, maxAllocationPct = 35 } = params;
  const reasons: string[] = [];
  const lev = Math.max(1, leverage);
  const stepSize = filter?.stepSize ?? 0.001;
  const minQty = filter?.minQty ?? 0.001;
  const minNotionalExchange = filter?.minNotional ?? 5;
  // Binance USD-M effective safe notional floor
  const minNotionalRequired = Math.max(5.5, minNotionalExchange);

  if (price <= 0) {
    reasons.push('Waiting for valid mark price.');
    return {
      eligible: false,
      symbol,
      availableBalance,
      minNotionalRequired,
      minMarginRequired: minNotionalRequired / lev,
      suggestedQuantity: 0,
      suggestedNotional: 0,
      leverageUsed: lev,
      reasons,
    };
  }

  const minQtyByNotional = Math.ceil(minNotionalRequired / price / stepSize) * stepSize;
  const effectiveMinQty = Math.max(minQty, minQtyByNotional);
  const effectiveMinNotional = effectiveMinQty * price;
  const minMarginRequired = effectiveMinNotional / lev;

  if (availableBalance < minMarginRequired) {
    reasons.push(
      `Available margin ($${availableBalance.toFixed(2)}) is below minimum margin required ($${minMarginRequired.toFixed(2)}) for ${symbol}.`
    );
  }

  const targetMargin = availableBalance * (Math.min(100, Math.max(5, maxAllocationPct)) / 100);
  const targetNotional = Math.max(effectiveMinNotional, targetMargin * lev);
  const maxAllowedNotional = availableBalance * lev * 0.95;
  const finalNotional = Math.min(targetNotional, maxAllowedNotional);
  const rawQty = finalNotional / price;
  const quantizedQty = Math.max(effectiveMinQty, Math.floor(rawQty / stepSize) * stepSize);
  const suggestedNotional = quantizedQty * price;

  if (suggestedNotional < minNotionalRequired || quantizedQty * price / lev > availableBalance) {
    if (reasons.length === 0) {
      reasons.push(`Balance cannot cover Binance USD-M minimum notional ($${minNotionalRequired.toFixed(2)}).`);
    }
  }

  return {
    eligible: reasons.length === 0,
    symbol,
    availableBalance,
    minNotionalRequired,
    minMarginRequired,
    suggestedQuantity: Number(quantizedQty.toFixed(6)),
    suggestedNotional: Number(suggestedNotional.toFixed(2)),
    leverageUsed: lev,
    reasons,
  };
}
