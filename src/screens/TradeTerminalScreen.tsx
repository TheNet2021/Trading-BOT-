import React, { useEffect, useMemo, useState } from 'react';
import { ShieldCheck, Sparkles, X } from 'lucide-react';
import { useTrading } from '../store/TradingContext';
import { analyzeTechnicalSnapshot } from '../domain/technicalIndicators';
import { calculateLiquidationPrice, calculateRiskReward } from '../domain/tradingCalculators';
import { formatCurrency, formatPct, formatPrice, formatQty, formatTimeShort } from '../domain/priceFormatter';
import { ProCandlestickChart, PriceLineMarker } from '../components/ProCandlestickChart';
import { OrderBookAndTradesView } from '../components/OrderBookAndTradesView';
import { SegmentedTabRow, StatusPill, TerminalCard } from '../components/FintechPrimitives';

export const TradeTerminalScreen: React.FC = () => {
  const {
    mode,
    selectedSymbol,
    setSelectedSymbol,
    selectedTimeframe,
    setSelectedTimeframe,
    tickers,
    candles,
    depth,
    recentTrades,
    availableMargin,
    riskConfig,
    paperPositions,
    paperOrders,
    livePositions,
    liveOpenOrders,
    tradeHistory,
    placeOrder,
    cancelOpenOrder,
    closePosition,
    settings,
    tradeDraft,
    clearTradeDraft,
  } = useTrading();

  const currentTicker = tickers.find((t) => t.symbol === selectedSymbol);
  const markPrice = currentTicker?.lastPrice || candles.at(-1)?.close || 0;
  const snap = useMemo(() => analyzeTechnicalSnapshot(selectedSymbol, candles), [selectedSymbol, candles]);

  const [side, setSide] = useState<'LONG' | 'SHORT'>('LONG');
  const [orderType, setOrderType] = useState<'MARKET' | 'LIMIT' | 'STOP_LIMIT'>('MARKET');
  const [marginType, setMarginType] = useState<'ISOLATED' | 'CROSSED'>('ISOLATED');
  const [leverage, setLeverage] = useState(5);
  const [reduceOnly, setReduceOnly] = useState(false);
  const [limitPrice, setLimitPrice] = useState('');
  const [stopPrice, setStopPrice] = useState('');
  const [quantity, setQuantity] = useState('');
  const [stopLoss, setStopLoss] = useState('');
  const [takeProfit, setTakeProfit] = useState('');
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [bottomTab, setBottomTab] = useState<'POSITIONS' | 'ORDERS' | 'HISTORY'>('POSITIONS');
  const [submitting, setSubmitting] = useState(false);

  const effectiveLev = riskConfig.noLeverageMode ? 1 : Math.min(riskConfig.maxLeverage, leverage);
  const entryRef =
    orderType === 'MARKET' ? markPrice : parseFloat(limitPrice) || parseFloat(stopPrice) || markPrice;

  const autoCalcSlTp = () => {
    if (entryRef <= 0) return;
    const atr = Math.max(snap.atr14, entryRef * 0.01);
    if (side === 'LONG') {
      setStopLoss((entryRef - atr * 1.5).toFixed(4));
      setTakeProfit((entryRef + atr * 3.0).toFixed(4));
    } else {
      setStopLoss((entryRef + atr * 1.5).toFixed(4));
      setTakeProfit((entryRef - atr * 3.0).toFixed(4));
    }
  };

  useEffect(() => {
    if (tradeDraft) {
      if (tradeDraft.side) setSide(tradeDraft.side);
      if (tradeDraft.entryPrice && tradeDraft.entryPrice > 0) {
        setOrderType('LIMIT');
        setLimitPrice(tradeDraft.entryPrice.toString());
      }
      if (tradeDraft.stopLoss && tradeDraft.stopLoss > 0) setStopLoss(tradeDraft.stopLoss.toString());
      if (tradeDraft.takeProfit && tradeDraft.takeProfit > 0) setTakeProfit(tradeDraft.takeProfit.toString());
      clearTradeDraft();
    }
  }, [tradeDraft, clearTradeDraft]);

  useEffect(() => {
    if (markPrice > 0 && !limitPrice) {
      setLimitPrice(markPrice.toFixed(4));
    }
  }, [selectedSymbol, markPrice]);

  const applyMarginPreset = (pct: number) => {
    if (entryRef <= 0 || availableMargin <= 0) return;
    const marginToUse = availableMargin * (pct / 100);
    const qty = (marginToUse * effectiveLev) / entryRef;
    setQuantity(qty.toFixed(4));
  };

  const parsedQty = parseFloat(quantity) || 0;
  const parsedSl = parseFloat(stopLoss) || 0;
  const parsedTp = parseFloat(takeProfit) || 0;
  const notional = parsedQty * entryRef;
  const estMargin = notional / Math.max(1, effectiveLev);
  const estLiq = calculateLiquidationPrice(side, entryRef, effectiveLev);
  const rr = calculateRiskReward(side, entryRef, parsedSl, parsedTp);

  const chartLines: PriceLineMarker[] = useMemo(() => {
    const lines: PriceLineMarker[] = [];
    if (orderType !== 'MARKET' && entryRef > 0) lines.push({ label: 'ENTRY', price: entryRef, color: '#38BDF8' });
    if (parsedSl > 0) lines.push({ label: 'SL', price: parsedSl, color: '#FF4D67' });
    if (parsedTp > 0) lines.push({ label: 'TP', price: parsedTp, color: '#00D084' });
    return lines;
  }, [orderType, entryRef, parsedSl, parsedTp]);

  const handleConfirmExecute = async () => {
    setSubmitting(true);
    const ok = await placeOrder({
      symbol: selectedSymbol,
      side,
      orderType,
      quantity: parsedQty,
      limitPrice: parseFloat(limitPrice) || undefined,
      stopPrice: parseFloat(stopPrice) || undefined,
      leverage: effectiveLev,
      marginType,
      stopLoss: parsedSl,
      takeProfit: parsedTp,
      reduceOnly,
      source: 'MANUAL',
    });
    setSubmitting(false);
    if (ok) setConfirmOpen(false);
  };

  return (
    <div className="space-y-4">
      {/* Symbol Strip */}
      <TerminalCard className="flex flex-wrap items-center justify-between gap-3 px-4 py-3">
        <div className="flex flex-wrap items-center gap-3">
          <select
            value={selectedSymbol}
            onChange={(e) => {
              setSelectedSymbol(e.target.value);
              setLimitPrice('');
              setStopLoss('');
              setTakeProfit('');
            }}
            className="rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-1.5 font-display text-sm font-bold text-[#F8FAFC] outline-none focus:border-[var(--accent)]"
          >
            {(tickers.length > 0 ? tickers.slice(0, 40) : [{ symbol: selectedSymbol }]).map((t) => (
              <option key={t.symbol} value={t.symbol}>
                {t.symbol} PERP
              </option>
            ))}
          </select>

          <span className="font-mono-num text-lg font-bold text-[#F8FAFC]">${formatPrice(markPrice)}</span>
          {currentTicker && (
            <span
              className={`font-mono-num text-xs font-semibold ${
                currentTicker.priceChangePercent >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'
              }`}
            >
              {formatPct(currentTicker.priceChangePercent)}
            </span>
          )}
          <StatusPill label={mode} tone={mode === 'LIVE' ? 'loss' : mode === 'TESTNET' ? 'warning' : 'accent'} />
        </div>

        <div className="flex flex-wrap gap-4 text-xs font-mono-num text-[#94A3B8]">
          <span>24h H: {formatPrice(currentTicker?.highPrice)}</span>
          <span>24h L: {formatPrice(currentTicker?.lowPrice)}</span>
          <span>Funding: {((currentTicker?.fundingRate ?? 0) * 100).toFixed(4)}%</span>
        </div>
      </TerminalCard>

      {/* Main 3-column Trading Workspace */}
      <div className="grid gap-4 lg:grid-cols-12">
        {/* Left: Chart + Bottom Positions/Orders */}
        <div className="space-y-4 lg:col-span-6">
          <ProCandlestickChart
            symbol={selectedSymbol}
            candles={candles}
            timeframe={selectedTimeframe}
            onTimeframeChange={setSelectedTimeframe}
            priceLines={chartLines}
            height={380}
          />
        </div>

        {/* Middle: Order Book & Recent Trades */}
        <div className="lg:col-span-3">
          <OrderBookAndTradesView
            bids={depth.bids}
            asks={depth.asks}
            recentTrades={recentTrades}
            onSelectPrice={(p) => {
              setLimitPrice(p.toString());
              if (orderType === 'MARKET') setOrderType('LIMIT');
            }}
          />
        </div>

        {/* Right: Order Execution Ticket */}
        <div className="lg:col-span-3">
          <TerminalCard className="space-y-3 p-3.5">
            <div className="grid grid-cols-2 gap-1.5 rounded-lg bg-[#05070E] p-1">
              <button
                type="button"
                onClick={() => setSide('LONG')}
                className={`rounded-md py-2 text-xs font-bold transition-colors ${
                  side === 'LONG' ? 'bg-[#00D084] text-[#05070E]' : 'text-[#94A3B8] hover:text-white'
                }`}
              >
                LONG
              </button>
              <button
                type="button"
                onClick={() => setSide('SHORT')}
                className={`rounded-md py-2 text-xs font-bold transition-colors ${
                  side === 'SHORT' ? 'bg-[#FF4D67] text-white' : 'text-[#94A3B8] hover:text-white'
                }`}
              >
                SHORT
              </button>
            </div>

            <div className="flex items-center justify-between gap-2 text-xs">
              <div className="flex gap-1">
                {(['ISOLATED', 'CROSSED'] as const).map((mt) => (
                  <button
                    key={mt}
                    type="button"
                    onClick={() => setMarginType(mt)}
                    className={`rounded border px-2 py-1 text-[10px] font-semibold ${
                      marginType === mt
                        ? 'border-[var(--accent)] bg-[var(--accent-muted)] text-white'
                        : 'border-[#232F4B] text-[#94A3B8]'
                    }`}
                  >
                    {mt}
                  </button>
                ))}
              </div>
              <span className="font-mono-num text-[11px] font-bold text-[var(--accent-light)]">
                {riskConfig.noLeverageMode ? '1x LOCKED' : `${effectiveLev}x`}
              </span>
            </div>

            <div>
              <input
                type="range"
                min={1}
                max={riskConfig.noLeverageMode ? 1 : riskConfig.maxLeverage}
                value={effectiveLev}
                disabled={riskConfig.noLeverageMode}
                onChange={(e) => setLeverage(Number(e.target.value))}
                className="w-full accent-[var(--accent)]"
              />
            </div>

            <SegmentedTabRow
              className="w-full justify-between"
              tabs={[
                { id: 'MARKET', label: 'Market' },
                { id: 'LIMIT', label: 'Limit' },
                { id: 'STOP_LIMIT', label: 'Stop-Limit' },
              ]}
              activeId={orderType}
              onChange={(id) => setOrderType(id as any)}
            />

            {orderType === 'STOP_LIMIT' && (
              <div>
                <label className="mb-1 block text-[10px] font-semibold text-[#94A3B8] uppercase">
                  Trigger Stop Price
                </label>
                <input
                  type="number"
                  step="any"
                  value={stopPrice}
                  onChange={(e) => setStopPrice(e.target.value)}
                  className="w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-2.5 py-1.5 font-mono-num text-xs text-[#F8FAFC] outline-none focus:border-[var(--accent)]"
                />
              </div>
            )}

            {orderType !== 'MARKET' && (
              <div>
                <label className="mb-1 block text-[10px] font-semibold text-[#94A3B8] uppercase">
                  Limit Price (USDT)
                </label>
                <input
                  type="number"
                  step="any"
                  value={limitPrice}
                  onChange={(e) => setLimitPrice(e.target.value)}
                  className="w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-2.5 py-1.5 font-mono-num text-xs text-[#F8FAFC] outline-none focus:border-[var(--accent)]"
                />
              </div>
            )}

            <div>
              <div className="mb-1 flex items-center justify-between text-[10px] text-[#94A3B8]">
                <span className="font-semibold uppercase">Quantity ({selectedSymbol.replace('USDT', '')})</span>
                <span className="font-mono-num">Avail {formatCurrency(availableMargin, settings.currency)}</span>
              </div>
              <input
                type="number"
                step="any"
                value={quantity}
                onChange={(e) => setQuantity(e.target.value)}
                placeholder="0.00"
                className="w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-2.5 py-1.5 font-mono-num text-xs text-[#F8FAFC] outline-none focus:border-[var(--accent)]"
              />
              <div className="mt-1.5 grid grid-cols-4 gap-1">
                {[25, 50, 75, 100].map((p) => (
                  <button
                    key={p}
                    type="button"
                    onClick={() => applyMarginPreset(p)}
                    className="rounded border border-[#232F4B] bg-[#101626] py-1 text-[10px] font-semibold text-[#94A3B8] hover:border-[var(--accent)] hover:text-white"
                  >
                    {p}%
                  </button>
                ))}
              </div>
            </div>

            {/* SL / TP Section */}
            <div className="rounded-lg border border-[#232F4B] bg-[#05070E] p-2.5">
              <div className="mb-2 flex items-center justify-between">
                <span className="text-[10px] font-bold text-[#94A3B8] uppercase">TP / SL Guardrails</span>
                <button
                  type="button"
                  onClick={autoCalcSlTp}
                  className="inline-flex items-center gap-1 text-[10px] font-semibold text-[var(--accent-light)] hover:underline"
                >
                  <Sparkles className="h-3 w-3" /> ATR Auto
                </button>
              </div>
              <div className="grid grid-cols-2 gap-2">
                <div>
                  <label className="text-[10px] text-[#FF4D67]">Stop Loss</label>
                  <input
                    type="number"
                    step="any"
                    value={stopLoss}
                    onChange={(e) => setStopLoss(e.target.value)}
                    placeholder="Required"
                    className="mt-0.5 w-full rounded border border-[#232F4B] bg-[#0A0E19] px-2 py-1 font-mono-num text-xs text-[#F8FAFC] outline-none"
                  />
                </div>
                <div>
                  <label className="text-[10px] text-[#00D084]">Take Profit</label>
                  <input
                    type="number"
                    step="any"
                    value={takeProfit}
                    onChange={(e) => setTakeProfit(e.target.value)}
                    placeholder="Target"
                    className="mt-0.5 w-full rounded border border-[#232F4B] bg-[#0A0E19] px-2 py-1 font-mono-num text-xs text-[#F8FAFC] outline-none"
                  />
                </div>
              </div>
            </div>

            <label className="flex items-center justify-between text-xs text-[#94A3B8]">
              <span>Reduce-Only</span>
              <input
                type="checkbox"
                checked={reduceOnly}
                onChange={(e) => setReduceOnly(e.target.checked)}
                className="h-4 w-4 accent-[var(--accent)]"
              />
            </label>

            <div className="space-y-1 border-t border-[#232F4B] pt-2 text-[11px] font-mono-num">
              <div className="flex justify-between">
                <span className="text-[#94A3B8]">Est. Margin</span>
                <span className="text-[#F8FAFC]">{formatCurrency(estMargin, settings.currency)}</span>
              </div>
              <div className="flex justify-between">
                <span className="text-[#94A3B8]">Est. Liq Price</span>
                <span className="text-[#F59E0B]">{formatPrice(estLiq)}</span>
              </div>
              <div className="flex justify-between">
                <span className="text-[#94A3B8]">Risk / Reward</span>
                <span className={rr.valid && rr.ratio >= riskConfig.minRiskRewardRatio ? 'text-[#00D084]' : 'text-[#94A3B8]'}>
                  {rr.valid ? `${rr.ratio.toFixed(2)} : 1` : '—'}
                </span>
              </div>
            </div>

            <button
              type="button"
              disabled={parsedQty <= 0}
              onClick={() => setConfirmOpen(true)}
              className={`w-full rounded-xl py-2.5 text-xs font-bold transition-opacity disabled:opacity-40 ${
                side === 'LONG' ? 'bg-[#00D084] text-[#05070E]' : 'bg-[#FF4D67] text-white'
              }`}
            >
              {side === 'LONG' ? `Open LONG ${selectedSymbol}` : `Open SHORT ${selectedSymbol}`}
            </button>
          </TerminalCard>
        </div>
      </div>

      {/* Bottom Positions / Open Orders / History */}
      <TerminalCard className="p-4">
        <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
          <SegmentedTabRow
            tabs={[
              {
                id: 'POSITIONS',
                label: `Positions (${mode === 'PAPER' ? paperPositions.length : livePositions.length})`,
              },
              {
                id: 'ORDERS',
                label: `Open Orders (${mode === 'PAPER' ? paperOrders.length : liveOpenOrders.length})`,
              },
              { id: 'HISTORY', label: `Recent Fills (${tradeHistory.length})` },
            ]}
            activeId={bottomTab}
            onChange={(id) => setBottomTab(id as any)}
          />
        </div>

        {bottomTab === 'POSITIONS' && (
          <div className="overflow-x-auto">
            {(mode === 'PAPER' ? paperPositions : livePositions).length === 0 ? (
              <p className="py-4 text-center text-xs text-[#94A3B8]">No active positions.</p>
            ) : (
              <table className="w-full text-left text-xs">
                <thead>
                  <tr className="border-b border-[#232F4B] text-[10px] text-[#64748B] uppercase">
                    <th className="py-2">Symbol</th>
                    <th className="py-2">Side</th>
                    <th className="py-2">Qty</th>
                    <th className="py-2">Entry</th>
                    <th className="py-2">Mark</th>
                    <th className="py-2">Liq</th>
                    <th className="py-2">uPnL</th>
                    <th className="py-2 text-right">Action</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-[#232F4B]/60 font-mono-num">
                  {(mode === 'PAPER' ? paperPositions : livePositions).map((p: any, i: number) => (
                    <tr key={p.id || `${p.symbol}_${i}`}>
                      <td className="py-2.5 font-sans font-bold text-[#F8FAFC]">{p.symbol}</td>
                      <td className="py-2.5">
                        <StatusPill label={`${p.side} ${p.leverage}x`} tone={p.side === 'LONG' ? 'profit' : 'loss'} />
                      </td>
                      <td className="py-2.5">{formatQty(p.quantity)}</td>
                      <td className="py-2.5">{formatPrice(p.entryPrice)}</td>
                      <td className="py-2.5">{formatPrice(p.markPrice)}</td>
                      <td className="py-2.5 text-[#F59E0B]">{formatPrice(p.liquidationPrice)}</td>
                      <td className={`py-2.5 font-bold ${p.unrealizedPnl >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'}`}>
                        {p.unrealizedPnl >= 0 ? '+' : ''}
                        {formatCurrency(p.unrealizedPnl)}
                      </td>
                      <td className="py-2.5 text-right">
                        <button
                          type="button"
                          onClick={() => closePosition(p.symbol, p.id || p.quantity)}
                          className="rounded border border-[#FF4D67]/40 bg-[#FF4D67]/12 px-2.5 py-1 font-sans text-[11px] font-semibold text-[#FF4D67]"
                        >
                          Close Market
                        </button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>
        )}

        {bottomTab === 'ORDERS' && (
          <div className="overflow-x-auto">
            {(mode === 'PAPER' ? paperOrders : liveOpenOrders).length === 0 ? (
              <p className="py-4 text-center text-xs text-[#94A3B8]">No working open orders.</p>
            ) : (
              <table className="w-full text-left text-xs font-mono-num">
                <thead>
                  <tr className="border-b border-[#232F4B] font-sans text-[10px] text-[#64748B] uppercase">
                    <th className="py-2">Symbol</th>
                    <th className="py-2">Type</th>
                    <th className="py-2">Side</th>
                    <th className="py-2">Price</th>
                    <th className="py-2">Qty</th>
                    <th className="py-2 text-right">Cancel</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-[#232F4B]/60">
                  {mode === 'PAPER'
                    ? paperOrders.map((o) => (
                        <tr key={o.id}>
                          <td className="py-2 font-sans font-bold text-[#F8FAFC]">{o.symbol}</td>
                          <td className="py-2">{o.type}</td>
                          <td className="py-2">{o.positionSide}</td>
                          <td className="py-2">{formatPrice(o.price)}</td>
                          <td className="py-2">{formatQty(o.quantity)}</td>
                          <td className="py-2 text-right">
                            <button
                              type="button"
                              onClick={() => cancelOpenOrder(o.id)}
                              className="rounded border border-[#232F4B] px-2 py-0.5 font-sans text-[11px] text-[#FF4D67]"
                            >
                              Cancel
                            </button>
                          </td>
                        </tr>
                      ))
                    : liveOpenOrders.map((o: any) => (
                        <tr key={o.orderId}>
                          <td className="py-2 font-sans font-bold text-[#F8FAFC]">{o.symbol}</td>
                          <td className="py-2">{o.type}</td>
                          <td className="py-2">{o.side}</td>
                          <td className="py-2">{o.price || o.stopPrice}</td>
                          <td className="py-2">{o.origQty}</td>
                          <td className="py-2 text-right">
                            <button
                              type="button"
                              onClick={() => cancelOpenOrder(o.symbol, String(o.orderId))}
                              className="rounded border border-[#232F4B] px-2 py-0.5 font-sans text-[11px] text-[#FF4D67]"
                            >
                              Cancel
                            </button>
                          </td>
                        </tr>
                      ))}
                </tbody>
              </table>
            )}
          </div>
        )}

        {bottomTab === 'HISTORY' && (
          <div className="max-h-60 overflow-y-auto">
            {tradeHistory.length === 0 ? (
              <p className="py-4 text-center text-xs text-[#94A3B8]">No trade fills recorded yet.</p>
            ) : (
              <div className="divide-y divide-[#232F4B]/60 text-xs">
                {tradeHistory.slice(0, 20).map((t) => (
                  <div key={t.id} className="flex flex-wrap items-center justify-between gap-2 py-2">
                    <div className="flex items-center gap-2">
                      <span className="font-bold text-[#F8FAFC]">{t.symbol}</span>
                      <StatusPill label={`${t.side} ${t.action}`} tone={t.side === 'LONG' ? 'profit' : 'loss'} />
                      <span className="text-[#64748B]">{t.mode}</span>
                    </div>
                    <div className="flex items-center gap-4 font-mono-num">
                      <span className="text-[#94A3B8]">
                        {formatQty(t.quantity)} @ {formatPrice(t.exitPrice || t.entryPrice)}
                      </span>
                      <span className={t.realizedPnl >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'}>
                        {t.realizedPnl >= 0 ? '+' : ''}
                        {formatCurrency(t.realizedPnl)}
                      </span>
                      <span className="text-[10px] text-[#64748B]">{formatTimeShort(t.timestamp)}</span>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}
      </TerminalCard>

      {/* Order Confirmation Modal */}
      {confirmOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 p-4 backdrop-blur-sm">
          <TerminalCard className="w-full max-w-md p-5">
            <div className="mb-3 flex items-center justify-between">
              <div className="flex items-center gap-2">
                <ShieldCheck className="h-5 w-5 text-[var(--accent-light)]" />
                <h3 className="font-display text-base font-bold text-[#F8FAFC]">Confirm {mode} Order</h3>
              </div>
              <button type="button" onClick={() => setConfirmOpen(false)} className="text-[#94A3B8] hover:text-white">
                <X className="h-4 w-4" />
              </button>
            </div>
            <div className="space-y-2 rounded-xl border border-[#232F4B] bg-[#05070E] p-3 text-xs font-mono-num">
              <div className="flex justify-between">
                <span className="text-[#94A3B8]">Contract / Side</span>
                <span className="font-bold text-[#F8FAFC]">
                  {selectedSymbol} • {side} ({effectiveLev}x {marginType})
                </span>
              </div>
              <div className="flex justify-between">
                <span className="text-[#94A3B8]">Order Type</span>
                <span className="text-[#F8FAFC]">{orderType}</span>
              </div>
              <div className="flex justify-between">
                <span className="text-[#94A3B8]">Quantity / Notional</span>
                <span className="text-[#F8FAFC]">
                  {formatQty(parsedQty)} (${notional.toFixed(2)})
                </span>
              </div>
              <div className="flex justify-between">
                <span className="text-[#94A3B8]">Stop-Loss / Take-Profit</span>
                <span className="text-[#F8FAFC]">
                  {parsedSl > 0 ? formatPrice(parsedSl) : 'None'} / {parsedTp > 0 ? formatPrice(parsedTp) : 'None'}
                </span>
              </div>
              <div className="flex justify-between">
                <span className="text-[#94A3B8]">Est. Margin / Liq</span>
                <span className="text-[#F59E0B]">
                  ${estMargin.toFixed(2)} / ${formatPrice(estLiq)}
                </span>
              </div>
            </div>
            <div className="mt-4 flex gap-2">
              <button
                type="button"
                onClick={() => setConfirmOpen(false)}
                className="flex-1 rounded-xl border border-[#232F4B] bg-[#101626] py-2.5 text-xs font-semibold text-[#94A3B8]"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={submitting}
                onClick={handleConfirmExecute}
                className={`flex-1 rounded-xl py-2.5 text-xs font-bold ${
                  side === 'LONG' ? 'bg-[#00D084] text-[#05070E]' : 'bg-[#FF4D67] text-white'
                }`}
              >
                {submitting ? 'Executing...' : 'Confirm & Execute'}
              </button>
            </div>
          </TerminalCard>
        </div>
      )}
    </div>
  );
};
