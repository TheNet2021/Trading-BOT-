import { TechnicalSnapshot } from "./technicalAnalysis";

export const ROUND_TRIP_TAKER_FEE_RATE = 0.001; // 0.05% entry + 0.05% exit USD-M Futures taker fee

export type EligibilityRejectionCode =
  | "ELIGIBLE"
  | "ALREADY_OPEN"
  | "INVALID_MARKET_DATA"
  | "LIQUIDATION_SAFETY"
  | "ZERO_BALANCE"
  | "MARGIN_AND_FEES"
  | "EXPOSURE_LIMIT"
  | "RISK_LIMIT";

export interface SymbolEligibilityInput {
  symbol: string;
  lastPrice: number;
  minNotional: number;
  minQty: number;
  stepSize: number;
  symbolMaxLeverage?: number;
  atrPct?: number;
  explicitStopDistancePct?: number;
  quantScore?: number;
}

export interface EligibilityAccountConfig {
  availableUsdt: number;
  usedMarginUsdt: number;
  configuredLeverage: number;
  noLeverageMode?: boolean;
  maxRiskPerTradePct: number;
  maxExposurePct: number;
  openSymbols: string[];
}

export interface SymbolEligibilityResult {
  symbol: string;
  eligible: boolean;
  lastPrice: number;
  quantScore: number;
  exchangeMinNotionalUsdt: number;
  effectiveMinNotionalUsdt: number;
  minQty: number;
  effectiveLeverage: number;
  estimatedStopPct: number;
  maxSafeStopPct: number;
  liquidationSafe: boolean;
  minMarginUsdt: number;
  estimatedFeesUsdt: number;
  minMarginPlusFeesUsdt: number;
  minCapitalForRiskUsdt: number;
  minCapitalForExposureUsdt: number;
  minRequiredCapitalUsdt: number;
  maxAffordableNotionalUsdt: number;
  capitalShortfallUsdt: number;
  rejectionCode: EligibilityRejectionCode;
  rejectionReason: string;
}

export interface EligibilityReport {
  checkedAtMs: number;
  availableUsdt: number;
  usedMarginUsdt: number;
  configuredLeverage: number;
  noLeverageMode: boolean;
  maxRiskPerTradePct: number;
  maxExposurePct: number;
  totalChecked: number;
  eligibleCount: number;
  rejectedCount: number;
  lowestMinRequiredCapitalUsdt: number;
  cheapestEligibleSymbol?: string;
  cheapestOverallSymbol?: string;
  summaryReason: string;
  results: SymbolEligibilityResult[];
}

function round2(n: number): number {
  return Math.round((Number.isFinite(n) ? n : 0) * 100) / 100;
}

function ceilToStep(value: number, step: number): number {
  if (!Number.isFinite(value) || value <= 0) return 0;
  if (!Number.isFinite(step) || step <= 0) return value;
  const units = Math.ceil((value - 1e-12) / step);
  return Number((units * step).toFixed(8));
}

export function evaluateSymbolEligibility(
  sym: SymbolEligibilityInput,
  cfg: EligibilityAccountConfig
): SymbolEligibilityResult {
  const symbol = sym.symbol.toUpperCase();
  const lastPrice = Number.isFinite(sym.lastPrice) ? sym.lastPrice : 0;
  const exchangeMinNotional = Math.max(1.0, Number.isFinite(sym.minNotional) ? sym.minNotional : 5.0);
  const minQty = Math.max(0, Number.isFinite(sym.minQty) ? sym.minQty : 0);
  const stepSize = Math.max(0, Number.isFinite(sym.stepSize) ? sym.stepSize : 0.001);
  const symbolMaxLev = Math.min(125, Math.max(1, Math.round(sym.symbolMaxLeverage || 20)));
  // Clamp DOWN only: never raise leverage above user's configured limit; lock 1x in No Leverage Mode.
  const effectiveLeverage = cfg.noLeverageMode
    ? 1
    : Math.min(symbolMaxLev, Math.min(20, Math.max(1, Math.round(cfg.configuredLeverage ?? 5))));
  const levLabel = cfg.noLeverageMode ? "1x (No Leverage)" : `${effectiveLeverage}x`;
  const maxRiskPct = Math.min(50, Math.max(0.1, cfg.maxRiskPerTradePct || 1.5));
  const maxExpPct = Math.min(100, Math.max(5, cfg.maxExposurePct || 80));
  const availableUsdt = Math.max(0, Number.isFinite(cfg.availableUsdt) ? cfg.availableUsdt : 0);
  const usedMarginUsdt = Math.max(0, Number.isFinite(cfg.usedMarginUsdt) ? cfg.usedMarginUsdt : 0);
  const quantScore = Number.isFinite(sym.quantScore) ? Number(sym.quantScore) : 0;

  // Liquidation buffer matches DeterministicRiskEngine (80% of 1/leverage, max 15%)
  const maxSafeStopPct = effectiveLeverage > 1 ? Math.min(0.15, 0.8 / effectiveLeverage) : 0.15;
  const rawAtrStop = sym.atrPct && sym.atrPct > 0 ? (sym.atrPct * 1.5) / 100 : 0.015;
  const estimatedStopPct =
    sym.explicitStopDistancePct && sym.explicitStopDistancePct > 0
      ? sym.explicitStopDistancePct
      : Math.min(0.12, Math.max(0.005, rawAtrStop));

  if (lastPrice <= 0 || !Number.isFinite(lastPrice)) {
    return {
      symbol,
      eligible: false,
      lastPrice: 0,
      quantScore,
      exchangeMinNotionalUsdt: exchangeMinNotional,
      effectiveMinNotionalUsdt: exchangeMinNotional,
      minQty,
      effectiveLeverage,
      estimatedStopPct,
      maxSafeStopPct,
      liquidationSafe: false,
      minMarginUsdt: round2(exchangeMinNotional / effectiveLeverage),
      estimatedFeesUsdt: round2(exchangeMinNotional * ROUND_TRIP_TAKER_FEE_RATE),
      minMarginPlusFeesUsdt: round2(exchangeMinNotional / effectiveLeverage + exchangeMinNotional * ROUND_TRIP_TAKER_FEE_RATE),
      minCapitalForRiskUsdt: 0,
      minCapitalForExposureUsdt: 0,
      minRequiredCapitalUsdt: round2(exchangeMinNotional / effectiveLeverage + exchangeMinNotional * ROUND_TRIP_TAKER_FEE_RATE),
      maxAffordableNotionalUsdt: 0,
      capitalShortfallUsdt: round2(exchangeMinNotional / effectiveLeverage),
      rejectionCode: "INVALID_MARKET_DATA",
      rejectionReason: `${symbol} skipped: live Futures price unavailable from exchange.`,
    };
  }

  const requiredQtyByNotional = exchangeMinNotional / lastPrice;
  const minRequiredQty = ceilToStep(Math.max(minQty, requiredQtyByNotional), stepSize);
  const effectiveMinNotionalUsdt = round2(Math.max(exchangeMinNotional, minRequiredQty * lastPrice));

  const minMarginUsdt = effectiveMinNotionalUsdt / effectiveLeverage;
  const estimatedFeesUsdt = effectiveMinNotionalUsdt * ROUND_TRIP_TAKER_FEE_RATE;
  const minMarginPlusFeesUsdt = minMarginUsdt + estimatedFeesUsdt;

  const minCapitalForRiskUsdt = (effectiveMinNotionalUsdt * estimatedStopPct) / (maxRiskPct / 100);
  const minCapitalForExposureUsdt =
    effectiveMinNotionalUsdt / (effectiveLeverage * (maxExpPct / 100)) + usedMarginUsdt;
  const minRequiredCapitalUsdt = round2(
    Math.max(minMarginPlusFeesUsdt + usedMarginUsdt, minCapitalForRiskUsdt, minCapitalForExposureUsdt)
  );

  const remainingWallet = Math.max(0, availableUsdt - usedMarginUsdt);
  const capByMarginAndFees = remainingWallet / (1 / effectiveLeverage + ROUND_TRIP_TAKER_FEE_RATE);
  const capByRisk = (availableUsdt * (maxRiskPct / 100)) / Math.max(estimatedStopPct, 0.002);
  const capByExposure =
    Math.max(0, availableUsdt * (maxExpPct / 100) - usedMarginUsdt) * effectiveLeverage;
  const maxAffordableNotionalUsdt = round2(Math.max(0, Math.min(capByMarginAndFees, capByRisk, capByExposure)));

  const liquidationSafe = estimatedStopPct < maxSafeStopPct && estimatedStopPct >= 0.002;
  const shortfall = round2(Math.max(0, minRequiredCapitalUsdt - availableUsdt));

  let rejectionCode: EligibilityRejectionCode = "ELIGIBLE";
  let rejectionReason = `Eligible: $${availableUsdt.toFixed(2)} >= min required $${minRequiredCapitalUsdt.toFixed(2)} USDT (${levLabel}, min order $${effectiveMinNotionalUsdt.toFixed(2)}).`;

  if (cfg.openSymbols.includes(symbol)) {
    rejectionCode = "ALREADY_OPEN";
    rejectionReason = `${symbol} skipped: active position already open (duplicate position guard).`;
  } else if (!liquidationSafe) {
    rejectionCode = "LIQUIDATION_SAFETY";
    rejectionReason = `${symbol} skipped: est. stop ${(estimatedStopPct * 100).toFixed(2)}% exceeds ${(maxSafeStopPct * 100).toFixed(2)}% liquidation buffer at ${levLabel} leverage.`;
  } else if (availableUsdt <= 0) {
    rejectionCode = "ZERO_BALANCE";
    rejectionReason = `${symbol} rejected: available balance is $0.00 USDT; requires min $${minRequiredCapitalUsdt.toFixed(2)} USDT ($${effectiveMinNotionalUsdt.toFixed(2)} min notional at ${levLabel}, ${maxRiskPct}% risk & fees).`;
  } else if (remainingWallet < minMarginPlusFeesUsdt) {
    rejectionCode = "MARGIN_AND_FEES";
    rejectionReason = `${symbol} rejected: available $${remainingWallet.toFixed(2)} USDT cannot cover $${minMarginPlusFeesUsdt.toFixed(2)} margin+fees ($${minMarginUsdt.toFixed(2)} margin + $${estimatedFeesUsdt.toFixed(2)} fees for $${effectiveMinNotionalUsdt.toFixed(2)} min notional at ${levLabel}). Min required: $${minRequiredCapitalUsdt.toFixed(2)} USDT.`;
  } else if (availableUsdt + 1e-6 < minCapitalForExposureUsdt) {
    rejectionCode = "EXPOSURE_LIMIT";
    rejectionReason = `${symbol} rejected: ${maxExpPct.toFixed(0)}% max exposure caps notional at $${capByExposure.toFixed(2)} < $${effectiveMinNotionalUsdt.toFixed(2)} exchange min. Min required: $${minRequiredCapitalUsdt.toFixed(2)} USDT.`;
  } else if (availableUsdt + 1e-6 < minCapitalForRiskUsdt) {
    rejectionCode = "RISK_LIMIT";
    rejectionReason = `${symbol} rejected: ${maxRiskPct.toFixed(2)}% risk limit with ${(estimatedStopPct * 100).toFixed(2)}% stop caps notional at $${capByRisk.toFixed(2)} < $${effectiveMinNotionalUsdt.toFixed(2)} exchange min. Min required: $${minRequiredCapitalUsdt.toFixed(2)} USDT (risk & ${levLabel} preserved).`;
  }

  return {
    symbol,
    eligible: rejectionCode === "ELIGIBLE",
    lastPrice,
    quantScore,
    exchangeMinNotionalUsdt: round2(exchangeMinNotional),
    effectiveMinNotionalUsdt,
    minQty,
    effectiveLeverage,
    estimatedStopPct: Number(estimatedStopPct.toFixed(4)),
    maxSafeStopPct: Number(maxSafeStopPct.toFixed(4)),
    liquidationSafe,
    minMarginUsdt: round2(minMarginUsdt),
    estimatedFeesUsdt: round2(estimatedFeesUsdt),
    minMarginPlusFeesUsdt: round2(minMarginPlusFeesUsdt),
    minCapitalForRiskUsdt: round2(minCapitalForRiskUsdt),
    minCapitalForExposureUsdt: round2(minCapitalForExposureUsdt),
    minRequiredCapitalUsdt,
    maxAffordableNotionalUsdt,
    capitalShortfallUsdt: shortfall,
    rejectionCode,
    rejectionReason,
  };
}

export function evaluateMarketEligibilityBatch(
  candidates: SymbolEligibilityInput[],
  cfg: EligibilityAccountConfig,
  nowMs = Date.now()
): EligibilityReport {
  const results = candidates.map((c) => evaluateSymbolEligibility(c, cfg));
  const eligible = results.filter((r) => r.eligible);
  const rejected = results.filter((r) => !r.eligible);

  const sortedByCost = [...results]
    .filter((r) => r.minRequiredCapitalUsdt > 0)
    .sort((a, b) => a.minRequiredCapitalUsdt - b.minRequiredCapitalUsdt);
  const cheapestOverall = sortedByCost[0];
  const cheapestEligible = [...eligible].sort((a, b) => a.minRequiredCapitalUsdt - b.minRequiredCapitalUsdt)[0];

  const effectiveConfiguredLev = cfg.noLeverageMode ? 1 : Math.min(20, Math.max(1, Math.round(cfg.configuredLeverage ?? 5)));
  const levDesc = cfg.noLeverageMode ? "1x (No Leverage)" : `${effectiveConfiguredLev}x`;

  let summaryReason: string;
  if (results.length === 0) {
    summaryReason = "No candidate markets provided for Minimum Order Eligibility Check.";
  } else if (eligible.length === 0) {
    const cheapestDesc = cheapestOverall
      ? `Lowest requirement is ${cheapestOverall.symbol} ($${cheapestOverall.minRequiredCapitalUsdt.toFixed(2)} USDT for $${cheapestOverall.effectiveMinNotionalUsdt.toFixed(2)} min notional at ${levDesc} / ${cfg.maxRiskPerTradePct}% risk).`
      : "No market met exchange minimum notional and risk limits.";
    summaryReason = `INSUFFICIENT BALANCE — TRADE SKIPPED: 0/${results.length} markets eligible with $${cfg.availableUsdt.toFixed(2)} USDT at ${levDesc}. ${cheapestDesc}`;
  } else {
    summaryReason = `${eligible.length}/${results.length} markets eligible at ${levDesc} • ${cfg.maxRiskPerTradePct}% risk (Avail $${cfg.availableUsdt.toFixed(2)} USDT${cheapestEligible ? `, min req from $${cheapestEligible.minRequiredCapitalUsdt.toFixed(2)} USDT on ${cheapestEligible.symbol}` : ""}).`;
  }

  return {
    checkedAtMs: nowMs,
    availableUsdt: round2(cfg.availableUsdt),
    usedMarginUsdt: round2(cfg.usedMarginUsdt),
    configuredLeverage: effectiveConfiguredLev,
    noLeverageMode: Boolean(cfg.noLeverageMode),
    maxRiskPerTradePct: cfg.maxRiskPerTradePct,
    maxExposurePct: cfg.maxExposurePct,
    totalChecked: results.length,
    eligibleCount: eligible.length,
    rejectedCount: rejected.length,
    lowestMinRequiredCapitalUsdt: cheapestOverall?.minRequiredCapitalUsdt ?? 0,
    cheapestEligibleSymbol: cheapestEligible?.symbol,
    cheapestOverallSymbol: cheapestOverall?.symbol,
    summaryReason,
    results,
  };
}

export function snapshotsToEligibilityInputs(
  snapshots: TechnicalSnapshot[],
  filtersMap: Map<string, { minNotional: number; minQty: number; stepSize: number }>,
  maxLeverageMap?: Map<string, number>
): SymbolEligibilityInput[] {
  return snapshots.map((s) => {
    const f = filtersMap.get(s.symbol.toUpperCase());
    return {
      symbol: s.symbol,
      lastPrice: s.lastPrice,
      minNotional: f?.minNotional ?? 5.0,
      minQty: f?.minQty ?? 0,
      stepSize: f?.stepSize ?? 0.001,
      symbolMaxLeverage: maxLeverageMap?.get(s.symbol.toUpperCase()),
      atrPct: s.atrPct,
      quantScore: s.quantScore,
    };
  });
}
