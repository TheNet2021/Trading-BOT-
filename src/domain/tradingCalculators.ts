export interface PositionSizeResult {
  riskAmountUsdt: number;
  stopDistancePct: number;
  positionNotionalUsdt: number;
  quantity: number;
  requiredMarginUsdt: number;
  valid: boolean;
}

export function calculatePositionSize(
  equityUsdt: number,
  riskPct: number,
  entryPrice: number,
  stopLossPrice: number,
  leverage: number
): PositionSizeResult {
  if (equityUsdt <= 0 || entryPrice <= 0 || stopLossPrice <= 0 || entryPrice === stopLossPrice) {
    return { riskAmountUsdt: 0, stopDistancePct: 0, positionNotionalUsdt: 0, quantity: 0, requiredMarginUsdt: 0, valid: false };
  }
  const lev = Math.max(1, leverage);
  const riskAmountUsdt = equityUsdt * (riskPct / 100);
  const stopDiff = Math.abs(entryPrice - stopLossPrice);
  const stopDistancePct = (stopDiff / entryPrice) * 100;
  const quantity = riskAmountUsdt / stopDiff;
  const positionNotionalUsdt = quantity * entryPrice;
  const requiredMarginUsdt = positionNotionalUsdt / lev;
  return {
    riskAmountUsdt,
    stopDistancePct,
    positionNotionalUsdt,
    quantity,
    requiredMarginUsdt,
    valid: Number.isFinite(quantity) && quantity > 0,
  };
}

export interface PnlCalcResult {
  grossPnl: number;
  fees: number;
  netPnl: number;
  roePct: number;
  notional: number;
  margin: number;
}

export function calculatePnl(
  side: 'LONG' | 'SHORT',
  entryPrice: number,
  exitPrice: number,
  quantity: number,
  leverage: number,
  feeRatePct = 0.04
): PnlCalcResult {
  if (entryPrice <= 0 || exitPrice <= 0 || quantity <= 0) {
    return { grossPnl: 0, fees: 0, netPnl: 0, roePct: 0, notional: 0, margin: 0 };
  }
  const lev = Math.max(1, leverage);
  const notional = entryPrice * quantity;
  const margin = notional / lev;
  const diff = side === 'LONG' ? exitPrice - entryPrice : entryPrice - exitPrice;
  const grossPnl = diff * quantity;
  const fees = (entryPrice * quantity + exitPrice * quantity) * (feeRatePct / 100);
  const netPnl = grossPnl - fees;
  const roePct = margin > 0 ? (netPnl / margin) * 100 : 0;
  return { grossPnl, fees, netPnl, roePct, notional, margin };
}

export function calculateRiskReward(
  side: 'LONG' | 'SHORT',
  entryPrice: number,
  stopLoss: number,
  takeProfit: number
): { riskPct: number; rewardPct: number; ratio: number; valid: boolean } {
  if (entryPrice <= 0 || stopLoss <= 0 || takeProfit <= 0) {
    return { riskPct: 0, rewardPct: 0, ratio: 0, valid: false };
  }
  const risk = side === 'LONG' ? entryPrice - stopLoss : stopLoss - entryPrice;
  const reward = side === 'LONG' ? takeProfit - entryPrice : entryPrice - takeProfit;
  if (risk <= 0 || reward <= 0) {
    return { riskPct: 0, rewardPct: 0, ratio: 0, valid: false };
  }
  return {
    riskPct: (risk / entryPrice) * 100,
    rewardPct: (reward / entryPrice) * 100,
    ratio: reward / risk,
    valid: true,
  };
}

export function calculateCompoundGrowth(
  principal: number,
  ratePerPeriodPct: number,
  periods: number,
  contributionPerPeriod = 0
): { finalBalance: number; totalProfit: number; totalContributed: number; curve: number[] } {
  let bal = Math.max(0, principal);
  let contributed = bal;
  const r = ratePerPeriodPct / 100;
  const curve = [bal];
  for (let i = 0; i < Math.min(365, Math.max(1, periods)); i++) {
    bal = bal * (1 + r) + contributionPerPeriod;
    contributed += contributionPerPeriod;
    curve.push(bal);
  }
  return {
    finalBalance: bal,
    totalProfit: bal - contributed,
    totalContributed: contributed,
    curve,
  };
}

export function calculateBinanceFees(
  notionalUsdt: number,
  orderType: 'MAKER' | 'TAKER',
  bnbDiscount = false
): { feeRatePct: number; entryFee: number; exitFee: number; roundTripFee: number } {
  const baseRate = orderType === 'MAKER' ? 0.02 : 0.05;
  const feeRatePct = bnbDiscount ? baseRate * 0.9 : baseRate;
  const oneWay = Math.max(0, notionalUsdt) * (feeRatePct / 100);
  return {
    feeRatePct,
    entryFee: oneWay,
    exitFee: oneWay,
    roundTripFee: oneWay * 2,
  };
}

export function calculateLiquidationPrice(
  side: 'LONG' | 'SHORT',
  entryPrice: number,
  leverage: number,
  maintMarginRate = 0.005
): number {
  if (entryPrice <= 0) return 0;
  const lev = Math.max(1, leverage);
  if (side === 'LONG') {
    const liq = entryPrice * (1 - 1 / lev + maintMarginRate);
    return Math.max(0, liq);
  }
  return entryPrice * (1 + 1 / lev - maintMarginRate);
}

export function calculateBreakEvenPrice(
  side: 'LONG' | 'SHORT',
  entryPrice: number,
  roundTripFeePct = 0.08
): number {
  if (entryPrice <= 0) return 0;
  const factor = roundTripFeePct / 100;
  return side === 'LONG' ? entryPrice * (1 + factor) : entryPrice * (1 - factor);
}

export function calculateFibonacciLevels(high: number, low: number, trend: 'UP' | 'DOWN' = 'UP') {
  const diff = Math.abs(high - low);
  const ratios = [0, 0.236, 0.382, 0.5, 0.618, 0.786, 1, 1.272, 1.618];
  return ratios.map((r) => ({
    ratio: r,
    label: `${(r * 100).toFixed(1)}%`,
    price: trend === 'UP' ? high - diff * r : low + diff * r,
  }));
}

export function calculatePivotSupportResistance(high: number, low: number, close: number) {
  const pp = (high + low + close) / 3;
  return {
    pp,
    r1: 2 * pp - low,
    r2: pp + (high - low),
    r3: high + 2 * (pp - low),
    s1: 2 * pp - high,
    s2: pp - (high - low),
    s3: low - 2 * (high - pp),
  };
}
