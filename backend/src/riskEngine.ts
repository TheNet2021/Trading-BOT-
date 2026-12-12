import { AiDecision } from "./geminiAgent";

export type TradingMode = "PAPER" | "TESTNET" | "LIVE";
export type MarketCategory = "SPOT" | "FUTURES";

export interface RiskConfig {
  allocatedCapitalUsdt: number;
  tradingMode: TradingMode;
  liveModeUnlocked: boolean;
  marketCategory?: MarketCategory;
  futuresLeverage?: number;
  maxRiskPerTradePct: number;
  maxDailyLossPct: number;
  maxOpenPositions: number;
  maxExposurePct: number;
  minRiskRewardRatio: number;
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
}

export class DeterministicRiskEngine {
  validateProposal(
    decision: AiDecision,
    config: RiskConfig,
    runtime: EngineRuntimeSnapshot,
    nowMs = Date.now()
  ): RiskValidationResult {
    if (runtime.status === "EMERGENCY_HALT") {
      return this.reject("Emergency stop is active; all automated orders are blocked.");
    }
    if (runtime.status !== "RUNNING") {
      return this.reject("Trading engine is STOPPED; start engine before automated execution.");
    }
    if (config.tradingMode === "LIVE" && !config.liveModeUnlocked) {
      return this.reject("Live Autonomous mode is locked until explicitly unlocked by the user.");
    }
    if (decision.action === "NO_TRADE" || decision.action === "HOLD") {
      return {
        approved: false,
        reason: `AI selected ${decision.action}; no order submitted.`,
        computedOrderNotionalUsdt: 0,
        computedQuantity: 0,
        riskRewardRatio: 0,
      };
    }

    const marketCategory: MarketCategory = config.marketCategory === "FUTURES" ? "FUTURES" : "SPOT";
    const leverage = marketCategory === "FUTURES" ? Math.min(20, Math.max(1, config.futuresLeverage || 3)) : 1;
    const minNotionalUsdt = marketCategory === "FUTURES" ? 5 : 10;

    const maxDailyLossUsdt = config.allocatedCapitalUsdt * (config.maxDailyLossPct / 100);
    if (runtime.dailyPnlUsdt <= -maxDailyLossUsdt) {
      return this.reject(
        `Daily loss limit reached (${runtime.dailyPnlUsdt.toFixed(2)} USDT <= -${maxDailyLossUsdt.toFixed(2)} USDT).`
      );
    }

    const isShortEntry = marketCategory === "FUTURES" && (decision.action === "SELL" || decision.action === "SHORT");
    const isLongEntry = decision.action === "BUY" || decision.action === "LONG";

    if (isLongEntry || isShortEntry) {
      if (runtime.openPositionsCount >= config.maxOpenPositions) {
        return this.reject(`Max open positions reached (${config.maxOpenPositions}).`);
      }
      if (runtime.openSymbols.includes(decision.symbol)) {
        return this.reject(`Duplicate position guard: ${decision.symbol} is already open.`);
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
          return this.reject("Stop-loss must be strictly below entry price for LONG/BUY.");
        }
        if (decision.takeProfit <= decision.entryPrice) {
          return this.reject("Take-profit must be strictly above entry price for LONG/BUY.");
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

      const rr = rewardPerUnit / riskPerUnit;
      if (rr < config.minRiskRewardRatio) {
        return this.reject(
          `Risk/Reward ${rr.toFixed(2)} below minimum threshold ${config.minRiskRewardRatio.toFixed(2)}.`
        );
      }

      const maxRiskUsdt = config.allocatedCapitalUsdt * (config.maxRiskPerTradePct / 100);
      const stopDistancePct = riskPerUnit / decision.entryPrice;
      const riskSizedNotional = maxRiskUsdt / Math.max(stopDistancePct, 0.002);

      const maxExposureUsdt = config.allocatedCapitalUsdt * leverage * (config.maxExposurePct / 100);
      const remainingAllocation = Math.max(0, config.allocatedCapitalUsdt - runtime.allocatedUsedUsdt) * leverage;
      const remainingExposure = Math.max(0, maxExposureUsdt - runtime.allocatedUsedUsdt);

      const aiRequestedNotional =
        config.allocatedCapitalUsdt * leverage * Math.min(Math.max(decision.positionFraction, 0.02), 0.5);

      const cappedNotional = Math.min(
        riskSizedNotional,
        aiRequestedNotional,
        remainingAllocation,
        remainingExposure
      );

      if (cappedNotional < minNotionalUsdt) {
        return this.reject(
          `Available capped notional (${cappedNotional.toFixed(2)} USDT) below ${minNotionalUsdt} USDT ${marketCategory} minimum.`
        );
      }

      const quantity = Number((cappedNotional / decision.entryPrice).toFixed(6));
      return {
        approved: true,
        reason: `All deterministic ${marketCategory} risk, margin, and R:R checks passed.`,
        computedOrderNotionalUsdt: Number(cappedNotional.toFixed(2)),
        computedQuantity: quantity,
        riskRewardRatio: Number(rr.toFixed(2)),
      };
    }

    // Spot SELL validation: must already hold an open Spot position in that symbol (Spot-only, no shorting)
    if (!runtime.openSymbols.includes(decision.symbol)) {
      return this.reject(`Spot-only constraint: cannot SELL ${decision.symbol} without an open Spot holding.`);
    }

    return {
      approved: true,
      reason: "Spot exit approved.",
      computedOrderNotionalUsdt: 0,
      computedQuantity: 0,
      riskRewardRatio: 1.0,
    };
  }

  private reject(reason: string): RiskValidationResult {
    return {
      approved: false,
      reason,
      computedOrderNotionalUsdt: 0,
      computedQuantity: 0,
      riskRewardRatio: 0,
    };
  }
}
