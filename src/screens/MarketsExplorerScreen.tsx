import React, { useMemo, useState } from 'react';
import { Search, Star, ArrowUpRight } from 'lucide-react';
import { useTrading } from '../store/TradingContext';
import { formatPct, formatPrice, formatVolume } from '../domain/priceFormatter';
import { SectionHeaderRow, SegmentedTabRow, TerminalCard } from '../components/FintechPrimitives';

export const MarketsExplorerScreen: React.FC = () => {
  const { tickers, watchlist, toggleWatchlist, navigate } = useTrading();
  const [search, setSearch] = useState('');
  const [filterTab, setFilterTab] = useState<'ALL' | 'GAINERS' | 'LOSERS' | 'FUNDING' | 'WATCHLIST'>('ALL');

  const rows = useMemo(() => {
    let list = [...tickers];
    if (search.trim()) {
      const q = search.trim().toUpperCase();
      list = list.filter((t) => t.symbol.includes(q));
    }
    if (filterTab === 'WATCHLIST') {
      list = list.filter((t) => watchlist.includes(t.symbol));
    } else if (filterTab === 'GAINERS') {
      list = [...list].sort((a, b) => b.priceChangePercent - a.priceChangePercent);
    } else if (filterTab === 'LOSERS') {
      list = [...list].sort((a, b) => a.priceChangePercent - b.priceChangePercent);
    } else if (filterTab === 'FUNDING') {
      list = [...list].sort((a, b) => Math.abs(b.fundingRate) - Math.abs(a.fundingRate));
    }
    return list.slice(0, 80);
  }, [tickers, search, filterTab, watchlist]);

  return (
    <div className="space-y-4">
      <SectionHeaderRow
        title="Markets Explorer"
        subtitle="Real-time Binance USD-M Perpetual contracts, 24h ranges, and funding rates"
      />

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="relative min-w-[240px] flex-1">
          <Search className="absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-[#64748B]" />
          <input
            type="text"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Search symbol (e.g. BTCUSDT, SOL, ETH)..."
            className="w-full rounded-xl border border-[#232F4B] bg-[#0A0E19] py-2 pl-9 pr-3 text-xs text-[#F8FAFC] outline-none focus:border-[var(--accent)]"
          />
        </div>

        <SegmentedTabRow
          tabs={[
            { id: 'ALL', label: 'All Volume' },
            { id: 'GAINERS', label: 'Top Gainers' },
            { id: 'LOSERS', label: 'Top Losers' },
            { id: 'FUNDING', label: 'Funding' },
            { id: 'WATCHLIST', label: `Watchlist (${watchlist.length})` },
          ]}
          activeId={filterTab}
          onChange={(id) => setFilterTab(id as any)}
        />
      </div>

      <TerminalCard className="overflow-hidden">
        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead>
              <tr className="border-b border-[#232F4B] bg-[#05070E] text-[10px] font-semibold text-[#64748B] uppercase">
                <th className="px-3 py-3">Contract</th>
                <th className="px-3 py-3">Mark Price</th>
                <th className="px-3 py-3">24h Change</th>
                <th className="px-3 py-3">24h High / Low</th>
                <th className="px-3 py-3">Funding (8h)</th>
                <th className="px-3 py-3">24h Quote Vol</th>
                <th className="px-3 py-3 text-right">Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#232F4B]/60">
              {rows.map((t) => {
                const starred = watchlist.includes(t.symbol);
                return (
                  <tr
                    key={t.symbol}
                    onClick={() => navigate('coin_detail', t.symbol)}
                    className="cursor-pointer hover:bg-[#101626]/70"
                  >
                    <td className="px-3 py-2.5">
                      <div className="flex items-center gap-2">
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            toggleWatchlist(t.symbol);
                          }}
                          className="text-[#64748B] hover:text-[#F59E0B]"
                        >
                          <Star className={`h-3.5 w-3.5 ${starred ? 'fill-[#F59E0B] text-[#F59E0B]' : ''}`} />
                        </button>
                        <span className="font-display font-bold text-[#F8FAFC]">{t.symbol}</span>
                      </div>
                    </td>
                    <td className="px-3 py-2.5 font-mono-num font-semibold text-[#F8FAFC]">
                      ${formatPrice(t.lastPrice)}
                    </td>
                    <td
                      className={`px-3 py-2.5 font-mono-num font-semibold ${
                        t.priceChangePercent >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'
                      }`}
                    >
                      {formatPct(t.priceChangePercent)}
                    </td>
                    <td className="px-3 py-2.5 font-mono-num text-[#94A3B8]">
                      {formatPrice(t.highPrice)} / {formatPrice(t.lowPrice)}
                    </td>
                    <td
                      className={`px-3 py-2.5 font-mono-num ${
                        t.fundingRate >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'
                      }`}
                    >
                      {(t.fundingRate * 100).toFixed(4)}%
                    </td>
                    <td className="px-3 py-2.5 font-mono-num text-[#F8FAFC]">{formatVolume(t.quoteVolume)}</td>
                    <td className="px-3 py-2.5 text-right">
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          navigate('trade', t.symbol);
                        }}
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
    </div>
  );
};
