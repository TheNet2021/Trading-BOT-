import React, { useState } from 'react';
import { CheckCircle2, Play, Plus, Trash2 } from 'lucide-react';
import { useTrading } from '../store/TradingContext';
import { SectionHeaderRow, SegmentedTabRow, StatusPill, TerminalCard } from '../components/FintechPrimitives';

export const StrategiesScreen: React.FC = () => {
  const {
    strategies,
    backtestReports,
    activateStrategy,
    saveCustomStrategy,
    deleteStrategy,
    runStrategyBacktest,
    selectedSymbol,
    tickers,
    setMode,
    navigate,
  } = useTrading();

  const [tab, setTab] = useState<'LIST' | 'BUILDER' | 'BACKTESTS'>('LIST');
  const [btSymbol, setBtSymbol] = useState(selectedSymbol);
  const [runningId, setRunningId] = useState<string | null>(null);

  // Builder form state
  const [name, setName] = useState('Custom Quant Alpha');
  const [description, setDescription] = useState('Custom multi-factor trend strategy');
  const [timeframe, setTimeframe] = useState('15m');
  const [emaFast, setEmaFast] = useState(9);
  const [emaSlow, setEmaSlow] = useState(21);
  const [rsiBuyMax, setRsiBuyMax] = useState(65);
  const [rsiSellMin, setRsiSellMin] = useState(35);
  const [minAdx, setMinAdx] = useState(20);
  const [stopAtrMult, setStopAtrMult] = useState(1.5);
  const [tpRiskReward, setTpRiskReward] = useState(2.2);
  const [minConfidence, setMinConfidence] = useState(65);

  const handleBacktest = async (stratId: string) => {
    setRunningId(stratId);
    await runStrategyBacktest(stratId, btSymbol);
    setRunningId(null);
    setTab('BACKTESTS');
  };

  const handleSave = (e: React.FormEvent) => {
    e.preventDefault();
    saveCustomStrategy({
      name: name.trim() || 'Untitled Strategy',
      description,
      timeframe,
      emaFast,
      emaSlow,
      rsiBuyMax,
      rsiSellMin,
      minAdx,
      stopAtrMult,
      tpRiskReward,
      minConfidence,
      isActive: true,
    });
    setTab('LIST');
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <SectionHeaderRow
          title="Quant Strategies & Walk-Forward Backtester"
          subtitle="70/30 In-Sample / Out-of-Sample validation with 0.04% Binance Futures fees"
        />
        <SegmentedTabRow
          tabs={[
            { id: 'LIST', label: `Strategies (${strategies.length})` },
            { id: 'BUILDER', label: 'Strategy Builder' },
            { id: 'BACKTESTS', label: `Backtests (${backtestReports.length})` },
          ]}
          activeId={tab}
          onChange={(id) => setTab(id as any)}
        />
      </div>

      {tab === 'LIST' && (
        <div className="space-y-3">
          <TerminalCard className="flex flex-wrap items-center justify-between gap-3 p-3.5">
            <span className="text-xs text-[#94A3B8]">Backtest Target Symbol:</span>
            <select
              value={btSymbol}
              onChange={(e) => setBtSymbol(e.target.value)}
              className="rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-1.5 text-xs font-bold text-[#F8FAFC]"
            >
              {(tickers.length > 0 ? tickers.slice(0, 25) : [{ symbol: selectedSymbol }]).map((t) => (
                <option key={t.symbol} value={t.symbol}>
                  {t.symbol}
                </option>
              ))}
            </select>
          </TerminalCard>

          <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
            {strategies.map((s) => (
              <TerminalCard key={s.id} className="flex flex-col justify-between p-4">
                <div>
                  <div className="flex items-center justify-between gap-2">
                    <h3 className="font-display text-sm font-bold text-[#F8FAFC]">{s.name}</h3>
                    <StatusPill label={s.isActive ? 'ACTIVE' : s.timeframe} tone={s.isActive ? 'profit' : 'neutral'} />
                  </div>
                  <p className="mt-1.5 text-xs text-[#94A3B8]">{s.description}</p>
                  <div className="mt-3 grid grid-cols-2 gap-2 text-[11px] font-mono-num text-[#94A3B8]">
                    <div>EMA: {s.emaFast}/{s.emaSlow}</div>
                    <div>ADX Min: {s.minAdx}</div>
                    <div>RSI Long &le; {s.rsiBuyMax}</div>
                    <div>TP R:R: {s.tpRiskReward}:1</div>
                  </div>
                </div>

                <div className="mt-4 flex flex-wrap gap-2 border-t border-[#232F4B] pt-3">
                  {!s.isActive && (
                    <button
                      type="button"
                      onClick={() => activateStrategy(s.id)}
                      className="inline-flex items-center gap-1 rounded-lg bg-[var(--accent)] px-2.5 py-1.5 text-xs font-bold text-white"
                    >
                      <CheckCircle2 className="h-3.5 w-3.5" /> Activate
                    </button>
                  )}
                  <button
                    type="button"
                    disabled={runningId === s.id}
                    onClick={() => handleBacktest(s.id)}
                    className="inline-flex items-center gap-1 rounded-lg border border-[#232F4B] bg-[#101626] px-2.5 py-1.5 text-xs font-semibold text-[#F8FAFC] hover:border-[var(--accent)]"
                  >
                    <Play className="h-3.5 w-3.5 text-[#00D084]" />
                    {runningId === s.id ? 'Testing...' : 'Walk-Forward Test'}
                  </button>
                  {!s.isBuiltin && (
                    <button
                      type="button"
                      onClick={() => deleteStrategy(s.id)}
                      className="ml-auto rounded-lg p-1.5 text-[#94A3B8] hover:text-[#FF4D67]"
                    >
                      <Trash2 className="h-4 w-4" />
                    </button>
                  )}
                </div>
              </TerminalCard>
            ))}
          </div>
        </div>
      )}

      {tab === 'BUILDER' && (
        <TerminalCard className="p-5">
          <form onSubmit={handleSave} className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
            <div className="sm:col-span-2">
              <label className="text-xs font-semibold text-[#94A3B8]">Strategy Name</label>
              <input
                type="text"
                value={name}
                onChange={(e) => setName(e.target.value)}
                className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 text-xs text-[#F8FAFC]"
              />
            </div>
            <div>
              <label className="text-xs font-semibold text-[#94A3B8]">Timeframe</label>
              <select
                value={timeframe}
                onChange={(e) => setTimeframe(e.target.value)}
                className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 text-xs text-[#F8FAFC]"
              >
                {['1m', '5m', '15m', '1h', '4h'].map((tf) => (
                  <option key={tf} value={tf}>
                    {tf}
                  </option>
                ))}
              </select>
            </div>
            <div className="sm:col-span-3">
              <label className="text-xs font-semibold text-[#94A3B8]">Description</label>
              <input
                type="text"
                value={description}
                onChange={(e) => setDescription(e.target.value)}
                className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 text-xs text-[#F8FAFC]"
              />
            </div>
            {[
              { label: 'EMA Fast', val: emaFast, set: setEmaFast },
              { label: 'EMA Slow', val: emaSlow, set: setEmaSlow },
              { label: 'Min ADX', val: minAdx, set: setMinAdx },
              { label: 'RSI Buy Max', val: rsiBuyMax, set: setRsiBuyMax },
              { label: 'RSI Sell Min', val: rsiSellMin, set: setRsiSellMin },
              { label: 'Stop ATR Mult', val: stopAtrMult, set: setStopAtrMult, step: 0.1 },
              { label: 'TP Risk/Reward', val: tpRiskReward, set: setTpRiskReward, step: 0.1 },
              { label: 'Min AI Confidence %', val: minConfidence, set: setMinConfidence },
            ].map((f) => (
              <div key={f.label}>
                <label className="text-xs font-semibold text-[#94A3B8]">{f.label}</label>
                <input
                  type="number"
                  step={f.step || 1}
                  value={f.val}
                  onChange={(e) => f.set(Number(e.target.value))}
                  className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 font-mono-num text-xs text-[#F8FAFC]"
                />
              </div>
            ))}
            <div className="flex items-end sm:col-span-3">
              <button
                type="submit"
                className="inline-flex items-center gap-1.5 rounded-xl bg-[var(--accent)] px-5 py-2.5 text-xs font-bold text-white"
              >
                <Plus className="h-4 w-4" /> Save & Activate Strategy
              </button>
            </div>
          </form>
        </TerminalCard>
      )}

      {tab === 'BACKTESTS' && (
        <div className="space-y-4">
          {backtestReports.length === 0 ? (
            <TerminalCard className="p-6 text-center text-xs text-[#94A3B8]">
              No walk-forward backtests run yet. Select any strategy and click <strong>Walk-Forward Test</strong>.
            </TerminalCard>
          ) : (
            backtestReports.map((r) => {
              const minC = Math.min(...r.equityCurve);
              const maxC = Math.max(...r.equityCurve, minC + 1);
              const path = r.equityCurve
                .map((v, i) => {
                  const x = (i / Math.max(1, r.equityCurve.length - 1)) * 300;
                  const y = 55 - ((v - minC) / (maxC - minC)) * 46;
                  return `${i === 0 ? 'M' : 'L'} ${x.toFixed(1)} ${y.toFixed(1)}`;
                })
                .join(' ');
              return (
                <TerminalCard key={r.id} className="p-4">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div>
                      <span className="font-display text-sm font-bold text-[#F8FAFC]">{r.strategyName}</span>
                      <span className="ml-2 text-xs text-[#94A3B8]">
                        {r.symbol} • {r.timeframe}
                      </span>
                    </div>
                    <button
                      type="button"
                      onClick={() => {
                        activateStrategy(r.strategyId);
                        setMode('PAPER');
                        navigate('trade', r.symbol);
                      }}
                      className="rounded-lg bg-[#00D084] px-3 py-1.5 text-xs font-bold text-[#05070E]"
                    >
                      Promote to Paper
                    </button>
                  </div>

                  <div className="mt-3 grid grid-cols-2 gap-3 text-xs font-mono-num sm:grid-cols-4 lg:grid-cols-7">
                    <div>
                      <div className="text-[10px] text-[#64748B]">Return</div>
                      <div className={r.totalReturnPct >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'}>
                        {r.totalReturnPct >= 0 ? '+' : ''}
                        {r.totalReturnPct.toFixed(2)}%
                      </div>
                    </div>
                    <div>
                      <div className="text-[10px] text-[#64748B]">Win Rate</div>
                      <div>{r.winRatePct.toFixed(1)}%</div>
                    </div>
                    <div>
                      <div className="text-[10px] text-[#64748B]">Trades</div>
                      <div>{r.totalTrades}</div>
                    </div>
                    <div>
                      <div className="text-[10px] text-[#64748B]">Profit Factor</div>
                      <div>{r.profitFactor.toFixed(2)}</div>
                    </div>
                    <div>
                      <div className="text-[10px] text-[#64748B]">Max Drawdown</div>
                      <div className="text-[#FF4D67]">-{r.maxDrawdownPct.toFixed(2)}%</div>
                    </div>
                    <div>
                      <div className="text-[10px] text-[#64748B]">In-Sample (70%)</div>
                      <div>{r.inSampleReturnPct.toFixed(2)}%</div>
                    </div>
                    <div>
                      <div className="text-[10px] text-[#64748B]">Out-Sample (30%)</div>
                      <div className={r.outSampleReturnPct >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'}>
                        {r.outSampleReturnPct.toFixed(2)}%
                      </div>
                    </div>
                  </div>

                  <svg viewBox="0 0 300 60" className="mt-3 h-14 w-full">
                    <path
                      d={path}
                      fill="none"
                      stroke={r.totalReturnPct >= 0 ? '#00D084' : '#FF4D67'}
                      strokeWidth="2"
                    />
                  </svg>
                </TerminalCard>
              );
            })
          )}
        </div>
      )}
    </div>
  );
};
