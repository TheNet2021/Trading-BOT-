import { RiskConfig } from '../types/trading';

export interface OrderValidationInput {
  symbol: string;
  side: 'LONG' | 'SHORT';
  entryPrice: number;
  stopLoss: number;
  takeProfit: number;
  quantity: number;
  leverage: number;
  availableBalanceUsdt: number;
  equityUsdt: number;
  openPositionsCount: number;
  dailyRealizedPnlUsdt: number;
  isReduceOnly?: boolean;
  riskConfig: RiskConfig;
}

export interface RiskValidationResult {
  approved: boolean;
  reasons: string[];
  estimatedMargin: number;
  riskRewardRatio: number;
  riskAmountPct: number;
}

export function validateDeterministicRisk(input: OrderValidationInput): RiskValidationResult {
  const reasons: string[] = [];
  const {
    side,
    entryPrice,
    stopLoss,
    takeProfit,
    quantity,
    leverage,
    availableBalanceUsdt,
    equityUsdt,
    openPositionsCount,
    dailyRealizedPnlUsdt,
    isReduceOnly,
    riskConfig,
  } = input;

  if (entryPrice <= 0 || quantity <= 0) {
    reasons.push('Entry price and order quantity must be positive.');
  }

  const notional = entryPrice * quantity;
  const effLev = riskConfig.noLeverageMode ? 1 : Math.max(1, leverage);
  const estimatedMargin = notional / effLev;

  if (isReduceOnly) {
    return {
      approved: reasons.length === 0,
      reasons,
      estimatedMargin: 0,
      riskRewardRatio: 0,
      riskAmountPct: 0,
    };
  }

  if (riskConfig.noLeverageMode && leverage > 1) {
    reasons.push('No-Leverage Lock is active (1x maximum permitted).');
  }
  if (leverage > riskConfig.maxLeverage) {
    reasons.push(`Requested leverage ${leverage}x exceeds configured cap of ${riskConfig.maxLeverage}x.`);
  }
  if (side === 'SHORT' && !riskConfig.allowMarginShort) {
    reasons.push('Short selling is currently disabled in Risk Guardrails.');
  }
  if (openPositionsCount >= riskConfig.maxOpenPositions) {
    reasons.push(`Max open positions cap (${riskConfig.maxOpenPositions}) reached.`);
  }

  const dailyLossLimitUsdt = equityUsdt * (riskConfig.dailyLossLimitPct / 100);
  if (equityUsdt > 0 && dailyRealizedPnlUsdt <= -dailyLossLimitUsdt) {
    reasons.push(`Daily loss circuit breaker (-${riskConfig.dailyLossLimitPct}%) triggered.`);
  }

  if (estimatedMargin > availableBalanceUsdt) {
    reasons.push(
      `Insufficient available margin ($${availableBalanceUsdt.toFixed(2)} available, $${estimatedMargin.toFixed(2)} required).`
    );
  }

  let riskRewardRatio = 0;
  let riskAmountPct = 0;

  if (riskConfig.autoAttachSlTp || stopLoss > 0 || takeProfit > 0) {
    if (stopLoss <= 0) {
      reasons.push('Mandatory Stop-Loss is required by Risk Guardrails.');
    } else if (side === 'LONG' && stopLoss >= entryPrice) {
      reasons.push('LONG Stop-Loss must be strictly below entry price.');
    } else if (side === 'SHORT' && stopLoss <= entryPrice) {
      reasons.push('SHORT Stop-Loss must be strictly above entry price.');
    }

    if (takeProfit > 0) {
      if (side === 'LONG' && takeProfit <= entryPrice) {
        reasons.push('LONG Take-Profit must be strictly above entry price.');
      } else if (side === 'SHORT' && takeProfit >= entryPrice) {
        reasons.push('SHORT Take-Profit must be strictly below entry price.');
      }
    }

    if (stopLoss > 0 && takeProfit > 0) {
      const riskPerUnit = Math.abs(entryPrice - stopLoss);
      const rewardPerUnit = Math.abs(takeProfit - entryPrice);
      riskRewardRatio = riskPerUnit > 0 ? rewardPerUnit / riskPerUnit : 0;
      const riskUsdt = riskPerUnit * quantity;
      riskAmountPct = equityUsdt > 0 ? (riskUsdt / equityUsdt) * 100 : 0;

      if (riskRewardRatio < riskConfig.minRiskRewardRatio) {
        reasons.push(
          `Risk/Reward ${riskRewardRatio.toFixed(2)}:1 is below minimum ${riskConfig.minRiskRewardRatio.toFixed(2)}:1.`
        );
      }
      if (riskAmountPct > riskConfig.maxRiskPerTradePct * 1.35) {
        reasons.push(
          `Position stop risk (${riskAmountPct.toFixed(2)}%) exceeds max risk per trade (${riskConfig.maxRiskPerTradePct}%).`
        );
      }
    }
  }

  return {
    approved: reasons.length === 0,
    reasons,
    estimatedMargin,
    riskRewardRatio,
    riskAmountPct,
  };
}
