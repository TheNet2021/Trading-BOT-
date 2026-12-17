import { BinanceFuturesClient, BinanceOpenOrderDto } from "./binanceClient";
import { mapWithConcurrency } from "./rateLimit";
import { FreePlanStorageVault, normalizeVaultEnv } from "./storageVault";
import { buildTechnicalSnapshot, evaluateKeepTrackingAdjustment } from "./technicalAnalysis";
import {
  BinanceEnvironment,
  ClosingReasonCode,
  NotificationEventType,
  ProtectionStatus,
  StoredClosedTradeRecord,
  StoredNotificationEvent,
  StoredTrackedPosition,
  TradeExecutionMode,
  TradeOrigin,
  UnifiedTradeEvent,
} from "./types";

export function formatDurationCompact(durationMs: number): string {
  const totalSecs = Math.max(1, Math.floor(durationMs / 1000));
  const mins = Math.floor(totalSecs / 60);
  const secs = totalSecs % 60;
  if (mins >= 60) {
    return `${Math.floor(mins / 60)}h ${mins % 60}m`;
  }
  return mins > 0 ? `${mins}m ${secs}s` : `${secs}s`;
}

export function buildPositionKey(
  env: BinanceEnvironment | "PAPER",
  symbol: string,
  positionSide: "LONG" | "SHORT"
): string {
  return `${env}_${symbol.toUpperCase()}_${positionSide}`;
}

export function buildTradeNotification(params: {
  eventId: string;
  eventType: NotificationEventType;
  category: "AI" | "ORDER" | "KEEP_TRACKING" | "TRADE_CLOSE" | "SYSTEM";
  title: string;
  summaryNote?: string;
  symbol: string;
  environment: BinanceEnvironment | "PAPER";
  positionKey: string;
  origin: TradeOrigin;
  positionSide: "LONG" | "SHORT";
  entryPrice: number;
  quantity: number;
  leverage: number;
  stopLoss: number;
  takeProfit: number;
  currentPnlUsdt: number;
  tradeStatus: string;
  urgent?: boolean;
  createdAtMs: number;
  tradeClose?: StoredNotificationEvent["tradeClose"];
}): StoredNotificationEvent {
  const pnlSign = params.currentPnlUsdt >= 0 ? "+" : "";
  const slLabel = params.stopLoss > 0 ? params.stopLoss.toFixed(4) : "NONE";
  const tpLabel = params.takeProfit > 0 ? params.takeProfit.toFixed(4) : "NONE";
  const coreDetails =
    `${params.symbol} ${params.positionSide} (${params.origin}) | ` +
    `Entry ${params.entryPrice.toFixed(4)} | Qty ${params.quantity} | ${params.leverage}x | ` +
    `SL ${slLabel} | TP ${tpLabel} | ` +
    `PnL ${pnlSign}${params.currentPnlUsdt.toFixed(4)} USDT | Status: ${params.tradeStatus}`;
  const body = params.summaryNote ? `${params.summaryNote} — ${coreDetails}` : coreDetails;

  return {
    id: params.eventId,
    eventId: params.eventId,
    eventType: params.eventType,
    category: params.category,
    title: params.title,
    body,
    symbol: params.symbol,
    environment: params.environment,
    positionKey: params.positionKey,
    origin: params.origin,
    positionSide: params.positionSide,
    entryPrice: params.entryPrice,
    quantity: params.quantity,
    leverage: params.leverage,
    stopLoss: params.stopLoss,
    takeProfit: params.takeProfit,
    currentPnlUsdt: Number(params.currentPnlUsdt.toFixed(4)),
    tradeStatus: params.tradeStatus,
    urgent: params.urgent ?? false,
    createdAtMs: params.createdAtMs,
    tradeClose: params.tradeClose,
  };
}

export function appendPositionEvent(
  events: UnifiedTradeEvent[] | undefined,
  evt: UnifiedTradeEvent
): UnifiedTradeEvent[] {
  const existing = Array.isArray(events) ? events : [];
  if (existing.some((e) => e.id === evt.id)) return existing;
  return [evt, ...existing].slice(0, 40);
}

export function classifyClosingReason(opts: {
  prev: StoredTrackedPosition;
  exitPrice: number;
  allOrders?: BinanceOpenOrderDto[];
  explicitReasonCode?: ClosingReasonCode;
}): { code: ClosingReasonCode; label: string; eventType: NotificationEventType } {
  if (opts.explicitReasonCode === "EMERGENCY") {
    return {
      code: "EMERGENCY",
      label: "Emergency Closure (Stop-Loss Protection Fallback)",
      eventType: "EMERGENCY_CLOSURE",
    };
  }
  if (opts.explicitReasonCode === "MANUAL") {
    return {
      code: "MANUAL",
      label: "Manual Position Close",
      eventType: "POSITION_CLOSED_MANUAL",
    };
  }
  if (opts.explicitReasonCode === "AI_EXIT") {
    return {
      code: "AI_EXIT",
      label: "AI Exit Signal",
      eventType: "POSITION_CLOSED",
    };
  }

  const { prev, exitPrice } = opts;
  const isShort = prev.positionSide === "SHORT";

  const filledSl = opts.allOrders?.find(
    (o) =>
      o.orderId === prev.stopLossOrderId &&
      (o.status === "FILLED" || o.executedQty > 0)
  );
  if (filledSl) {
    return {
      code: "STOP_LOSS",
      label: "Exchange Stop-Loss Triggered",
      eventType: "SL_TRIGGERED",
    };
  }

  const filledTp = opts.allOrders?.find(
    (o) =>
      o.orderId === prev.takeProfitOrderId &&
      (o.status === "FILLED" || o.executedQty > 0)
  );
  if (filledTp) {
    return {
      code: "TAKE_PROFIT",
      label: "Exchange Take-Profit Reached",
      eventType: "TP_TRIGGERED",
    };
  }

  if (
    prev.liquidationPrice > 0 &&
    ((isShort && exitPrice >= prev.liquidationPrice * 0.998) ||
      (!isShort && exitPrice <= prev.liquidationPrice * 1.002))
  ) {
    return {
      code: "LIQUIDATION",
      label: "Exchange Liquidation Triggered",
      eventType: "POSITION_CLOSED",
    };
  }
  if (
    prev.stopLoss > 0 &&
    ((isShort && exitPrice >= prev.stopLoss * 0.999) ||
      (!isShort && exitPrice <= prev.stopLoss * 1.001))
  ) {
    return {
      code: "STOP_LOSS",
      label: "Exchange Stop-Loss Triggered",
      eventType: "SL_TRIGGERED",
    };
  }
  if (
    prev.takeProfit > 0 &&
    ((isShort && exitPrice <= prev.takeProfit * 1.001) ||
      (!isShort && exitPrice >= prev.takeProfit * 0.999))
  ) {
    return {
      code: "TAKE_PROFIT",
      label: "Exchange Take-Profit Reached",
      eventType: "TP_TRIGGERED",
    };
  }
  return {
    code: "MANUAL",
    label: "Exchange Position Closed",
    eventType: "POSITION_CLOSED",
  };
}

export async function finalizeClosedPosition(params: {
  uid: string;
  prev: StoredTrackedPosition;
  binanceClient?: BinanceFuturesClient;
  creds?: { apiKey: string; apiSecret: string; environment: BinanceEnvironment } | null;
  vault: FreePlanStorageVault;
  explicitExitPrice?: number;
  explicitOrderId?: string;
  explicitReasonCode?: ClosingReasonCode;
  nowMs?: number;
}): Promise<{ report: StoredClosedTradeRecord; notification: StoredNotificationEvent }> {
  const now = params.nowMs ?? Date.now();
  const { prev, binanceClient, creds, vault } = params;
  const envName = normalizeVaultEnv(prev.environment || prev.mode) || "TESTNET";

  const [trades, income, allOrders] =
    binanceClient && creds && envName !== "PAPER"
      ? await Promise.all([
          binanceClient.getFuturesTrades(creds.apiKey, creds.apiSecret, creds.environment, prev.symbol, 20).catch(() => []),
          binanceClient
            .getFuturesIncome(creds.apiKey, creds.apiSecret, creds.environment, {
              symbol: prev.symbol,
              startTime: Math.max(0, prev.openedAtMs - 10_000),
              limit: 40,
            })
            .catch(() => []),
          binanceClient.getFuturesAllOrders(creds.apiKey, creds.apiSecret, creds.environment, prev.symbol, 20).catch(() => []),
        ])
      : [[], [], []];

  const recentTrades = trades.filter((t) => t.time >= prev.openedAtMs - 10_000);
  const latest = recentTrades[recentTrades.length - 1];
  const exitPx =
    (params.explicitExitPrice && params.explicitExitPrice > 0 ? params.explicitExitPrice : undefined) ||
    latest?.price ||
    prev.lastMarkPrice ||
    prev.entryPrice;

  const isShort = prev.positionSide === "SHORT";
  const tradeRealizedSum = recentTrades.reduce((s, t) => s + (t.realizedPnl ?? 0), 0);
  const gross =
    prev.entryPrice > 0 && exitPx > 0
      ? isShort
        ? (prev.entryPrice - exitPx) * prev.quantity
        : (exitPx - prev.entryPrice) * prev.quantity
      : tradeRealizedSum !== 0
      ? tradeRealizedSum
      : prev.lastUnrealizedPnlUsdt;

  const tradeCommissions = recentTrades.reduce((sum, t) => sum + (t.commission || 0), 0);
  const incomeFunding = income
    .filter((i) => i.incomeType === "FUNDING_FEE")
    .reduce((sum, i) => sum + i.income, 0);
  const entryFee = prev.entryFeeUsdt ?? Number((prev.entryPrice * prev.quantity * 0.0004).toFixed(4));
  const exitFee =
    tradeCommissions > entryFee
      ? Number((tradeCommissions - entryFee).toFixed(4))
      : Number((exitPx * prev.quantity * 0.0004).toFixed(4));
  const totalTradingFees = tradeCommissions > 0 ? tradeCommissions : entryFee + exitFee;
  const fundingFeeUsdt = prev.fundingFeeUsdt ?? Number((-incomeFunding).toFixed(4)); // positive cost reduces PnL
  const netPnl = gross - totalTradingFees - fundingFeeUsdt;
  const roePct = (netPnl / Math.max(0.01, prev.initialMarginUsdt)) * 100;
  const durationMs = Math.max(1000, now - prev.openedAtMs);

  const classified = classifyClosingReason({
    prev,
    exitPrice: exitPx,
    allOrders,
    explicitReasonCode: params.explicitReasonCode,
  });

  const stableCloseEventId = `close-${prev.key}-${params.explicitOrderId || latest?.orderId || Math.floor(prev.openedAtMs)}`;
  const report: StoredClosedTradeRecord = {
    id: stableCloseEventId,
    positionKey: buildPositionKey(envName, prev.symbol, prev.positionSide),
    symbol: prev.symbol,
    positionSide: prev.positionSide,
    mode: prev.mode,
    environment: envName,
    origin: prev.origin || "AI",
    leverage: prev.leverage,
    quantity: prev.quantity,
    entryPrice: prev.entryPrice,
    exitPrice: exitPx,
    grossPnlUsdt: Number(gross.toFixed(4)),
    feeUsdt: Number(totalTradingFees.toFixed(4)),
    entryFeeUsdt: entryFee,
    exitFeeUsdt: exitFee,
    fundingFeeUsdt: Number(fundingFeeUsdt.toFixed(4)),
    netPnlUsdt: Number(netPnl.toFixed(4)),
    roePct: Number(roePct.toFixed(2)),
    durationMs,
    closingReason: classified.label,
    closingReasonCode: classified.code,
    entryOrderId: prev.entryOrderId,
    exitOrderId: params.explicitOrderId || latest?.orderId,
    stopLoss: prev.stopLoss,
    takeProfit: prev.takeProfit,
    openedAtMs: prev.openedAtMs,
    closedAtMs: now,
  };

  await vault.saveClosedTrade(params.uid, report);

  const sign = netPnl >= 0 ? "+" : "";
  const durLabel = formatDurationCompact(durationMs);
  const notification = buildTradeNotification({
    eventId: stableCloseEventId,
    eventType: classified.eventType,
    category: "TRADE_CLOSE",
    title: `Closed ${prev.symbol} ${prev.positionSide} (${sign}${netPnl.toFixed(2)} USDT)`,
    summaryNote: `${classified.label} | Exit ${exitPx.toFixed(4)} | Fees ${totalTradingFees.toFixed(4)} | ROE ${sign}${roePct.toFixed(2)}% | Duration ${durLabel}`,
    symbol: prev.symbol,
    environment: envName,
    positionKey: report.positionKey || prev.key,
    origin: prev.origin || "AI",
    positionSide: prev.positionSide,
    entryPrice: prev.entryPrice,
    quantity: prev.quantity,
    leverage: prev.leverage,
    stopLoss: prev.stopLoss,
    takeProfit: prev.takeProfit,
    currentPnlUsdt: netPnl,
    tradeStatus: classified.code,
    urgent: classified.code === "EMERGENCY" || classified.code === "LIQUIDATION",
    createdAtMs: now,
    tradeClose: {
      symbol: prev.symbol,
      positionSide: prev.positionSide,
      leverage: prev.leverage,
      mode: prev.mode,
      origin: prev.origin || "AI",
      entryPrice: prev.entryPrice,
      exitPrice: exitPx,
      quantity: prev.quantity,
      grossPnlUsdt: Number(gross.toFixed(4)),
      netPnlUsdt: Number(netPnl.toFixed(4)),
      roePct: Number(roePct.toFixed(2)),
      totalFeesUsdt: Number(totalTradingFees.toFixed(4)),
      fundingFeeUsdt: Number(fundingFeeUsdt.toFixed(4)),
      durationMs,
      closingReason: classified.label,
      closingReasonCode: classified.code,
    },
  });

  await vault.pushNotification(params.uid, notification);
  return { report, notification };
}

export async function reconcileExchangePositions(params: {
  uid: string;
  binanceClient: BinanceFuturesClient;
  vault: FreePlanStorageVault;
  creds: { apiKey: string; apiSecret: string; environment: BinanceEnvironment };
  mode: TradeExecutionMode;
  keepTrackingAdjustments?: boolean;
  deadlineSignal?: AbortSignal;
}): Promise<StoredTrackedPosition[]> {
  const { uid, binanceClient, vault, creds, mode } = params;
  const envName = creds.environment;
  const now = Date.now();

  const acct = await binanceClient.getFuturesAccount(creds.apiKey, creds.apiSecret, envName, {
    timeoutMs: 5_000,
    maxRetries: 0,
    maxHosts: 2,
    signal: params.deadlineSignal,
  });

  await vault.updateStatusSnapshot(uid, {
    connected: true,
    environment: envName,
    futuresPermissionVerified: acct.canTrade,
    walletBalanceUsdt: Number(acct.totalWalletBalance.toFixed(4)),
    availableMarginUsdt: Number(acct.availableBalance.toFixed(4)),
  });

  const prevTracked = await vault.getTrackedPositions(uid, envName);
  const prevByKey = new Map(prevTracked.map((p) => [p.key, p]));
  const activeKeys = new Set<string>(acct.positions.map((p) => `${p.symbol}_${p.positionSide}`));

  const fundingRecords = await binanceClient
    .getFuturesIncome(creds.apiKey, creds.apiSecret, envName, {
      incomeType: "FUNDING_FEE",
      limit: 50,
    })
    .catch(() => []);

  const trackedResults = await mapWithConcurrency(
    acct.positions.slice(0, 10),
    3,
    async (pos): Promise<StoredTrackedPosition> => {
      const side: "LONG" | "SHORT" = pos.positionSide === "SHORT" ? "SHORT" : "LONG";
      const key = `${pos.symbol}_${side}`;
      const positionKey = buildPositionKey(envName, pos.symbol, side);
      const existing = prevByKey.get(key);
      const isNewlyDetectedManual = !existing;
      const origin: TradeOrigin = existing?.origin || "MANUAL";
      const openedAtMs = existing?.openedAtMs || now;

      let sl = existing?.stopLoss || 0;
      let tp = existing?.takeProfit || 0;
      let slId = existing?.stopLossOrderId;
      let tpId = existing?.takeProfitOrderId;
      let slVerified = false;
      let tpVerified = false;
      let slStatus: ProtectionStatus = sl > 0 ? existing?.stopLossStatus || "PENDING" : "NONE";
      let tpStatus: ProtectionStatus = tp > 0 ? existing?.takeProfitStatus || "PENDING" : "NONE";
      let lastAdjAt = existing?.lastAdjustmentAtMs || 0;
      let liqWarnedAt = existing?.liquidationWarnedAtMs || 0;
      let protAlertAt = existing?.protectionAlertedAtMs || 0;
      let events = existing?.events || [];

      const absQty = Math.abs(pos.positionAmt);
      const margin = pos.isolatedMargin > 0 ? pos.isolatedMargin : pos.notional / Math.max(1, pos.leverage);
      const symFunding = fundingRecords
        .filter((f) => f.symbol === pos.symbol && f.time >= openedAtMs - 60_000)
        .reduce((s, f) => s - f.income, 0);

      try {
        const openOrders = await binanceClient.getFuturesOpenOrders(
          creds.apiKey,
          creds.apiSecret,
          envName,
          pos.symbol
        );
        const matchesPos = (o: BinanceOpenOrderDto) =>
          !o.positionSide || o.positionSide === "BOTH" || o.positionSide.toUpperCase() === side;

        const slOrder = openOrders.find((o) => {
          const t = o.type.toUpperCase();
          return matchesPos(o) && t.includes("STOP") && !t.includes("TAKE_PROFIT");
        });
        const tpOrder = openOrders.find((o) => {
          const t = o.type.toUpperCase();
          return matchesPos(o) && t.includes("TAKE_PROFIT");
        });

        if (slOrder) {
          slVerified = true;
          slStatus = "VERIFIED";
          slId = slOrder.orderId;
          if (slOrder.stopPrice > 0) sl = slOrder.stopPrice;
        }
        if (tpOrder) {
          tpVerified = true;
          tpStatus = "VERIFIED";
          tpId = tpOrder.orderId;
          if (tpOrder.stopPrice > 0) tp = tpOrder.stopPrice;
        }

        // Detect dropped protective orders that previously existed
        if (existing?.stopLossVerified && !slVerified && now - protAlertAt > 180_000) {
          protAlertAt = now;
          slStatus = "CANCELED";
          const alertId = `prot-lost-sl-${positionKey}-${Math.floor(now / 60_000)}`;
          events = appendPositionEvent(events, {
            id: alertId,
            positionKey,
            symbol: pos.symbol,
            eventType: "PROTECTIVE_ORDER_CANCELED",
            title: "Stop-Loss Missing",
            detail: `Previously verified SL ${slId || ""} not found in Binance openOrders; attempting repair.`,
            orderId: slId,
            createdAtMs: now,
          });
          await vault.pushNotification(
            uid,
            buildTradeNotification({
              eventId: alertId,
              eventType: "PROTECTIVE_ORDER_CANCELED",
              category: "ORDER",
              title: `Protective Order Alert: ${pos.symbol} SL Missing`,
              summaryNote: "Verified Stop-Loss order disappeared from openOrders",
              symbol: pos.symbol,
              environment: envName,
              positionKey,
              origin,
              positionSide: side,
              entryPrice: pos.entryPrice || existing.entryPrice,
              quantity: absQty,
              leverage: pos.leverage,
              stopLoss: sl,
              takeProfit: tp,
              currentPnlUsdt: pos.unrealizedProfit,
              tradeStatus: "SL_CANCELED",
              urgent: true,
              createdAtMs: now,
            })
          );
        }

        // Repair missing SL/TP if targets were configured
        const repairSl = !slVerified && sl > 0 ? sl : undefined;
        const repairTp = !tpVerified && tp > 0 ? tp : undefined;
        if (repairSl || repairTp) {
          const repaired = await binanceClient.updateFuturesProtection(creds.apiKey, creds.apiSecret, envName, {
            symbol: pos.symbol,
            positionSide: side,
            stopLoss: repairSl,
            takeProfit: repairTp,
          });
          if (repaired.stopLossVerified) {
            slVerified = true;
            slStatus = "VERIFIED";
            if (repaired.stopLossOrderId) slId = repaired.stopLossOrderId;
          } else if (repairSl) {
            slStatus = "REJECTED";
          }
          if (repaired.takeProfitVerified) {
            tpVerified = true;
            tpStatus = "VERIFIED";
            if (repaired.takeProfitOrderId) tpId = repaired.takeProfitOrderId;
          } else if (repairTp) {
            tpStatus = "REJECTED";
          }
        }

        if (
          params.keepTrackingAdjustments &&
          (existing?.trailingStopEnabled ?? true) &&
          now - lastAdjAt >= 90_000 &&
          !params.deadlineSignal?.aborted
        ) {
          const bars = await binanceClient
            .getFuturesKlines(pos.symbol, "1h", 75, envName, {
              timeoutMs: 3_500,
              maxRetries: 0,
              signal: params.deadlineSignal,
            })
            .catch(() => []);
          if (bars.length >= 25) {
            const snap = buildTechnicalSnapshot(pos.symbol, bars, 0, pos.notional);
            const adj = evaluateKeepTrackingAdjustment({
              positionSide: side,
              entryPrice: pos.entryPrice,
              currentPrice: pos.markPrice || snap.lastPrice,
              currentStopLoss: sl,
              currentTakeProfit: tp,
              snap,
            });
            if (adj.action !== "HOLD" && adj.newStopLoss) {
              const updated = await binanceClient.updateFuturesProtection(creds.apiKey, creds.apiSecret, envName, {
                symbol: pos.symbol,
                positionSide: side,
                stopLoss: adj.newStopLoss,
                takeProfit: adj.action === "ADJUST_SL_AND_TP" ? adj.newTakeProfit : undefined,
              });
              lastAdjAt = now;
              if (updated.stopLoss) sl = updated.stopLoss;
              if (updated.stopLossOrderId) slId = updated.stopLossOrderId;
              slVerified = updated.stopLossVerified || slVerified;
              if (slVerified) slStatus = "VERIFIED";
              const ktId = `kt-${positionKey}-${now}`;
              events = appendPositionEvent(events, {
                id: ktId,
                positionKey,
                symbol: pos.symbol,
                eventType: "KEEP_TRACKING_UPDATE",
                title: `Trailing SL Adjusted (${adj.ruleTag})`,
                detail: adj.reason,
                price: sl,
                orderId: slId,
                createdAtMs: now,
              });
              await vault.pushNotification(
                uid,
                buildTradeNotification({
                  eventId: ktId,
                  eventType: "KEEP_TRACKING_UPDATE",
                  category: "KEEP_TRACKING",
                  title: `KEEP TRACKING ${pos.symbol} (${side})`,
                  summaryNote: `${adj.ruleTag}: ${adj.reason}`,
                  symbol: pos.symbol,
                  environment: envName,
                  positionKey,
                  origin,
                  positionSide: side,
                  entryPrice: pos.entryPrice,
                  quantity: absQty,
                  leverage: pos.leverage,
                  stopLoss: sl,
                  takeProfit: tp,
                  currentPnlUsdt: pos.unrealizedProfit,
                  tradeStatus: "OPEN_TRAILING",
                  createdAtMs: now,
                })
              );
            }
          }
        }
      } catch {
        // Non-fatal per-position check
      }

      // Emit manual trade detection alert if opened outside the app / AI engine
      if (isNewlyDetectedManual) {
        const manId = `manual-detect-${positionKey}-${Math.floor(pos.entryPrice * 10000)}`;
        events = appendPositionEvent(events, {
          id: manId,
          positionKey,
          symbol: pos.symbol,
          eventType: "MANUAL_TRADE_DETECTED",
          title: "Manual Trade Detected",
          detail: `Detected active ${side} position on Binance (${absQty} @ ${(pos.entryPrice || 0).toFixed(4)}, ${pos.leverage}x)`,
          price: pos.entryPrice,
          quantity: absQty,
          createdAtMs: now,
        });
        await vault.pushNotification(
          uid,
          buildTradeNotification({
            eventId: manId,
            eventType: "MANUAL_TRADE_DETECTED",
            category: "ORDER",
            title: `Manual Trade Detected: ${pos.symbol} ${side}`,
            summaryNote: `Synced directly from Binance ${envName}`,
            symbol: pos.symbol,
            environment: envName,
            positionKey,
            origin: "MANUAL",
            positionSide: side,
            entryPrice: pos.entryPrice,
            quantity: absQty,
            leverage: pos.leverage,
            stopLoss: sl,
            takeProfit: tp,
            currentPnlUsdt: pos.unrealizedProfit,
            tradeStatus: slVerified ? "OPEN_PROTECTED" : "OPEN_UNPROTECTED",
            createdAtMs: now,
          })
        );
      }

      // Liquidation proximity warning (< 12% price buffer OR ROE <= -55%)
      const markPx = pos.markPrice || pos.entryPrice;
      const liqDistPct =
        pos.liquidationPrice > 0 && markPx > 0
          ? Math.abs(markPx - pos.liquidationPrice) / markPx
          : 1;
      if ((liqDistPct < 0.12 || pos.roePct <= -55) && now - liqWarnedAt > 900_000) {
        liqWarnedAt = now;
        const liqId = `liq-warn-${positionKey}-${Math.floor(now / 900_000)}`;
        events = appendPositionEvent(events, {
          id: liqId,
          positionKey,
          symbol: pos.symbol,
          eventType: "LIQUIDATION_WARNING",
          title: "Liquidation Risk Warning",
          detail: `Mark ${markPx.toFixed(4)} is ${(liqDistPct * 100).toFixed(1)}% from Liq ${pos.liquidationPrice.toFixed(4)} (ROE ${pos.roePct.toFixed(1)}%)`,
          price: markPx,
          createdAtMs: now,
        });
        await vault.pushNotification(
          uid,
          buildTradeNotification({
            eventId: liqId,
            eventType: "LIQUIDATION_WARNING",
            category: "SYSTEM",
            title: `Liquidation Warning: ${pos.symbol} ${side}`,
            summaryNote: `${(liqDistPct * 100).toFixed(1)}% from Liq ${pos.liquidationPrice.toFixed(4)}`,
            symbol: pos.symbol,
            environment: envName,
            positionKey,
            origin,
            positionSide: side,
            entryPrice: pos.entryPrice,
            quantity: absQty,
            leverage: pos.leverage,
            stopLoss: sl,
            takeProfit: tp,
            currentPnlUsdt: pos.unrealizedProfit,
            tradeStatus: "LIQUIDATION_RISK",
            urgent: true,
            createdAtMs: now,
          })
        );
      }

      return {
        key,
        symbol: pos.symbol,
        positionSide: side,
        leverage: pos.leverage,
        mode,
        environment: envName,
        origin,
        marginType: pos.marginType === "CROSSED" ? "CROSSED" : "ISOLATED",
        openedAtMs,
        entryPrice: pos.entryPrice || existing?.entryPrice || 0,
        lastMarkPrice: markPx,
        quantity: absQty,
        origQty: existing?.origQty || absQty,
        executedQty: absQty,
        notionalUsdt: pos.notional,
        initialMarginUsdt: margin,
        maintenanceMarginUsdt: pos.maintMargin ?? Number((pos.notional * 0.005).toFixed(4)),
        lastUnrealizedPnlUsdt: pos.unrealizedProfit,
        realizedPnlUsdt: existing?.realizedPnlUsdt ?? 0,
        entryFeeUsdt: existing?.entryFeeUsdt ?? Number((pos.notional * 0.0004).toFixed(4)),
        exitFeeUsdt: existing?.exitFeeUsdt ?? 0,
        fundingFeeUsdt: existing?.fundingFeeUsdt ?? Number(symFunding.toFixed(4)),
        liquidationPrice: pos.liquidationPrice,
        stopLoss: sl,
        takeProfit: tp,
        entryOrderId: existing?.entryOrderId,
        entryOrderStatus: existing?.entryOrderStatus || "FILLED",
        stopLossOrderId: slId,
        takeProfitOrderId: tpId,
        stopLossVerified: slVerified,
        takeProfitVerified: tpVerified,
        stopLossStatus: slStatus,
        takeProfitStatus: tpStatus,
        trailingStopEnabled: existing?.trailingStopEnabled ?? true,
        lastAdjustmentAtMs: lastAdjAt,
        lastSyncAtMs: now,
        liquidationWarnedAtMs: liqWarnedAt,
        protectionAlertedAtMs: protAlertAt,
        events,
      };
    },
    params.deadlineSignal
  );

  const nextTracked: StoredTrackedPosition[] = [];
  for (const r of trackedResults) {
    if (r.status === "fulfilled") nextTracked.push(r.value);
  }

  for (const prev of prevTracked) {
    if (activeKeys.has(prev.key)) continue;
    await finalizeClosedPosition({
      uid,
      prev,
      binanceClient,
      creds,
      vault,
      nowMs: now,
    });
  }

  await vault.saveTrackedPositions(uid, nextTracked, envName);
  return nextTracked;
}
