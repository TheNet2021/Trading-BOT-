import { AiDecision } from "./geminiAgent";
import {
  ROUND_TRIP_TAKER_FEE_RATE,
  SMALL_ACCOUNT_MIN_ORDER_MAX_NOTIONAL_USDT,
  SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT,
} from "./eligibilityChecker";

export type TradingMode = "PAPER" | "TESTNET" | "LIVE";
export type MarketCategory = "FUTURES";

export interface RiskConfig {
  allocatedCapitalUsdt: number;
  tradingMode: TradingMode;
  liveModeUnlocked: boolean;
  marketCategory?: "FUTURES" | string;
  futuresLeverage?: number;
  noLeverageMode?: boolean;
  maxRiskPerTradePct: number;
  maxDailyLossPct: number;
  maxOpenPositions: number;
  maxExposurePct: number;
  minRiskRewardRatio: number;
  minNotionalUsdt?: number;
  minQty?: number;
  stepSize?: number;
  liveAvailableBalanceUsdt?: number;
}

export interface EngineRuntimeSnapshot {
  status: "STOPPED" | "RUNNING" | "EMERGENCY_HALT";
  allocatedUsedUsdt: number;
  dailyPnlUsdt: number;
  openPositionsCount: number;
  openSymbols: string[];
  recentOrderTimestampsMs: Record<string, number>;
}

export interface RiskValidationResult {
  approved: boolean;
  reason: string;
  computedOrderNotionalUsdt: number;
  computedQuantity: number;
  riskRewardRatio: number;
  effectiveLeverage: number;
}

export class DeterministicRiskEngine {
  validateProposal(
    decision: AiDecision,
    config: RiskConfig,
    runtime: EngineRuntimeSnapshot,
    nowMs = Date.now()
  ): RiskValidationResult {
    if (runtime.status === "EMERGENCY_HALT") {
      return this.reject("Emergency stop is active; all automated Futures orders are blocked.");
    }
    if (runtime.status !== "RUNNING") {
      return this.reject("Trading engine is STOPPED; start engine before automated Futures execution.");
    }
    const finiteInputs = [
      config.allocatedCapitalUsdt,
      config.maxRiskPerTradePct,
      config.maxDailyLossPct,
      config.maxOpenPositions,
      config.maxExposurePct,
      config.minRiskRewardRatio,
      runtime.allocatedUsedUsdt,
      runtime.dailyPnlUsdt,
      runtime.openPositionsCount,
      decision.entryPrice,
      decision.stopLoss,
      decision.takeProfit,
      decision.confidence,
      decision.positionFraction,
    ];
    if (finiteInputs.some((v) => !Number.isFinite(v))) {
      return this.reject("Risk engine refused non-finite config/runtime/decision input (fail-closed).");
    }
    if (config.tradingMode === "LIVE" && !config.liveModeUnlocked) {
      return this.reject("Live Autonomous mode is locked until explicitly unlocked by the user.");
    }
    if (decision.action === "NO_TRADE" || decision.action === "HOLD") {
      return {
        approved: false,
        reason: `AI selected ${decision.action}; no Futures order submitted.`,
        computedOrderNotionalUsdt: 0,
        computedQuantity: 0,
        riskRewardRatio: 0,
        effectiveLeverage: 1,
      };
    }

    const configuredLev = config.noLeverageMode
      ? 1
      : Math.min(20, Math.max(1, Math.round(config.futuresLeverage ?? 5)));
    // Strictly clamp DOWN only: never allow AI recommendation to raise leverage above user's ceiling or 1x in No Leverage Mode.
    const leverage = config.noLeverageMode
      ? 1
      : Math.min(configuredLev, Math.max(1, Math.round(decision.recommendedLeverage || configuredLev)));
    const minNotionalUsdt = Math.max(1.0, config.minNotionalUsdt ?? 5.0);
    const minQty = Math.max(0.0, config.minQty ?? 0.0);
    const stepSize = Math.max(0.0, config.stepSize ?? 0.0);

    // Strictly respect configured capital and never inflate capital/risk to bypass exchange minimums.
    const effectiveCapital =
      config.liveAvailableBalanceUsdt !== undefined && config.liveAvailableBalanceUsdt >= 0
        ? config.allocatedCapitalUsdt > 0
          ? Math.min(config.allocatedCapitalUsdt, config.liveAvailableBalanceUsdt)
          : config.liveAvailableBalanceUsdt
        : config.allocatedCapitalUsdt;

    if (effectiveCapital <= 0) {
      return this.reject("INSUFFICIENT BALANCE — TRADE SKIPPED");
    }

    const maxDailyLossUsdt = effectiveCapital * (config.maxDailyLossPct / 100);
    if (runtime.dailyPnlUsdt <= -maxDailyLossUsdt) {
      return this.reject(
        `Daily loss limit reached (${runtime.dailyPnlUsdt.toFixed(2)} USDT <= -${maxDailyLossUsdt.toFixed(2)} USDT).`
      );
    }

    const isShortEntry = decision.action === "SELL" || decision.action === "SHORT";
    const isLongEntry = decision.action === "BUY" || decision.action === "LONG";

    if (!isLongEntry && !isShortEntry) {
      return this.reject(`Unsupported Futures action: ${decision.action}`);
    }

    if (runtime.openPositionsCount >= config.maxOpenPositions) {
      return this.reject(`Max open Futures positions reached (${config.maxOpenPositions}).`);
    }
    if (runtime.openSymbols.includes(decision.symbol)) {
      return this.reject(`Duplicate position guard: ${decision.symbol} Futures position is already open.`);
    }
    const lastOrderTs = runtime.recentOrderTimestampsMs[decision.symbol] || 0;
    if (nowMs - lastOrderTs < 60_000) {
      return this.reject(`Duplicate order cooldown active for ${decision.symbol}.`);
    }

    if (decision.entryPrice <= 0 || decision.stopLoss <= 0 || decision.takeProfit <= 0) {
      return this.reject("Invalid entryPrice, stopLoss, or takeProfit (must be > 0).");
    }

    let riskPerUnit: number;
    let rewardPerUnit: number;
    if (isLongEntry) {
      if (decision.stopLoss >= decision.entryPrice) {
        return this.reject("Stop-loss must be strictly below entry price for Futures LONG.");
      }
      if (decision.takeProfit <= decision.entryPrice) {
        return this.reject("Take-profit must be strictly above entry price for Futures LONG.");
      }
      riskPerUnit = decision.entryPrice - decision.stopLoss;
      rewardPerUnit = decision.takeProfit - decision.entryPrice;
    } else {
      if (decision.stopLoss <= decision.entryPrice) {
        return this.reject("Stop-loss must be strictly above entry price for Futures SHORT.");
      }
      if (decision.takeProfit >= decision.entryPrice) {
        return this.reject("Take-profit must be strictly below entry price for Futures SHORT.");
      }
      riskPerUnit = decision.stopLoss - decision.entryPrice;
      rewardPerUnit = decision.entryPrice - decision.takeProfit;
    }

    const stopDistancePct = riskPerUnit / decision.entryPrice;
    if (stopDistancePct < 0.0015) {
      return this.reject(`Stop distance (${(stopDistancePct * 100).toFixed(2)}%) too tight for Futures execution.`);
    }
    // Prevent liquidation before SL is hit: SL distance must stay strictly inside 80% of 1/leverage
    if (leverage > 1 && stopDistancePct >= 0.8 / leverage) {
      return this.reject(
        `Stop distance (${(stopDistancePct * 100).toFixed(2)}%) risks liquidation at ${leverage}x leverage. Tighten SL or lower leverage.`
      );
    }

    const rr = rewardPerUnit / riskPerUnit;
    if (rr < config.minRiskRewardRatio) {
      return this.reject(
        `Risk/Reward ${rr.toFixed(2)} below minimum threshold ${config.minRiskRewardRatio.toFixed(2)}.`
      );
    }

    const maxRiskUsdt = effectiveCapital * (config.maxRiskPerTradePct / 100);
    const riskSizedNotional = maxRiskUsdt / Math.max(stopDistancePct, 0.002);

    const remainingMargin = Math.max(0, effectiveCapital - runtime.allocatedUsedUsdt);
    const remainingMarginNotional = remainingMargin / (1 / leverage + 0.001);
    const maxExposureMargin = effectiveCapital * (config.maxExposurePct / 100);
    const remainingExposureNotional = Math.max(0, maxExposureMargin - runtime.allocatedUsedUsdt) * leverage;

    const ceilStep = (val: number, step: number): number => {
      if (step <= 0 || !Number.isFinite(val) || val <= 0) return Number(val.toFixed(6));
      const prec = Math.max(0, Math.min(8, Math.round(-Math.log10(step))));
      return Number((Math.ceil((val - 1e-12) / step) * step).toFixed(prec));
    };
    const floorStep = (val: number, step: number): number => {
      if (step <= 0 || !Number.isFinite(val) || val <= 0) return Number(val.toFixed(6));
      const prec = Math.max(0, Math.min(8, Math.round(-Math.log10(step))));
      return Number((Math.floor((val + 1e-12) / step) * step).toFixed(prec));
    };

    const stepAlignedMinQty =
      stepSize > 0
        ? ceilStep(Math.max(minQty, minNotionalUsdt / decision.entryPrice), stepSize)
        : Number(Math.max(minQty, minNotionalUsdt / decision.entryPrice).toFixed(6));
    const effectiveMinNotionalUsdt = Math.max(minNotionalUsdt, stepAlignedMinQty * decision.entryPrice);

    const maxSafeNotional = Math.min(
      riskSizedNotional,
      remainingMarginNotional,
      remainingExposureNotional
    );

    // Small-balance min-order policy (mirrors eligibilityChecker + Android):
    // raise sizing to exactly the exchange minimum only when worst-case SL
    // loss + round-trip fees fit the explicit 5%-of-balance cap, the minimum
    // order is genuinely small, and margin/exposure gates still pass.
    const minOrderLossUsdt = effectiveMinNotionalUsdt * (stopDistancePct + ROUND_TRIP_TAKER_FEE_RATE);
    const minOrderMarginFeesUsdt = effectiveMinNotionalUsdt * (1 / leverage + ROUND_TRIP_TAKER_FEE_RATE);
    const smallAccountMinOrderAllowed =
      maxSafeNotional + 1e-6 < effectiveMinNotionalUsdt &&
      effectiveMinNotionalUsdt <= SMALL_ACCOUNT_MIN_ORDER_MAX_NOTIONAL_USDT &&
      minOrderLossUsdt <= effectiveCapital * (SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT / 100) + 1e-9 &&
      remainingMargin + 1e-6 >= minOrderMarginFeesUsdt &&
      effectiveMinNotionalUsdt <= remainingExposureNotional + 1e-6;

    if (maxSafeNotional + 1e-6 < effectiveMinNotionalUsdt && !smallAccountMinOrderAllowed) {
      const levLabel = config.noLeverageMode ? "1x (No Leverage Mode)" : `${leverage}x`;
      const minMarginFees = effectiveMinNotionalUsdt * (1 / leverage + 0.001);
      const expRatio = Math.max(0.05, config.maxExposurePct / 100);
      const minCapExposure = (effectiveMinNotionalUsdt / leverage + runtime.allocatedUsedUsdt) / expRatio;
      const minCapRisk = (effectiveMinNotionalUsdt * stopDistancePct) / Math.max(0.001, config.maxRiskPerTradePct / 100);
      return this.reject(
        `INSUFFICIENT BALANCE — TRADE SKIPPED (Max safe notional $${maxSafeNotional.toFixed(2)} < min $${effectiveMinNotionalUsdt.toFixed(2)} @ ${levLabel}; ` +
          `Margin+Fee $${minMarginFees.toFixed(2)}, Exp(${config.maxExposurePct.toFixed(0)}%) $${minCapExposure.toFixed(2)}, Risk(${config.maxRiskPerTradePct.toFixed(1)}%) $${minCapRisk.toFixed(2)}; min-order SL+fees $${minOrderLossUsdt.toFixed(2)} vs ${SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT.toFixed(2)}% small-balance cap)`
      );
    }

    const aiRequestedNotional =
      effectiveCapital * leverage * Math.min(Math.max(decision.positionFraction, 0.05), 0.75);
    // Critical fix: do not let AI positionFraction shrink a risk- and margin-safe trade below Binance MIN_NOTIONAL.
    const targetNotional = smallAccountMinOrderAllowed
      ? effectiveMinNotionalUsdt
      : Math.max(effectiveMinNotionalUsdt, Math.min(maxSafeNotional, aiRequestedNotional));

    let quantity =
      stepSize > 0
        ? floorStep(targetNotional / decision.entryPrice, stepSize)
        : Number((targetNotional / decision.entryPrice).toFixed(6));

    if (quantity < minQty || quantity * decision.entryPrice + 1e-6 < minNotionalUsdt) {
      quantity = stepAlignedMinQty;
    }

    const finalNotional = quantity * decision.entryPrice;
    if (finalNotional > remainingMarginNotional + 1e-6 || finalNotional < minNotionalUsdt - 1e-6) {
      return this.reject(
        `INSUFFICIENT BALANCE — TRADE SKIPPED (step-aligned notional $${finalNotional.toFixed(2)} USDT @ ${leverage}x exceeds safe margin capacity $${remainingMarginNotional.toFixed(2)} USDT)`
      );
    }

    return {
      approved: true,
      reason:
        `USD-M Futures ${isLongEntry ? "LONG" : "SHORT"} ${leverage}x${config.noLeverageMode ? " (No Leverage)" : ""} risk, step precision, liquidation buffer, and R:R (${rr.toFixed(2)}) approved.` +
        (smallAccountMinOrderAllowed
          ? ` Small-balance min-order: SL loss + fees $${minOrderLossUsdt.toFixed(2)} = ${((minOrderLossUsdt / effectiveCapital) * 100).toFixed(2)}% of balance, within ${SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT.toFixed(2)}% cap.`
          : ""),
      computedOrderNotionalUsdt: Number(finalNotional.toFixed(2)),
      computedQuantity: quantity,
      riskRewardRatio: Number(rr.toFixed(2)),
      effectiveLeverage: leverage,
    };
  }

  private reject(reason: string): RiskValidationResult {
    return {
      approved: false,
      reason,
      computedOrderNotionalUsdt: 0,
      computedQuantity: 0,
      riskRewardRatio: 0,
      effectiveLeverage: 1,
    };
  }
}
