import React, { useEffect, useState } from 'react';
import {
  Activity,
  ArrowLeft,
  Bell,
  BookOpen,
  Calculator,
  CalendarClock,
  DollarSign,
  Flame,
  GitCompare,
  Layers,
  Percent,
  ShieldAlert,
  TrendingUp,
} from 'lucide-react';
import { useTrading } from '../store/TradingContext';
import {
  calculateBinanceFees,
  calculateBreakEvenPrice,
  calculateCompoundGrowth,
  calculateFibonacciLevels,
  calculateLiquidationPrice,
  calculatePivotSupportResistance,
  calculatePnl,
  calculatePositionSize,
  calculateRiskReward,
} from '../domain/tradingCalculators';
import { analyzeTechnicalSnapshot, computePearsonCorrelation } from '../domain/technicalIndicators';
import { apiClient } from '../services/apiClient';
import { formatCurrency, formatDateTime, formatPrice } from '../domain/priceFormatter';
import { SectionHeaderRow, StatusPill, TerminalCard } from '../components/FintechPrimitives';

type ToolId =
  | 'HUB'
  | 'POS_SIZE'
  | 'PNL'
  | 'RR'
  | 'COMPOUND'
  | 'FEES'
  | 'LIQ'
  | 'BREAKEVEN'
  | 'FIB'
  | 'PIVOTS'
  | 'VOLATILITY'
  | 'CORRELATION'
  | 'FUNDING'
  | 'ALERTS'
  | 'CALENDAR'
  | 'JOURNAL';

const TOOL_CATALOG: Array<{ id: ToolId; title: string; cat: string; desc: string; icon: React.ReactNode }> = [
  { id: 'POS_SIZE', title: 'Position Size', cat: 'Calculator', desc: 'Risk-% sizing from stop distance & equity', icon: <Calculator className="h-4 w-4" /> },
  { id: 'PNL', title: 'PnL & ROE', cat: 'Calculator', desc: 'Gross/Net profit & futures fees', icon: <DollarSign className="h-4 w-4" /> },
  { id: 'RR', title: 'Risk / Reward', cat: 'Calculator', desc: 'Validate setup R:R before entry', icon: <TrendingUp className="h-4 w-4" /> },
  { id: 'COMPOUND', title: 'Compound Growth', cat: 'Calculator', desc: 'Multi-period equity compounding curve', icon: <Percent className="h-4 w-4" /> },
  { id: 'FEES', title: 'Binance Fee Estimator', cat: 'Calculator', desc: 'Maker/Taker & BNB 10% discount', icon: <Layers className="h-4 w-4" /> },
  { id: 'LIQ', title: 'Liquidation Estimator', cat: 'Risk', desc: 'Isolated LONG/SHORT liquidation price', icon: <ShieldAlert className="h-4 w-4" /> },
  { id: 'BREAKEVEN', title: 'Break-Even Price', cat: 'Risk', desc: 'Fee-adjusted break-even trigger', icon: <Activity className="h-4 w-4" /> },
  { id: 'FIB', title: 'Fibonacci Levels', cat: 'Technical', desc: 'Retracements & 1.272/1.618 extensions', icon: <Layers className="h-4 w-4" /> },
  { id: 'PIVOTS', title: 'Support & Resistance', cat: 'Technical', desc: 'Classic Pivot S1–S3 / R1–R3 levels', icon: <Layers className="h-4 w-4" /> },
  { id: 'VOLATILITY', title: 'Volatility & ATR', cat: 'Analyzer', desc: 'Annualized vol, ATR14 & Bollinger width', icon: <Flame className="h-4 w-4" /> },
  { id: 'CORRELATION', title: 'Correlation Matrix', cat: 'Analyzer', desc: 'Live Pearson correlation across majors', icon: <GitCompare className="h-4 w-4" /> },
  { id: 'FUNDING', title: 'Funding Rate Monitor', cat: 'Market', desc: '8h funding rate & annualized carry APR', icon: <Percent className="h-4 w-4" /> },
  { id: 'ALERTS', title: 'Price Alert Manager', cat: 'Utility', desc: 'Live threshold alerts evaluated on tick', icon: <Bell className="h-4 w-4" /> },
  { id: 'CALENDAR', title: 'Sessions & Funding Clock', cat: 'Utility', desc: 'Global liquidity sessions & UTC countdown', icon: <CalendarClock className="h-4 w-4" /> },
  { id: 'JOURNAL', title: 'Trading Journal', cat: 'Utility', desc: 'Log setups, discipline tags & outcomes', icon: <BookOpen className="h-4 w-4" /> },
];

export const ToolsHubScreen: React.FC = () => {
  const {
    totalEquity,
    selectedSymbol,
    tickers,
    candles,
    mode,
    priceAlerts,
    addPriceAlert,
    deletePriceAlert,
    journalEntries,
    addJournalEntry,
    deleteJournalEntry,
  } = useTrading();

  const [activeTool, setActiveTool] = useState<ToolId>('HUB');
  const mark = tickers.find((t) => t.symbol === selectedSymbol)?.lastPrice || candles.at(-1)?.close || 94000;

  // Calculator states
  const [equity, setEquity] = useState(Math.round(totalEquity) || 10000);
  const [riskPct, setRiskPct] = useState(2);
  const [entry, setEntry] = useState(mark);
  const [sl, setSl] = useState(Number((mark * 0.98).toFixed(2)));
  const [tp, setTp] = useState(Number((mark * 1.04).toFixed(2)));
  const [exitP, setExitP] = useState(Number((mark * 1.03).toFixed(2)));
  const [qty, setQty] = useState(0.5);
  const [lev, setLev] = useState(5);
  const [side, setSide] = useState<'LONG' | 'SHORT'>('LONG');

  const [compPrincipal, setCompPrincipal] = useState(5000);
  const [compRate, setCompRate] = useState(2.5);
  const [compPeriods, setCompPeriods] = useState(30);
  const [compContrib, setCompContrib] = useState(0);

  const [feeNotional, setFeeNotional] = useState(10000);
  const [feeType, setFeeType] = useState<'MAKER' | 'TAKER'>('TAKER');
  const [bnbDisc, setBnbDisc] = useState(false);

  const [fibHigh, setFibHigh] = useState(Number((mark * 1.05).toFixed(2)));
  const [fibLow, setFibLow] = useState(Number((mark * 0.95).toFixed(2)));
  const [fibTrend, setFibTrend] = useState<'UP' | 'DOWN'>('UP');

  const [pivHigh, setPivHigh] = useState(Number((mark * 1.02).toFixed(2)));
  const [pivLow, setPivLow] = useState(Number((mark * 0.98).toFixed(2)));
  const [pivClose, setPivClose] = useState(mark);

  // Correlation matrix state
  const [corrMatrix, setCorrMatrix] = useState<{ symbols: string[]; grid: number[][] } | null>(null);
  const [corrLoading, setCorrLoading] = useState(false);

  // Alert form
  const [alertSymbol, setAlertSymbol] = useState(selectedSymbol);
  const [alertCond, setAlertCond] = useState<'ABOVE' | 'BELOW'>('ABOVE');
  const [alertPrice, setAlertPrice] = useState(Number((mark * 1.02).toFixed(2)));

  // Journal form
  const [jSymbol, setJSymbol] = useState(selectedSymbol);
  const [jSide, setJSide] = useState<'LONG' | 'SHORT'>('LONG');
  const [jTag, setJTag] = useState('EMA Breakout');
  const [jEmotion, setJEmotion] = useState<'DISCIPLINED' | 'CAUTIOUS' | 'FOMO' | 'CONFIDENT'>('DISCIPLINED');
  const [jPnl, setJPnl] = useState(125);
  const [jNotes, setJNotes] = useState('');

  useEffect(() => {
    if (activeTool === 'CORRELATION' && !corrMatrix && !corrLoading) {
      setCorrLoading(true);
      const syms = ['BTCUSDT', 'ETHUSDT', 'SOLUSDT', 'BNBUSDT', 'XRPUSDT'];
      Promise.all(syms.map((s) => apiClient.fetchKlines(s, '1h', 60, mode).catch(() => [])))
        .then((seriesList) => {
          const closes = seriesList.map((ks) => ks.map((c) => c.close));
          const grid = syms.map((_, i) => syms.map((__, j) => computePearsonCorrelation(closes[i], closes[j])));
          setCorrMatrix({ symbols: syms, grid });
        })
        .finally(() => setCorrLoading(false));
    }
  }, [activeTool, corrMatrix, corrLoading, mode]);

  if (activeTool === 'HUB') {
    return (
      <div className="space-y-4">
        <SectionHeaderRow
          title="15 Institutional Pro Tools"
          subtitle="Futures calculators, risk estimators, technical analyzers, funding monitor, alerts & journal"
        />
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
          {TOOL_CATALOG.map((t) => (
            <TerminalCard key={t.id} onClick={() => setActiveTool(t.id)} className="p-4">
              <div className="mb-2 flex items-center justify-between">
                <div className="flex h-8 w-8 items-center justify-center rounded-lg border border-[#232F4B] bg-[#101626] text-[var(--accent-light)]">
                  {t.icon}
                </div>
                <StatusPill label={t.cat} tone="neutral" />
              </div>
              <h3 className="font-display text-sm font-bold text-[#F8FAFC]">{t.title}</h3>
              <p className="mt-1 text-xs text-[#94A3B8]">{t.desc}</p>
            </TerminalCard>
          ))}
        </div>
      </div>
    );
  }

  const currentMeta = TOOL_CATALOG.find((t) => t.id === activeTool)!;
  const posRes = calculatePositionSize(equity, riskPct, entry, sl, lev);
  const pnlRes = calculatePnl(side, entry, exitP, qty, lev);
  const rrRes = calculateRiskReward(side, entry, sl, tp);
  const compRes = calculateCompoundGrowth(compPrincipal, compRate, compPeriods, compContrib);
  const feeRes = calculateBinanceFees(feeNotional, feeType, bnbDisc);
  const liqPrice = calculateLiquidationPrice(side, entry, lev);
  const bePrice = calculateBreakEvenPrice(side, entry);
  const fibLevels = calculateFibonacciLevels(fibHigh, fibLow, fibTrend);
  const pivLevels = calculatePivotSupportResistance(pivHigh, pivLow, pivClose);
  const volSnap = analyzeTechnicalSnapshot(selectedSymbol, candles);

  const inputCls =
    'mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 font-mono-num text-xs text-[#F8FAFC] outline-none focus:border-[var(--accent)]';

  return (
    <div className="space-y-4">
      <div className="flex items-center gap-3">
        <button
          type="button"
          onClick={() => setActiveTool('HUB')}
          className="rounded-lg border border-[#232F4B] bg-[#0A0E19] p-2 text-[#94A3B8] hover:text-white"
        >
          <ArrowLeft className="h-4 w-4" />
        </button>
        <div>
          <h1 className="font-display text-lg font-bold text-[#F8FAFC]">{currentMeta.title}</h1>
          <p className="text-xs text-[#94A3B8]">{currentMeta.desc}</p>
        </div>
      </div>

      {activeTool === 'POS_SIZE' && (
        <TerminalCard className="grid gap-4 p-5 md:grid-cols-2">
          <div className="space-y-3">
            <div>
              <label className="text-xs text-[#94A3B8]">Account Equity (USDT)</label>
              <input type="number" value={equity} onChange={(e) => setEquity(Number(e.target.value))} className={inputCls} />
            </div>
            <div>
              <label className="text-xs text-[#94A3B8]">Risk Per Trade (%)</label>
              <input type="number" step="0.1" value={riskPct} onChange={(e) => setRiskPct(Number(e.target.value))} className={inputCls} />
            </div>
            <div>
              <label className="text-xs text-[#94A3B8]">Entry Price</label>
              <input type="number" step="any" value={entry} onChange={(e) => setEntry(Number(e.target.value))} className={inputCls} />
            </div>
            <div>
              <label className="text-xs text-[#94A3B8]">Stop Loss Price</label>
              <input type="number" step="any" value={sl} onChange={(e) => setSl(Number(e.target.value))} className={inputCls} />
            </div>
            <div>
              <label className="text-xs text-[#94A3B8]">Leverage (x)</label>
              <input type="number" value={lev} onChange={(e) => setLev(Number(e.target.value))} className={inputCls} />
            </div>
          </div>
          <div className="space-y-3 rounded-xl border border-[#232F4B] bg-[#05070E] p-4 font-mono-num text-xs">
            <div className="text-xs font-bold text-[#F8FAFC] uppercase">Sizing Output</div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Suggested Qty</span><strong className="text-[var(--accent-light)]">{posRes.quantity.toFixed(4)}</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Position Notional</span><strong>{formatCurrency(posRes.positionNotionalUsdt)}</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Required Margin</span><strong>{formatCurrency(posRes.requiredMarginUsdt)}</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Max Dollar Risk</span><strong className="text-[#FF4D67]">{formatCurrency(posRes.riskAmountUsdt)}</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Stop Distance</span><strong>{posRes.stopDistancePct.toFixed(2)}%</strong></div>
          </div>
        </TerminalCard>
      )}

      {activeTool === 'PNL' && (
        <TerminalCard className="grid gap-4 p-5 md:grid-cols-2">
          <div className="space-y-3">
            <div className="flex gap-2">
              {(['LONG', 'SHORT'] as const).map((s) => (
                <button key={s} type="button" onClick={() => setSide(s)} className={`flex-1 rounded-lg py-2 text-xs font-bold ${side === s ? 'bg-[var(--accent)] text-white' : 'bg-[#05070E] text-[#94A3B8]'}`}>{s}</button>
              ))}
            </div>
            <div><label className="text-xs text-[#94A3B8]">Entry Price</label><input type="number" step="any" value={entry} onChange={(e) => setEntry(Number(e.target.value))} className={inputCls} /></div>
            <div><label className="text-xs text-[#94A3B8]">Exit Price</label><input type="number" step="any" value={exitP} onChange={(e) => setExitP(Number(e.target.value))} className={inputCls} /></div>
            <div><label className="text-xs text-[#94A3B8]">Quantity</label><input type="number" step="any" value={qty} onChange={(e) => setQty(Number(e.target.value))} className={inputCls} /></div>
            <div><label className="text-xs text-[#94A3B8]">Leverage (x)</label><input type="number" value={lev} onChange={(e) => setLev(Number(e.target.value))} className={inputCls} /></div>
          </div>
          <div className="space-y-3 rounded-xl border border-[#232F4B] bg-[#05070E] p-4 font-mono-num text-xs">
            <div className="flex justify-between"><span className="text-[#94A3B8]">Gross PnL</span><strong>{formatCurrency(pnlRes.grossPnl)}</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Est. Fees (0.04% x2)</span><strong className="text-[#F59E0B]">-{formatCurrency(pnlRes.fees)}</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Net PnL</span><strong className={pnlRes.netPnl >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'}>{formatCurrency(pnlRes.netPnl)}</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">ROE %</span><strong className={pnlRes.roePct >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'}>{pnlRes.roePct.toFixed(2)}%</strong></div>
          </div>
        </TerminalCard>
      )}

      {activeTool === 'RR' && (
        <TerminalCard className="grid gap-4 p-5 md:grid-cols-2">
          <div className="space-y-3">
            <div className="flex gap-2">
              {(['LONG', 'SHORT'] as const).map((s) => (
                <button key={s} type="button" onClick={() => setSide(s)} className={`flex-1 rounded-lg py-2 text-xs font-bold ${side === s ? 'bg-[var(--accent)] text-white' : 'bg-[#05070E] text-[#94A3B8]'}`}>{s}</button>
              ))}
            </div>
            <div><label className="text-xs text-[#94A3B8]">Entry</label><input type="number" step="any" value={entry} onChange={(e) => setEntry(Number(e.target.value))} className={inputCls} /></div>
            <div><label className="text-xs text-[#94A3B8]">Stop Loss</label><input type="number" step="any" value={sl} onChange={(e) => setSl(Number(e.target.value))} className={inputCls} /></div>
            <div><label className="text-xs text-[#94A3B8]">Take Profit</label><input type="number" step="any" value={tp} onChange={(e) => setTp(Number(e.target.value))} className={inputCls} /></div>
          </div>
          <div className="space-y-3 rounded-xl border border-[#232F4B] bg-[#05070E] p-4 font-mono-num text-xs">
            <div className="flex justify-between"><span className="text-[#94A3B8]">Risk / Reward Ratio</span><strong className="text-[var(--accent-light)]">{rrRes.valid ? `${rrRes.ratio.toFixed(2)} : 1` : 'Invalid'}</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Stop Distance</span><strong className="text-[#FF4D67]">{rrRes.riskPct.toFixed(2)}%</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Target Distance</span><strong className="text-[#00D084]">{rrRes.rewardPct.toFixed(2)}%</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Break-Even Win Rate Needed</span><strong>{rrRes.valid ? `${(100 / (1 + rrRes.ratio)).toFixed(1)}%` : '—'}</strong></div>
          </div>
        </TerminalCard>
      )}

      {activeTool === 'COMPOUND' && (
        <TerminalCard className="grid gap-4 p-5 md:grid-cols-2">
          <div className="space-y-3">
            <div><label className="text-xs text-[#94A3B8]">Starting Capital (USDT)</label><input type="number" value={compPrincipal} onChange={(e) => setCompPrincipal(Number(e.target.value))} className={inputCls} /></div>
            <div><label className="text-xs text-[#94A3B8]">Return Per Period (%)</label><input type="number" step="0.1" value={compRate} onChange={(e) => setCompRate(Number(e.target.value))} className={inputCls} /></div>
            <div><label className="text-xs text-[#94A3B8]">Number of Periods</label><input type="number" value={compPeriods} onChange={(e) => setCompPeriods(Number(e.target.value))} className={inputCls} /></div>
            <div><label className="text-xs text-[#94A3B8]">Contribution / Period</label><input type="number" value={compContrib} onChange={(e) => setCompContrib(Number(e.target.value))} className={inputCls} /></div>
          </div>
          <div className="space-y-3 rounded-xl border border-[#232F4B] bg-[#05070E] p-4 font-mono-num text-xs">
            <div className="flex justify-between"><span className="text-[#94A3B8]">Projected Final Balance</span><strong className="text-[#00D084]">{formatCurrency(compRes.finalBalance)}</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Total Net Growth</span><strong>{formatCurrency(compRes.totalProfit)}</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Total Contributed</span><strong>{formatCurrency(compRes.totalContributed)}</strong></div>
          </div>
        </TerminalCard>
      )}

      {activeTool === 'FEES' && (
        <TerminalCard className="grid gap-4 p-5 md:grid-cols-2">
          <div className="space-y-3">
            <div><label className="text-xs text-[#94A3B8]">Position Notional (USDT)</label><input type="number" value={feeNotional} onChange={(e) => setFeeNotional(Number(e.target.value))} className={inputCls} /></div>
            <div className="flex gap-2">
              {(['MAKER', 'TAKER'] as const).map((t) => (
                <button key={t} type="button" onClick={() => setFeeType(t)} className={`flex-1 rounded-lg py-2 text-xs font-bold ${feeType === t ? 'bg-[var(--accent)] text-white' : 'bg-[#05070E] text-[#94A3B8]'}`}>{t}</button>
              ))}
            </div>
            <label className="flex items-center justify-between text-xs text-[#94A3B8]">
              <span>Apply 10% BNB Futures Discount</span>
              <input type="checkbox" checked={bnbDisc} onChange={(e) => setBnbDisc(e.target.checked)} />
            </label>
          </div>
          <div className="space-y-3 rounded-xl border border-[#232F4B] bg-[#05070E] p-4 font-mono-num text-xs">
            <div className="flex justify-between"><span className="text-[#94A3B8]">Effective Rate / Side</span><strong>{feeRes.feeRatePct.toFixed(4)}%</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Entry Fee</span><strong>{formatCurrency(feeRes.entryFee)}</strong></div>
            <div className="flex justify-between"><span className="text-[#94A3B8]">Round-Trip Fee</span><strong className="text-[#F59E0B]">{formatCurrency(feeRes.roundTripFee)}</strong></div>
          </div>
        </TerminalCard>
      )}

      {activeTool === 'LIQ' && (
        <TerminalCard className="grid gap-4 p-5 md:grid-cols-2">
          <div className="space-y-3">
            <div className="flex gap-2">
              {(['LONG', 'SHORT'] as const).map((s) => (
                <button key={s} type="button" onClick={() => setSide(s)} className={`flex-1 rounded-lg py-2 text-xs font-bold ${side === s ? 'bg-[var(--accent)] text-white' : 'bg-[#05070E] text-[#94A3B8]'}`}>{s}</button>
              ))}
            </div>
            <div><label className="text-xs text-[#94A3B8]">Entry Price</label><input type="number" step="any" value={entry} onChange={(e) => setEntry(Number(e.target.value))} className={inputCls} /></div>
            <div><label className="text-xs text-[#94A3B8]">Leverage (x)</label><input type="number" min={1} max={125} value={lev} onChange={(e) => setLev(Number(e.target.value))} className={inputCls} /></div>
          </div>
          <div className="flex flex-col justify-center rounded-xl border border-[#232F4B] bg-[#05070E] p-5 text-center font-mono-num">
            <div className="text-xs text-[#94A3B8]">Estimated Isolated Liquidation Price</div>
            <div className="mt-2 text-2xl font-bold text-[#F59E0B]">${formatPrice(liqPrice)}</div>
          </div>
        </TerminalCard>
      )}

      {activeTool === 'BREAKEVEN' && (
        <TerminalCard className="grid gap-4 p-5 md:grid-cols-2">
          <div className="space-y-3">
            <div className="flex gap-2">
              {(['LONG', 'SHORT'] as const).map((s) => (
                <button key={s} type="button" onClick={() => setSide(s)} className={`flex-1 rounded-lg py-2 text-xs font-bold ${side === s ? 'bg-[var(--accent)] text-white' : 'bg-[#05070E] text-[#94A3B8]'}`}>{s}</button>
              ))}
            </div>
            <div><label className="text-xs text-[#94A3B8]">Entry Price</label><input type="number" step="any" value={entry} onChange={(e) => setEntry(Number(e.target.value))} className={inputCls} /></div>
          </div>
          <div className="flex flex-col justify-center rounded-xl border border-[#232F4B] bg-[#05070E] p-5 text-center font-mono-num">
            <div className="text-xs text-[#94A3B8]">Fee-Adjusted Break-Even Price (0.08% Round Trip)</div>
            <div className="mt-2 text-2xl font-bold text-[#00D084]">${formatPrice(bePrice)}</div>
          </div>
        </TerminalCard>
      )}

      {activeTool === 'FIB' && (
        <TerminalCard className="grid gap-4 p-5 md:grid-cols-2">
          <div className="space-y-3">
            <div className="flex gap-2">
              {(['UP', 'DOWN'] as const).map((t) => (
                <button key={t} type="button" onClick={() => setFibTrend(t)} className={`flex-1 rounded-lg py-2 text-xs font-bold ${fibTrend === t ? 'bg-[var(--accent)] text-white' : 'bg-[#05070E] text-[#94A3B8]'}`}>{t}TREND</button>
              ))}
            </div>
            <div><label className="text-xs text-[#94A3B8]">Swing High</label><input type="number" step="any" value={fibHigh} onChange={(e) => setFibHigh(Number(e.target.value))} className={inputCls} /></div>
            <div><label className="text-xs text-[#94A3B8]">Swing Low</label><input type="number" step="any" value={fibLow} onChange={(e) => setFibLow(Number(e.target.value))} className={inputCls} /></div>
          </div>
          <div className="space-y-1.5 rounded-xl border border-[#232F4B] bg-[#05070E] p-4 font-mono-num text-xs">
            {fibLevels.map((l) => (
              <div key={l.label} className="flex justify-between border-b border-[#232F4B]/40 py-1 last:border-0">
                <span className="text-[#F59E0B]">{l.label}</span>
                <span>${formatPrice(l.price)}</span>
              </div>
            ))}
          </div>
        </TerminalCard>
      )}

      {activeTool === 'PIVOTS' && (
        <TerminalCard className="grid gap-4 p-5 md:grid-cols-2">
          <div className="space-y-3">
            <div><label className="text-xs text-[#94A3B8]">Previous High</label><input type="number" step="any" value={pivHigh} onChange={(e) => setPivHigh(Number(e.target.value))} className={inputCls} /></div>
            <div><label className="text-xs text-[#94A3B8]">Previous Low</label><input type="number" step="any" value={pivLow} onChange={(e) => setPivLow(Number(e.target.value))} className={inputCls} /></div>
            <div><label className="text-xs text-[#94A3B8]">Previous Close</label><input type="number" step="any" value={pivClose} onChange={(e) => setPivClose(Number(e.target.value))} className={inputCls} /></div>
          </div>
          <div className="space-y-1.5 rounded-xl border border-[#232F4B] bg-[#05070E] p-4 font-mono-num text-xs">
            {[
              { k: 'R3', v: pivLevels.r3, c: 'text-[#FF4D67]' },
              { k: 'R2', v: pivLevels.r2, c: 'text-[#FF4D67]' },
              { k: 'R1', v: pivLevels.r1, c: 'text-[#FF4D67]' },
              { k: 'PIVOT (PP)', v: pivLevels.pp, c: 'text-[var(--accent-light)]' },
              { k: 'S1', v: pivLevels.s1, c: 'text-[#00D084]' },
              { k: 'S2', v: pivLevels.s2, c: 'text-[#00D084]' },
              { k: 'S3', v: pivLevels.s3, c: 'text-[#00D084]' },
            ].map((row) => (
              <div key={row.k} className="flex justify-between py-1">
                <span className={row.c}>{row.k}</span>
                <span>${formatPrice(row.v)}</span>
              </div>
            ))}
          </div>
        </TerminalCard>
      )}

      {activeTool === 'VOLATILITY' && (
        <TerminalCard className="grid gap-4 p-5 sm:grid-cols-2 lg:grid-cols-4 font-mono-num">
          <div className="rounded-xl border border-[#232F4B] bg-[#05070E] p-3"><div className="text-[10px] text-[#64748B]">Symbol</div><div className="text-base font-bold">{selectedSymbol}</div></div>
          <div className="rounded-xl border border-[#232F4B] bg-[#05070E] p-3"><div className="text-[10px] text-[#64748B]">Annualized Vol</div><div className="text-base font-bold text-[#F59E0B]">{volSnap.volatilityAnnualizedPct.toFixed(1)}%</div></div>
          <div className="rounded-xl border border-[#232F4B] bg-[#05070E] p-3"><div className="text-[10px] text-[#64748B]">ATR (14)</div><div className="text-base font-bold">${formatPrice(volSnap.atr14)}</div></div>
          <div className="rounded-xl border border-[#232F4B] bg-[#05070E] p-3"><div className="text-[10px] text-[#64748B]">Bollinger Spread</div><div className="text-base font-bold text-[#38BDF8]">{(((volSnap.bbUpper - volSnap.bbLower) / Math.max(1, volSnap.bbMiddle)) * 100).toFixed(2)}%</div></div>
        </TerminalCard>
      )}

      {activeTool === 'CORRELATION' && (
        <TerminalCard className="overflow-x-auto p-4">
          {corrLoading || !corrMatrix ? (
            <p className="text-xs text-[#94A3B8]">Computing Pearson correlation matrix from live 1h klines...</p>
          ) : (
            <table className="w-full text-center font-mono-num text-xs">
              <thead>
                <tr>
                  <th className="p-2 text-left text-[#64748B]">Pair</th>
                  {corrMatrix.symbols.map((s) => (
                    <th key={s} className="p-2 text-[#94A3B8]">{s.replace('USDT', '')}</th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {corrMatrix.symbols.map((sym, i) => (
                  <tr key={sym} className="border-t border-[#232F4B]/60">
                    <td className="p-2 text-left font-bold text-[#F8FAFC]">{sym.replace('USDT', '')}</td>
                    {corrMatrix.grid[i].map((val, j) => (
                      <td
                        key={j}
                        className="p-2"
                        style={{
                          backgroundColor:
                            val >= 0.7 ? 'rgba(0, 208, 132, 0.16)' : val <= -0.3 ? 'rgba(255, 77, 103, 0.16)' : 'transparent',
                        }}
                      >
                        {val.toFixed(2)}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </TerminalCard>
      )}

      {activeTool === 'FUNDING' && (
        <TerminalCard className="overflow-x-auto p-4">
          <table className="w-full text-left text-xs font-mono-num">
            <thead>
              <tr className="border-b border-[#232F4B] text-[10px] text-[#64748B] uppercase">
                <th className="py-2">Contract</th>
                <th className="py-2">8h Rate</th>
                <th className="py-2">Est. Annualized APR</th>
                <th className="py-2">Bias</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#232F4B]/60">
              {[...tickers]
                .sort((a, b) => Math.abs(b.fundingRate) - Math.abs(a.fundingRate))
                .slice(0, 20)
                .map((t) => {
                  const apr = t.fundingRate * 3 * 365 * 100;
                  return (
                    <tr key={t.symbol}>
                      <td className="py-2 font-sans font-bold text-[#F8FAFC]">{t.symbol}</td>
                      <td className={t.fundingRate >= 0 ? 'py-2 text-[#00D084]' : 'py-2 text-[#FF4D67]'}>
                        {(t.fundingRate * 100).toFixed(4)}%
                      </td>
                      <td className="py-2">{apr.toFixed(2)}%</td>
                      <td className="py-2 font-sans text-[#94A3B8]">
                        {t.fundingRate >= 0 ? 'Longs pay Shorts' : 'Shorts pay Longs'}
                      </td>
                    </tr>
                  );
                })}
            </tbody>
          </table>
        </TerminalCard>
      )}

      {activeTool === 'ALERTS' && (
        <div className="grid gap-4 md:grid-cols-2">
          <TerminalCard className="space-y-3 p-4">
            <h3 className="text-xs font-bold text-[#F8FAFC] uppercase">Create Price Alert</h3>
            <div>
              <label className="text-xs text-[#94A3B8]">Symbol</label>
              <input value={alertSymbol} onChange={(e) => setAlertSymbol(e.target.value.toUpperCase())} className={inputCls} />
            </div>
            <div className="flex gap-2">
              {(['ABOVE', 'BELOW'] as const).map((c) => (
                <button key={c} type="button" onClick={() => setAlertCond(c)} className={`flex-1 rounded-lg py-2 text-xs font-bold ${alertCond === c ? 'bg-[var(--accent)] text-white' : 'bg-[#05070E] text-[#94A3B8]'}`}>{c}</button>
              ))}
            </div>
            <div>
              <label className="text-xs text-[#94A3B8]">Target Price (USDT)</label>
              <input type="number" step="any" value={alertPrice} onChange={(e) => setAlertPrice(Number(e.target.value))} className={inputCls} />
            </div>
            <button
              type="button"
              onClick={() => addPriceAlert(alertSymbol, alertCond, alertPrice)}
              className="w-full rounded-xl bg-[var(--accent)] py-2.5 text-xs font-bold text-white"
            >
              Save Alert
            </button>
          </TerminalCard>

          <TerminalCard className="space-y-2 p-4">
            <h3 className="text-xs font-bold text-[#F8FAFC] uppercase">Configured Alerts ({priceAlerts.length})</h3>
            {priceAlerts.length === 0 ? (
              <p className="text-xs text-[#94A3B8]">No price alerts active.</p>
            ) : (
              priceAlerts.map((a) => (
                <div key={a.id} className="flex items-center justify-between rounded-lg border border-[#232F4B] bg-[#05070E] p-2.5 text-xs">
                  <div>
                    <span className="font-bold text-[#F8FAFC]">{a.symbol}</span>{' '}
                    <span className="text-[#94A3B8]">{a.condition} ${formatPrice(a.targetPrice)}</span>
                  </div>
                  <div className="flex items-center gap-2">
                    <StatusPill label={a.active ? 'ARMED' : 'TRIGGERED'} tone={a.active ? 'accent' : 'profit'} />
                    <button type="button" onClick={() => deletePriceAlert(a.id)} className="text-[#FF4D67]">✕</button>
                  </div>
                </div>
              ))
            )}
          </TerminalCard>
        </div>
      )}

      {activeTool === 'CALENDAR' && (
        <TerminalCard className="grid gap-3 p-5 sm:grid-cols-2">
          {[
            { name: 'Tokyo / Asia Session', hours: '00:00 – 09:00 UTC', focus: 'Range liquidity & funding resets' },
            { name: 'London / EU Session', hours: '07:00 – 16:00 UTC', focus: 'Volatility expansion & sweeps' },
            { name: 'New York Overlap', hours: '13:00 – 22:00 UTC', focus: 'Peak institutional USD-M volume' },
            { name: 'Binance 8h Funding Times', hours: '00:00 / 08:00 / 16:00 UTC', focus: 'Perpetual carry settlement' },
          ].map((s) => (
            <div key={s.name} className="rounded-xl border border-[#232F4B] bg-[#05070E] p-4">
              <div className="font-display text-sm font-bold text-[#F8FAFC]">{s.name}</div>
              <div className="mt-1 font-mono-num text-xs text-[var(--accent-light)]">{s.hours}</div>
              <p className="mt-1 text-xs text-[#94A3B8]">{s.focus}</p>
            </div>
          ))}
        </TerminalCard>
      )}

      {activeTool === 'JOURNAL' && (
        <div className="grid gap-4 md:grid-cols-2">
          <TerminalCard className="space-y-3 p-4">
            <h3 className="text-xs font-bold text-[#F8FAFC] uppercase">Log Trade Reflection</h3>
            <div className="grid grid-cols-2 gap-2">
              <input value={jSymbol} onChange={(e) => setJSymbol(e.target.value.toUpperCase())} className={inputCls} placeholder="Symbol" />
              <select value={jSide} onChange={(e) => setJSide(e.target.value as any)} className={inputCls}>
                <option value="LONG">LONG</option>
                <option value="SHORT">SHORT</option>
              </select>
            </div>
            <div className="grid grid-cols-2 gap-2">
              <input value={jTag} onChange={(e) => setJTag(e.target.value)} className={inputCls} placeholder="Setup Tag" />
              <select value={jEmotion} onChange={(e) => setJEmotion(e.target.value as any)} className={inputCls}>
                <option value="DISCIPLINED">DISCIPLINED</option>
                <option value="CONFIDENT">CONFIDENT</option>
                <option value="CAUTIOUS">CAUTIOUS</option>
                <option value="FOMO">FOMO</option>
              </select>
            </div>
            <input type="number" value={jPnl} onChange={(e) => setJPnl(Number(e.target.value))} className={inputCls} placeholder="Net PnL USDT" />
            <textarea rows={3} value={jNotes} onChange={(e) => setJNotes(e.target.value)} className={inputCls} placeholder="Execution notes & lessons..." />
            <button
              type="button"
              onClick={() => {
                addJournalEntry({ symbol: jSymbol, side: jSide, setupTag: jTag, emotion: jEmotion, pnlUsdt: jPnl, notes: jNotes });
                setJNotes('');
              }}
              className="w-full rounded-xl bg-[var(--accent)] py-2.5 text-xs font-bold text-white"
            >
              Add Journal Entry
            </button>
          </TerminalCard>

          <TerminalCard className="space-y-2.5 p-4">
            <h3 className="text-xs font-bold text-[#F8FAFC] uppercase">Recent Journal ({journalEntries.length})</h3>
            {journalEntries.length === 0 ? (
              <p className="text-xs text-[#94A3B8]">No journal logs yet.</p>
            ) : (
              journalEntries.map((j) => (
                <div key={j.id} className="rounded-xl border border-[#232F4B] bg-[#05070E] p-3 text-xs">
                  <div className="flex items-center justify-between">
                    <div className="flex items-center gap-2">
                      <span className="font-bold text-[#F8FAFC]">{j.symbol}</span>
                      <StatusPill label={j.side} tone={j.side === 'LONG' ? 'profit' : 'loss'} />
                      <StatusPill label={j.emotion} tone="neutral" />
                    </div>
                    <div className="flex items-center gap-2 font-mono-num">
                      <span className={j.pnlUsdt >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'}>
                        {j.pnlUsdt >= 0 ? '+' : ''}${j.pnlUsdt}
                      </span>
                      <button type="button" onClick={() => deleteJournalEntry(j.id)} className="text-[#FF4D67]">✕</button>
                    </div>
                  </div>
                  <div className="mt-1 text-[11px] text-[#94A3B8]">{j.setupTag} — {j.notes || 'No notes'}</div>
                  <div className="mt-1 text-[10px] text-[#64748B]">{formatDateTime(j.createdAt)}</div>
                </div>
              ))
            )}
          </TerminalCard>
        </div>
      )}
    </div>
  );
};
