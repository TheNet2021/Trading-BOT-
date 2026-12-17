import React from 'react';
import { Wallet, PieChart } from 'lucide-react';
import { useTrading } from '../store/TradingContext';
import { formatCurrency, formatPrice, formatQty } from '../domain/priceFormatter';
import {
  EmptyStatePanel,
  GlowHeroCard,
  SectionHeaderRow,
  StatusPill,
  TerminalCard,
} from '../components/FintechPrimitives';

export const PortfolioAssetScreen: React.FC = () => {
  const {
    mode,
    totalEquity,
    availableMargin,
    totalUnrealizedPnl,
    paperPositions,
    livePositions,
    liveAssets,
    equityHistory,
    closePosition,
    settings,
    navigate,
  } = useTrading();

  const positions =
    mode === 'PAPER'
      ? paperPositions.map((p) => ({
          id: p.id,
          symbol: p.symbol,
          side: p.side,
          qty: p.quantity,
          entry: p.entryPrice,
          mark: p.markPrice,
          margin: p.marginUsed,
          pnl: p.unrealizedPnl,
          lev: p.leverage,
        }))
      : livePositions.map((p) => ({
          id: p.symbol,
          symbol: p.symbol,
          side: p.side,
          qty: p.quantity,
          entry: p.entryPrice,
          mark: p.markPrice,
          margin: p.isolatedMargin || (p.quantity * p.markPrice) / Math.max(1, p.leverage),
          pnl: p.unrealizedPnl,
          lev: p.leverage,
        }));

  const usedMargin = Math.max(0, totalEquity - availableMargin - totalUnrealizedPnl);
  const availSlice = Math.max(1, availableMargin);
  const usedSlice = Math.max(0, usedMargin);
  const totalSlice = availSlice + usedSlice;
  const usedPct = (usedSlice / totalSlice) * 100;
  const radius = 44;
  const circ = 2 * Math.PI * radius;
  const usedArc = (usedPct / 100) * circ;

  // Equity SVG Curve
  const pts = equityHistory.slice(-40);
  const minEq = Math.min(...pts.map((p) => p.equity), totalEquity);
  const maxEq = Math.max(...pts.map((p) => p.equity), totalEquity + 1);
  const curvePath = pts
    .map((pt, i) => {
      const x = (i / Math.max(1, pts.length - 1)) * 480;
      const y = 110 - ((pt.equity - minEq) / Math.max(1, maxEq - minEq)) * 96;
      return `${i === 0 ? 'M' : 'L'} ${x.toFixed(1)} ${y.toFixed(1)}`;
    })
    .join(' ');

  return (
    <div className="space-y-5">
      <SectionHeaderRow
        title="Portfolio & Margin Allocation"
        subtitle={`Real-time ${mode} Futures vault, margin utilization, and equity curve`}
      />

      <div className="grid gap-4 lg:grid-cols-12">
        <GlowHeroCard className="p-5 lg:col-span-5">
          <div className="flex items-center justify-between">
            <div>
              <div className="text-xs font-semibold text-[#94A3B8] uppercase">Total Margin Equity</div>
              <div className="mt-1 font-mono-num text-2xl font-bold text-[#F8FAFC]">
                {formatCurrency(totalEquity, settings.currency)}
              </div>
              <div className="mt-3 space-y-1 text-xs">
                <div className="flex items-center gap-2">
                  <span className="h-2.5 w-2.5 rounded-full bg-[#00D084]" />
                  <span className="text-[#94A3B8]">Free Margin:</span>
                  <span className="font-mono-num font-bold text-[#F8FAFC]">
                    {formatCurrency(availableMargin, settings.currency)}
                  </span>
                </div>
                <div className="flex items-center gap-2">
                  <span className="h-2.5 w-2.5 rounded-full bg-[var(--accent)]" />
                  <span className="text-[#94A3B8]">In Positions:</span>
                  <span className="font-mono-num font-bold text-[#F8FAFC]">
                    {formatCurrency(usedMargin, settings.currency)}
                  </span>
                </div>
              </div>
            </div>

            {/* SVG Donut Chart */}
            <div className="relative flex h-28 w-28 items-center justify-center">
              <svg viewBox="0 0 110 110" className="h-28 w-28 -rotate-90">
                <circle cx="55" cy="55" r={radius} fill="none" stroke="#00D084" strokeWidth="12" strokeOpacity="0.85" />
                <circle
                  cx="55"
                  cy="55"
                  r={radius}
                  fill="none"
                  stroke="var(--accent)"
                  strokeWidth="12"
                  strokeDasharray={`${usedArc} ${circ}`}
                />
              </svg>
              <div className="absolute text-center">
                <div className="font-mono-num text-xs font-bold text-[#F8FAFC]">{usedPct.toFixed(0)}%</div>
                <div className="text-[9px] text-[#94A3B8]">USED</div>
              </div>
            </div>
          </div>
        </GlowHeroCard>

        <TerminalCard className="p-5 lg:col-span-7">
          <div className="mb-2 flex items-center justify-between">
            <span className="text-xs font-bold text-[#F8FAFC] uppercase">Equity Performance Curve</span>
            <span className="font-mono-num text-xs text-[#94A3B8]">{pts.length} snapshots</span>
          </div>
          <svg viewBox="0 0 480 120" className="h-28 w-full overflow-visible">
            <path d={curvePath} fill="none" stroke="var(--accent-light)" strokeWidth="2.4" strokeLinecap="round" />
          </svg>
        </TerminalCard>
      </div>

      {mode !== 'PAPER' && liveAssets.length > 0 && (
        <TerminalCard className="p-4">
          <h3 className="mb-3 text-xs font-bold text-[#F8FAFC] uppercase">Binance Futures Wallet Assets</h3>
          <div className="grid gap-3 sm:grid-cols-3">
            {liveAssets.map((a) => (
              <div key={a.asset} className="rounded-xl border border-[#232F4B] bg-[#05070E] p-3 text-xs font-mono-num">
                <div className="font-display text-sm font-bold text-[#F8FAFC]">{a.asset}</div>
                <div className="mt-1 text-[#94A3B8]">Wallet: {a.walletBalance.toFixed(2)}</div>
                <div className="text-[#00D084]">Available: {a.availableBalance.toFixed(2)}</div>
              </div>
            ))}
          </div>
        </TerminalCard>
      )}

      <div>
        <SectionHeaderRow title={`Active Positions (${positions.length})`} />
        {positions.length === 0 ? (
          <EmptyStatePanel
            icon={<PieChart className="h-5 w-5" />}
            title="Portfolio is 100% Liquid"
            description="No open futures exposure at this moment. Launch the Trade Terminal or start the AI Engine."
            action={
              <button
                type="button"
                onClick={() => navigate('trade')}
                className="inline-flex items-center gap-1.5 rounded-lg bg-[var(--accent)] px-4 py-2 text-xs font-bold text-white"
              >
                <Wallet className="h-3.5 w-3.5" /> Open Trade Terminal
              </button>
            }
          />
        ) : (
          <TerminalCard className="overflow-hidden">
            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs">
                <thead>
                  <tr className="border-b border-[#232F4B] bg-[#05070E] text-[10px] text-[#64748B] uppercase">
                    <th className="px-3 py-2.5">Contract</th>
                    <th className="px-3 py-2.5">Side</th>
                    <th className="px-3 py-2.5">Size</th>
                    <th className="px-3 py-2.5">Margin</th>
                    <th className="px-3 py-2.5">Entry</th>
                    <th className="px-3 py-2.5">Mark</th>
                    <th className="px-3 py-2.5">uPnL</th>
                    <th className="px-3 py-2.5 text-right">Close</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-[#232F4B]/60 font-mono-num">
                  {positions.map((p) => (
                    <tr key={p.id}>
                      <td className="px-3 py-2.5 font-sans font-bold text-[#F8FAFC]">{p.symbol}</td>
                      <td className="px-3 py-2.5">
                        <StatusPill label={`${p.side} ${p.lev}x`} tone={p.side === 'LONG' ? 'profit' : 'loss'} />
                      </td>
                      <td className="px-3 py-2.5">{formatQty(p.qty)}</td>
                      <td className="px-3 py-2.5">{formatCurrency(p.margin, settings.currency)}</td>
                      <td className="px-3 py-2.5">{formatPrice(p.entry)}</td>
                      <td className="px-3 py-2.5">{formatPrice(p.mark)}</td>
                      <td className={`px-3 py-2.5 font-bold ${p.pnl >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'}`}>
                        {p.pnl >= 0 ? '+' : ''}
                        {formatCurrency(p.pnl, settings.currency)}
                      </td>
                      <td className="px-3 py-2.5 text-right">
                        <button
                          type="button"
                          onClick={() => closePosition(p.symbol, p.id)}
                          className="rounded border border-[#FF4D67]/40 bg-[#FF4D67]/12 px-2.5 py-1 font-sans text-[11px] font-semibold text-[#FF4D67]"
                        >
                          Close Market
                        </button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </TerminalCard>
        )}
      </div>
    </div>
  );
};
