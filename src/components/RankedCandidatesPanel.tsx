import React from 'react';
import { ArrowUpRight } from 'lucide-react';
import { RankedCandidate } from '../types/trading';
import { formatPct, formatPrice, formatVolume } from '../domain/priceFormatter';
import { StatusPill, TerminalCard } from './FintechPrimitives';

export const RankedCandidatesPanel: React.FC<{
  candidates: RankedCandidate[];
  onSelectSymbol: (symbol: string) => void;
}> = ({ candidates, onSelectSymbol }) => {
  if (candidates.length === 0) {
    return (
      <TerminalCard className="p-4 text-center text-xs text-[#94A3B8]">
        Run <strong>Scan Markets Now</strong> to compute live quant scores and rank perpetual candidates.
      </TerminalCard>
    );
  }

  return (
    <TerminalCard className="overflow-hidden">
      <div className="overflow-x-auto">
        <table className="w-full text-left text-xs">
          <thead>
            <tr className="border-b border-[#232F4B] bg-[#05070E] text-[10px] font-semibold text-[#64748B] uppercase">
              <th className="px-3 py-2.5">Contract</th>
              <th className="px-3 py-2.5">Mark Price</th>
              <th className="px-3 py-2.5">24h</th>
              <th className="px-3 py-2.5">Quant</th>
              <th className="px-3 py-2.5">RSI / ADX</th>
              <th className="px-3 py-2.5">Bias</th>
              <th className="px-3 py-2.5">24h Vol</th>
              <th className="px-3 py-2.5 text-right">Action</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-[#232F4B]/60">
            {candidates.map((c) => {
              const bull = c.suggestedSide === 'LONG';
              return (
                <tr key={c.symbol} className="hover:bg-[#101626]/70">
                  <td className="px-3 py-2.5 font-semibold text-[#F8FAFC]">{c.symbol}</td>
                  <td className="px-3 py-2.5 font-mono-num text-[#F8FAFC]">{formatPrice(c.lastPrice)}</td>
                  <td
                    className={`px-3 py-2.5 font-mono-num ${
                      c.priceChangePercent >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'
                    }`}
                  >
                    {formatPct(c.priceChangePercent)}
                  </td>
                  <td className="px-3 py-2.5 font-mono-num font-bold text-[var(--accent-light)]">
                    {c.snapshot.quantScore > 0 ? `+${c.snapshot.quantScore}` : c.snapshot.quantScore}
                  </td>
                  <td className="px-3 py-2.5 font-mono-num text-[#94A3B8]">
                    {c.snapshot.rsi14.toFixed(0)} / {c.snapshot.adx14.toFixed(0)}
                  </td>
                  <td className="px-3 py-2.5">
                    <StatusPill label={c.suggestedSide} tone={bull ? 'profit' : 'loss'} />
                  </td>
                  <td className="px-3 py-2.5 font-mono-num text-[#94A3B8]">{formatVolume(c.quoteVolume)}</td>
                  <td className="px-3 py-2.5 text-right">
                    <button
                      type="button"
                      onClick={() => onSelectSymbol(c.symbol)}
                      className="inline-flex items-center gap-1 rounded-md border border-[#232F4B] bg-[#101626] px-2.5 py-1 text-[11px] font-semibold text-[#F8FAFC] hover:border-[var(--accent)]"
                    >
                      Trade <ArrowUpRight className="h-3 w-3" />
                    </button>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </TerminalCard>
  );
};
