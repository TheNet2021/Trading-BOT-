import React, { useMemo } from 'react';
import { ArrowLeft, Star, TrendingUp, TrendingDown } from 'lucide-react';
import { useTrading } from '../store/TradingContext';
import { analyzeTechnicalSnapshot } from '../domain/technicalIndicators';
import { formatPct, formatPrice, formatVolume } from '../domain/priceFormatter';
import { ProCandlestickChart } from '../components/ProCandlestickChart';
import { MetricKeyValueRow, StatusPill, TerminalCard } from '../components/FintechPrimitives';

export const CoinDetailScreen: React.FC = () => {
  const {
    selectedSymbol,
    selectedTimeframe,
    setSelectedTimeframe,
    tickers,
    candles,
    watchlist,
    toggleWatchlist,
    navigate,
    openTradeWithDraft,
  } = useTrading();

  const ticker = tickers.find((t) => t.symbol === selectedSymbol);
  const snap = useMemo(() => analyzeTechnicalSnapshot(selectedSymbol, candles), [selectedSymbol, candles]);
  const starred = watchlist.includes(selectedSymbol);

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <button
            type="button"
            onClick={() => navigate('markets')}
            className="rounded-lg border border-[#232F4B] bg-[#0A0E19] p-2 text-[#94A3B8] hover:text-white"
          >
            <ArrowLeft className="h-4 w-4" />
          </button>
          <div>
            <div className="flex items-center gap-2">
              <h1 className="font-display text-xl font-bold text-[#F8FAFC]">{selectedSymbol}</h1>
              <button type="button" onClick={() => toggleWatchlist(selectedSymbol)}>
                <Star className={`h-4 w-4 ${starred ? 'fill-[#F59E0B] text-[#F59E0B]' : 'text-[#64748B]'}`} />
              </button>
              <StatusPill
                label={snap.trendLabel.replace('_', ' ')}
                tone={snap.quantScore >= 20 ? 'profit' : snap.quantScore <= -20 ? 'loss' : 'neutral'}
              />
            </div>
            <div className="mt-0.5 flex items-center gap-3 text-xs font-mono-num">
              <span className="text-base font-bold text-[#F8FAFC]">
                ${formatPrice(ticker?.lastPrice || snap.price)}
              </span>
              {ticker && (
                <span className={ticker.priceChangePercent >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'}>
                  {formatPct(ticker.priceChangePercent)}
                </span>
              )}
              {ticker && <span className="text-[#94A3B8]">Vol {formatVolume(ticker.quoteVolume)}</span>}
            </div>
          </div>
        </div>

        <div className="flex gap-2">
          <button
            type="button"
            onClick={() => openTradeWithDraft({ symbol: selectedSymbol, side: 'LONG' })}
            className="inline-flex items-center gap-1.5 rounded-lg bg-[#00D084] px-4 py-2 text-xs font-bold text-[#05070E]"
          >
            <TrendingUp className="h-4 w-4" /> Long {selectedSymbol}
          </button>
          <button
            type="button"
            onClick={() => openTradeWithDraft({ symbol: selectedSymbol, side: 'SHORT' })}
            className="inline-flex items-center gap-1.5 rounded-lg bg-[#FF4D67] px-4 py-2 text-xs font-bold text-white"
          >
            <TrendingDown className="h-4 w-4" /> Short {selectedSymbol}
          </button>
        </div>
      </div>

      <ProCandlestickChart
        symbol={selectedSymbol}
        candles={candles}
        timeframe={selectedTimeframe}
        onTimeframeChange={setSelectedTimeframe}
        height={400}
      />

      <div className="grid gap-4 md:grid-cols-3">
        <TerminalCard className="p-4">
          <h3 className="mb-2 text-xs font-bold text-[#F8FAFC] uppercase">Trend & Moving Averages</h3>
          <MetricKeyValueRow label="Quant Score" value={`${snap.quantScore} / 100`} />
          <MetricKeyValueRow label="EMA 9" value={formatPrice(snap.ema9)} />
          <MetricKeyValueRow label="EMA 21" value={formatPrice(snap.ema21)} />
          <MetricKeyValueRow label="EMA 50" value={formatPrice(snap.ema50)} />
          <MetricKeyValueRow label="Session VWAP" value={formatPrice(snap.vwap)} />
        </TerminalCard>

        <TerminalCard className="p-4">
          <h3 className="mb-2 text-xs font-bold text-[#F8FAFC] uppercase">Momentum & Volatility</h3>
          <MetricKeyValueRow label="RSI (14)" value={snap.rsi14.toFixed(2)} />
          <MetricKeyValueRow label="ADX (14)" value={snap.adx14.toFixed(2)} />
          <MetricKeyValueRow label="MACD Hist" value={snap.macdHist.toFixed(5)} />
          <MetricKeyValueRow label="ATR (14)" value={formatPrice(snap.atr14)} />
          <MetricKeyValueRow label="Ann. Volatility" value={`${snap.volatilityAnnualizedPct.toFixed(1)}%`} />
        </TerminalCard>

        <TerminalCard className="p-4">
          <h3 className="mb-2 text-xs font-bold text-[#F8FAFC] uppercase">Structure & Bands</h3>
          <MetricKeyValueRow label="Resistance (30 bar)" value={formatPrice(snap.resistance)} valueClassName="text-[#FF4D67]" />
          <MetricKeyValueRow label="Support (30 bar)" value={formatPrice(snap.support)} valueClassName="text-[#00D084]" />
          <MetricKeyValueRow label="Bollinger Upper" value={formatPrice(snap.bbUpper)} />
          <MetricKeyValueRow label="Bollinger Mid" value={formatPrice(snap.bbMiddle)} />
          <MetricKeyValueRow label="Bollinger Lower" value={formatPrice(snap.bbLower)} />
        </TerminalCard>
      </div>
    </div>
  );
};
