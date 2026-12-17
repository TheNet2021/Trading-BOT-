import React, { useState } from 'react';
import {
  Activity,
  ArrowUp,
  ArrowDown,
  Bot,
  Eye,
  EyeOff,
  Flame,
  OctagonAlert,
  Play,
  Radar,
  SlidersHorizontal,
  Square,
  X,
} from 'lucide-react';
import { useTrading } from '../store/TradingContext';
import { getStrings } from '../domain/appStrings';
import { formatCurrency, formatPct, formatPrice, formatQty, formatTimeShort } from '../domain/priceFormatter';
import {
  GlowHeroCard,
  SectionHeaderRow,
  SegmentedTabRow,
  StatusPill,
  TerminalCard,
} from '../components/FintechPrimitives';
import { OrderEligibilityPanel } from '../components/OrderEligibilityPanel';
import { RankedCandidatesPanel } from '../components/RankedCandidatesPanel';
import { DashboardWidgetId } from '../types/trading';

const WIDGET_LABELS: Record<DashboardWidgetId, string> = {
  HERO_EQUITY: 'Account Equity & Mode',
  AUTONOMOUS_CONTROL: 'Autonomous AI Control',
  ACTIVE_POSITIONS: 'Active Positions',
  LIVE_MARKET_PULSE: 'Live Market Pulse',
  RANKED_CANDIDATES: 'Ranked Quant Candidates',
  AI_SIGNAL_FEED: 'AI Decision Feed',
  RISK_GUARDRAILS: 'Risk Guardrails & Eligibility',
};

export const HomeDashboardScreen: React.FC = () => {
  const {
    mode,
    setMode,
    totalEquity,
    availableMargin,
    totalUnrealizedPnl,
    dailyRealizedPnl,
    equityHistory,
    settings,
    aiEngineRunning,
    isScanning,
    startAiEngine,
    stopAiEngine,
    emergencyStop,
    scanMarketsNow,
    marketSentiment,
    aiAnalysisSummary,
    paperPositions,
    livePositions,
    closePosition,
    closeAllPositions,
    tickers,
    rankedCandidates,
    selectedEligibility,
    aiDecisions,
    riskConfig,
    keepTracking,
    widgets,
    toggleWidget,
    moveWidget,
    resetWidgets,
    navigate,
  } = useTrading();

  const s = getStrings(settings.language);
  const [customizeOpen, setCustomizeOpen] = useState(false);

  const activePositions =
    mode === 'PAPER'
      ? paperPositions.map((p) => ({
          id: p.id,
          symbol: p.symbol,
          side: p.side,
          qty: p.quantity,
          entry: p.entryPrice,
          mark: p.markPrice,
          pnl: p.unrealizedPnl,
          lev: p.leverage,
          sl: p.stopLoss,
          tp: p.takeProfit,
        }))
      : livePositions.map((p) => ({
          id: p.symbol,
          symbol: p.symbol,
          side: p.side,
          qty: p.quantity,
          entry: p.entryPrice,
          mark: p.markPrice,
          pnl: p.unrealizedPnl,
          lev: p.leverage,
          sl: 0,
          tp: 0,
        }));

  // SVG Equity Sparkline path
  const sparkPoints = equityHistory.slice(-30);
  const minEq = Math.min(...sparkPoints.map((e) => e.equity), totalEquity);
  const maxEq = Math.max(...sparkPoints.map((e) => e.equity), totalEquity + 1);
  const sparkPath = sparkPoints
    .map((pt, idx) => {
      const x = (idx / Math.max(1, sparkPoints.length - 1)) * 220;
      const y = 46 - ((pt.equity - minEq) / Math.max(1, maxEq - minEq)) * 38;
      return `${idx === 0 ? 'M' : 'L'} ${x.toFixed(1)} ${y.toFixed(1)}`;
    })
    .join(' ');

  const renderWidget = (id: DashboardWidgetId) => {
    switch (id) {
      case 'HERO_EQUITY':
        return (
          <GlowHeroCard key={id} className="p-5">
            <div className="flex flex-wrap items-start justify-between gap-4">
              <div>
                <div className="flex flex-wrap items-center gap-2">
                  <span className="text-xs font-semibold tracking-wide text-[#94A3B8] uppercase">
                    {s.totalEquity}
                  </span>
                  <StatusPill
                    label={mode}
                    tone={mode === 'LIVE' ? 'loss' : mode === 'TESTNET' ? 'warning' : 'accent'}
                  />
                  <StatusPill
                    label={marketSentiment}
                    tone={
                      marketSentiment === 'BULLISH'
                        ? 'profit'
                        : marketSentiment === 'BEARISH'
                        ? 'loss'
                        : 'neutral'
                    }
                  />
                </div>
                <div className="mt-2 font-mono-num text-3xl font-bold tracking-tight text-[#F8FAFC]">
                  {formatCurrency(totalEquity, settings.currency)}
                </div>
                <div className="mt-2 flex flex-wrap gap-5 text-xs">
                  <div>
                    <span className="text-[#94A3B8]">{s.availableMargin}: </span>
                    <span className="font-mono-num font-semibold text-[#F8FAFC]">
                      {formatCurrency(availableMargin, settings.currency)}
                    </span>
                  </div>
                  <div>
                    <span className="text-[#94A3B8]">{s.unrealizedPnl}: </span>
                    <span
                      className={`font-mono-num font-semibold ${
                        totalUnrealizedPnl >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'
                      }`}
                    >
                      {totalUnrealizedPnl >= 0 ? '+' : ''}
                      {formatCurrency(totalUnrealizedPnl, settings.currency)}
                    </span>
                  </div>
                  <div>
                    <span className="text-[#94A3B8]">Daily Realized: </span>
                    <span
                      className={`font-mono-num font-semibold ${
                        dailyRealizedPnl >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'
                      }`}
                    >
                      {dailyRealizedPnl >= 0 ? '+' : ''}
                      {formatCurrency(dailyRealizedPnl, settings.currency)}
                    </span>
                  </div>
                </div>
              </div>

              <div className="flex flex-col items-end gap-3">
                <SegmentedTabRow
                  tabs={[
                    { id: 'PAPER', label: s.modePaper },
                    { id: 'TESTNET', label: s.modeTestnet },
                    { id: 'LIVE', label: s.modeLive },
                  ]}
                  activeId={mode}
                  onChange={(m) => setMode(m as any)}
                />
                {sparkPoints.length > 1 && (
                  <svg width="220" height="50" className="overflow-visible">
                    <path
                      d={sparkPath}
                      fill="none"
                      stroke="var(--accent-light)"
                      strokeWidth="2"
                      strokeLinecap="round"
                    />
                  </svg>
                )}
              </div>
            </div>
          </GlowHeroCard>
        );

      case 'AUTONOMOUS_CONTROL':
        return (
          <TerminalCard key={id} className="p-4">
            <div className="flex flex-wrap items-center justify-between gap-4">
              <div className="flex items-start gap-3">
                <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl border border-[var(--accent)]/40 bg-[var(--accent-muted)] text-[var(--accent-light)]">
                  <Bot className="h-5 w-5" />
                </div>
                <div>
                  <div className="flex items-center gap-2">
                    <h3 className="font-display text-sm font-bold text-[#F8FAFC]">Autonomous Quant Engine</h3>
                    <StatusPill
                      label={aiEngineRunning ? 'RUNNING' : 'STANDBY'}
                      tone={aiEngineRunning ? 'profit' : 'neutral'}
                    />
                    <StatusPill label={settings.autonomyMode} tone="accent" />
                  </div>
                  <p className="mt-1 max-w-2xl text-xs text-[#94A3B8]">{aiAnalysisSummary}</p>
                </div>
              </div>

              <div className="flex flex-wrap items-center gap-2">
                <button
                  type="button"
                  onClick={() => scanMarketsNow(true)}
                  disabled={isScanning}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-[#232F4B] bg-[#101626] px-3 py-2 text-xs font-semibold text-[#F8FAFC] hover:border-[var(--accent)] disabled:opacity-50"
                >
                  <Radar className={`h-3.5 w-3.5 ${isScanning ? 'animate-spin text-[var(--accent-light)]' : ''}`} />
                  {isScanning ? 'Scanning...' : s.scanNow}
                </button>
                {!aiEngineRunning ? (
                  <button
                    type="button"
                    onClick={startAiEngine}
                    className="inline-flex items-center gap-1.5 rounded-lg bg-[#00D084] px-3.5 py-2 text-xs font-bold text-[#05070E] hover:opacity-90"
                  >
                    <Play className="h-3.5 w-3.5 fill-current" />
                    {s.startAi}
                  </button>
                ) : (
                  <button
                    type="button"
                    onClick={stopAiEngine}
                    className="inline-flex items-center gap-1.5 rounded-lg border border-[#F59E0B]/50 bg-[#F59E0B]/15 px-3.5 py-2 text-xs font-bold text-[#F59E0B]"
                  >
                    <Square className="h-3.5 w-3.5 fill-current" />
                    {s.stopAi}
                  </button>
                )}
                <button
                  type="button"
                  onClick={emergencyStop}
                  className="inline-flex items-center gap-1.5 rounded-lg bg-[#FF4D67] px-3.5 py-2 text-xs font-bold text-white hover:opacity-90"
                >
                  <OctagonAlert className="h-3.5 w-3.5" />
                  {s.emergencyStop}
                </button>
              </div>
            </div>
          </TerminalCard>
        );

      case 'ACTIVE_POSITIONS':
        return (
          <div key={id}>
            <SectionHeaderRow
              title={`${s.openPositions} (${activePositions.length})`}
              subtitle={keepTracking.enabled ? 'Keep Tracking SL/TP Guard active' : 'Manual position monitoring'}
              action={
                activePositions.length > 0 && (
                  <button
                    type="button"
                    onClick={closeAllPositions}
                    className="rounded-lg border border-[#FF4D67]/40 bg-[#FF4D67]/10 px-2.5 py-1 text-xs font-semibold text-[#FF4D67] hover:bg-[#FF4D67]/20"
                  >
                    {s.closeAll}
                  </button>
                )
              }
            />
            {activePositions.length === 0 ? (
              <TerminalCard className="flex items-center justify-between p-4">
                <span className="text-xs text-[#94A3B8]">No open perpetual positions in {mode} mode.</span>
                <button
                  type="button"
                  onClick={() => navigate('trade')}
                  className="rounded-lg bg-[var(--accent)] px-3 py-1.5 text-xs font-bold text-white"
                >
                  Open Terminal
                </button>
              </TerminalCard>
            ) : (
              <div className="grid gap-3 md:grid-cols-2">
                {activePositions.map((pos) => (
                  <TerminalCard key={pos.id} className="p-3.5">
                    <div className="flex items-center justify-between">
                      <div className="flex items-center gap-2">
                        <span className="font-display text-sm font-bold text-[#F8FAFC]">{pos.symbol}</span>
                        <StatusPill label={`${pos.side} ${pos.lev}x`} tone={pos.side === 'LONG' ? 'profit' : 'loss'} />
                      </div>
                      <span
                        className={`font-mono-num text-sm font-bold ${
                          pos.pnl >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'
                        }`}
                      >
                        {pos.pnl >= 0 ? '+' : ''}
                        {formatCurrency(pos.pnl, settings.currency)}
                      </span>
                    </div>
                    <div className="mt-2.5 grid grid-cols-3 gap-2 text-[11px] font-mono-num text-[#94A3B8]">
                      <div>
                        Qty: <strong className="text-[#F8FAFC]">{formatQty(pos.qty)}</strong>
                      </div>
                      <div>
                        Entry: <strong className="text-[#F8FAFC]">{formatPrice(pos.entry)}</strong>
                      </div>
                      <div>
                        Mark: <strong className="text-[#F8FAFC]">{formatPrice(pos.mark)}</strong>
                      </div>
                    </div>
                    <div className="mt-3 flex items-center justify-between border-t border-[#232F4B]/60 pt-2.5">
                      <span className="font-mono-num text-[11px] text-[#64748B]">
                        SL {pos.sl > 0 ? formatPrice(pos.sl) : '—'} • TP {pos.tp > 0 ? formatPrice(pos.tp) : '—'}
                      </span>
                      <div className="flex gap-2">
                        <button
                          type="button"
                          onClick={() => navigate('trade', pos.symbol)}
                          className="rounded border border-[#232F4B] px-2 py-1 text-[11px] font-semibold text-[#94A3B8] hover:text-white"
                        >
                          Chart
                        </button>
                        <button
                          type="button"
                          onClick={() => closePosition(pos.symbol, pos.id)}
                          className="rounded border border-[#FF4D67]/40 bg-[#FF4D67]/12 px-2.5 py-1 text-[11px] font-semibold text-[#FF4D67]"
                        >
                          Close
                        </button>
                      </div>
                    </div>
                  </TerminalCard>
                ))}
              </div>
            )}
          </div>
        );

      case 'LIVE_MARKET_PULSE':
        return (
          <div key={id}>
            <SectionHeaderRow
              title="Live Market Pulse"
              subtitle="Top USD-M Perpetual contracts by 24h liquidity"
              action={
                <button
                  type="button"
                  onClick={() => navigate('markets')}
                  className="text-xs font-semibold text-[var(--accent-light)] hover:underline"
                >
                  All Markets →
                </button>
              }
            />
            <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
              {tickers.slice(0, 8).map((t) => (
                <TerminalCard
                  key={t.symbol}
                  onClick={() => navigate('coin_detail', t.symbol)}
                  className="p-3.5"
                >
                  <div className="flex items-center justify-between">
                    <span className="font-display text-sm font-bold text-[#F8FAFC]">{t.symbol}</span>
                    <span
                      className={`font-mono-num text-xs font-semibold ${
                        t.priceChangePercent >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'
                      }`}
                    >
                      {formatPct(t.priceChangePercent)}
                    </span>
                  </div>
                  <div className="mt-1.5 font-mono-num text-base font-bold text-[#F8FAFC]">
                    ${formatPrice(t.lastPrice)}
                  </div>
                  <div className="mt-1 flex justify-between text-[10px] font-mono-num text-[#64748B]">
                    <span>Fund {(t.fundingRate * 100).toFixed(4)}%</span>
                    <span>H {formatPrice(t.highPrice)}</span>
                  </div>
                </TerminalCard>
              ))}
            </div>
          </div>
        );

      case 'RANKED_CANDIDATES':
        return (
          <div key={id}>
            <SectionHeaderRow
              title={s.rankedCandidates}
              subtitle="Deterministic technical score & Binance minimum-notional filter"
            />
            <RankedCandidatesPanel
              candidates={rankedCandidates}
              onSelectSymbol={(sym) => navigate('trade', sym)}
            />
          </div>
        );

      case 'AI_SIGNAL_FEED':
        return (
          <div key={id}>
            <SectionHeaderRow
              title={s.aiDecisionFeed}
              subtitle="Latest Gemini Quant Engine evaluations"
              action={
                <button
                  type="button"
                  onClick={() => navigate('ai')}
                  className="text-xs font-semibold text-[var(--accent-light)] hover:underline"
                >
                  AI Center →
                </button>
              }
            />
            {aiDecisions.length === 0 ? (
              <TerminalCard className="p-4 text-xs text-[#94A3B8]">
                No AI decisions recorded yet. Click <strong>{s.scanNow}</strong> above to run an evaluation.
              </TerminalCard>
            ) : (
              <div className="grid gap-2.5 md:grid-cols-2">
                {aiDecisions.slice(0, 4).map((d) => (
                  <TerminalCard key={d.id} className="p-3.5">
                    <div className="flex items-center justify-between">
                      <div className="flex items-center gap-2">
                        <span className="font-display text-sm font-bold text-[#F8FAFC]">{d.symbol}</span>
                        <StatusPill
                          label={d.action}
                          tone={
                            d.action === 'OPEN_LONG' ? 'profit' : d.action === 'OPEN_SHORT' ? 'loss' : 'neutral'
                          }
                        />
                      </div>
                      <span className="font-mono-num text-xs font-bold text-[var(--accent-light)]">
                        {d.confidence}% conf
                      </span>
                    </div>
                    <p className="mt-1.5 line-clamp-2 text-xs text-[#94A3B8]">{d.rationale}</p>
                    <div className="mt-2 flex items-center justify-between text-[10px] font-mono-num text-[#64748B]">
                      <span>
                        R:R {d.riskRewardRatio.toFixed(2)} • {d.leverage}x • {d.gateStatus}
                      </span>
                      <span>{formatTimeShort(d.timestamp)}</span>
                    </div>
                  </TerminalCard>
                ))}
              </div>
            )}
          </div>
        );

      case 'RISK_GUARDRAILS':
        return (
          <div key={id} className="grid gap-4 lg:grid-cols-2">
            <OrderEligibilityPanel eligibility={selectedEligibility} />
            <TerminalCard className="p-3.5">
              <div className="mb-2 flex items-center justify-between">
                <div className="flex items-center gap-2">
                  <Flame className="h-4 w-4 text-[var(--accent-light)]" />
                  <span className="text-xs font-bold tracking-wide text-[#F8FAFC] uppercase">
                    Active Risk Caps
                  </span>
                </div>
                <button
                  type="button"
                  onClick={() => navigate('risk_management')}
                  className="text-xs font-semibold text-[var(--accent-light)] hover:underline"
                >
                  Configure
                </button>
              </div>
              <div className="grid grid-cols-2 gap-2 text-xs">
                <div className="rounded-lg border border-[#232F4B] bg-[#05070E] p-2.5">
                  <div className="text-[10px] text-[#64748B]">Max Risk / Trade</div>
                  <div className="font-mono-num font-bold text-[#F8FAFC]">{riskConfig.maxRiskPerTradePct}%</div>
                </div>
                <div className="rounded-lg border border-[#232F4B] bg-[#05070E] p-2.5">
                  <div className="text-[10px] text-[#64748B]">Max Leverage</div>
                  <div className="font-mono-num font-bold text-[#F8FAFC]">
                    {riskConfig.noLeverageMode ? '1x (Locked)' : `${riskConfig.maxLeverage}x`}
                  </div>
                </div>
                <div className="rounded-lg border border-[#232F4B] bg-[#05070E] p-2.5">
                  <div className="text-[10px] text-[#64748B]">Daily Loss Breaker</div>
                  <div className="font-mono-num font-bold text-[#FF4D67]">-{riskConfig.dailyLossLimitPct}%</div>
                </div>
                <div className="rounded-lg border border-[#232F4B] bg-[#05070E] p-2.5">
                  <div className="text-[10px] text-[#64748B]">Min R:R / AI Conf</div>
                  <div className="font-mono-num font-bold text-[#00D084]">
                    {riskConfig.minRiskRewardRatio}:1 / {riskConfig.minAiConfidence}%
                  </div>
                </div>
              </div>
            </TerminalCard>
          </div>
        );
    }
  };

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2 text-xs text-[#94A3B8]">
          <Activity className="h-4 w-4 text-[var(--accent-light)]" />
          <span>Institutional Quant Workspace • {tickers.length} Futures Pairs Active</span>
        </div>
        <button
          type="button"
          onClick={() => setCustomizeOpen((o) => !o)}
          className="inline-flex items-center gap-1.5 rounded-lg border border-[#232F4B] bg-[#0A0E19] px-3 py-1.5 text-xs font-semibold text-[#94A3B8] hover:border-[var(--accent)] hover:text-[#F8FAFC]"
        >
          <SlidersHorizontal className="h-3.5 w-3.5" />
          Customize Widgets
        </button>
      </div>

      {customizeOpen && (
        <TerminalCard className="p-4">
          <div className="mb-3 flex items-center justify-between">
            <span className="text-xs font-bold text-[#F8FAFC] uppercase">Dashboard Widget Layout</span>
            <div className="flex gap-2">
              <button
                type="button"
                onClick={resetWidgets}
                className="text-xs font-semibold text-[var(--accent-light)] hover:underline"
              >
                Reset Default
              </button>
              <button type="button" onClick={() => setCustomizeOpen(false)} className="text-[#94A3B8] hover:text-white">
                <X className="h-4 w-4" />
              </button>
            </div>
          </div>
          <div className="grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
            {widgets.map((w, idx) => (
              <div
                key={w.id}
                className="flex items-center justify-between rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 text-xs"
              >
                <span className={w.visible ? 'text-[#F8FAFC]' : 'text-[#64748B]'}>{WIDGET_LABELS[w.id]}</span>
                <div className="flex items-center gap-1">
                  <button
                    type="button"
                    disabled={idx === 0}
                    onClick={() => moveWidget(w.id, 'UP')}
                    className="rounded p-1 text-[#94A3B8] hover:bg-[#101626] disabled:opacity-30"
                  >
                    <ArrowUp className="h-3.5 w-3.5" />
                  </button>
                  <button
                    type="button"
                    disabled={idx === widgets.length - 1}
                    onClick={() => moveWidget(w.id, 'DOWN')}
                    className="rounded p-1 text-[#94A3B8] hover:bg-[#101626] disabled:opacity-30"
                  >
                    <ArrowDown className="h-3.5 w-3.5" />
                  </button>
                  <button
                    type="button"
                    onClick={() => toggleWidget(w.id)}
                    className="rounded p-1 text-[#94A3B8] hover:bg-[#101626]"
                  >
                    {w.visible ? <Eye className="h-3.5 w-3.5 text-[#00D084]" /> : <EyeOff className="h-3.5 w-3.5" />}
                  </button>
                </div>
              </div>
            ))}
          </div>
        </TerminalCard>
      )}

      {widgets.filter((w) => w.visible).map((w) => renderWidget(w.id))}
    </div>
  );
};
