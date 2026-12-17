import React, { useState } from 'react';
import { MarketTrade, OrderBookLevel } from '../types/trading';
import { formatPrice, formatQty, formatTimeShort } from '../domain/priceFormatter';
import { SegmentedTabRow, TerminalCard } from './FintechPrimitives';

export const OrderBookAndTradesView: React.FC<{
  bids: OrderBookLevel[];
  asks: OrderBookLevel[];
  recentTrades: MarketTrade[];
  onSelectPrice?: (price: number) => void;
}> = ({ bids, asks, recentTrades, onSelectPrice }) => {
  const [tab, setTab] = useState<'BOOK' | 'TRADES'>('BOOK');

  const topAsks = asks.slice(0, 10).reverse();
  const topBids = bids.slice(0, 10);
  const maxAskQty = Math.max(1e-6, ...topAsks.map((a) => a.quantity));
  const maxBidQty = Math.max(1e-6, ...topBids.map((b) => b.quantity));

  const bestAsk = asks[0]?.price ?? 0;
  const bestBid = bids[0]?.price ?? 0;
  const spread = bestAsk > 0 && bestBid > 0 ? bestAsk - bestBid : 0;

  return (
    <TerminalCard className="p-3">
      <div className="mb-2.5 flex items-center justify-between gap-2">
        <span className="text-xs font-bold tracking-wide text-[#F8FAFC] uppercase">Depth & Tape</span>
        <SegmentedTabRow
          tabs={[
            { id: 'BOOK', label: 'Order Book' },
            { id: 'TRADES', label: 'Trades' },
          ]}
          activeId={tab}
          onChange={(id) => setTab(id as 'BOOK' | 'TRADES')}
        />
      </div>

      {tab === 'BOOK' ? (
        <div className="space-y-1 text-[11px] font-mono-num">
          <div className="flex justify-between pb-1 text-[10px] font-semibold text-[#64748B] uppercase">
            <span>Price (USDT)</span>
            <span>Size</span>
          </div>
          {topAsks.map((ask, i) => {
            const pct = Math.min(100, (ask.quantity / maxAskQty) * 100);
            return (
              <div
                key={`a_${i}`}
                onClick={() => onSelectPrice?.(ask.price)}
                className="relative flex cursor-pointer items-center justify-between rounded px-1.5 py-0.5 hover:bg-[#101626]"
              >
                <div
                  className="pointer-events-none absolute inset-y-0 right-0 rounded bg-[#FF4D67]/12"
                  style={{ width: `${pct}%` }}
                />
                <span className="relative z-10 text-[#FF4D67]">{formatPrice(ask.price)}</span>
                <span className="relative z-10 text-[#F8FAFC]">{formatQty(ask.quantity)}</span>
              </div>
            );
          })}
          <div className="my-1.5 flex items-center justify-between rounded border border-[#232F4B] bg-[#05070E] px-2 py-1 text-[10px]">
            <span className="text-[#94A3B8]">Spread</span>
            <span className="text-[#F8FAFC]">{formatPrice(spread)}</span>
          </div>
          {topBids.map((bid, i) => {
            const pct = Math.min(100, (bid.quantity / maxBidQty) * 100);
            return (
              <div
                key={`b_${i}`}
                onClick={() => onSelectPrice?.(bid.price)}
                className="relative flex cursor-pointer items-center justify-between rounded px-1.5 py-0.5 hover:bg-[#101626]"
              >
                <div
                  className="pointer-events-none absolute inset-y-0 right-0 rounded bg-[#00D084]/12"
                  style={{ width: `${pct}%` }}
                />
                <span className="relative z-10 text-[#00D084]">{formatPrice(bid.price)}</span>
                <span className="relative z-10 text-[#F8FAFC]">{formatQty(bid.quantity)}</span>
              </div>
            );
          })}
        </div>
      ) : (
        <div className="max-h-[340px] space-y-1 overflow-y-auto text-[11px] font-mono-num">
          <div className="flex justify-between pb-1 text-[10px] font-semibold text-[#64748B] uppercase">
            <span>Price</span>
            <span>Qty</span>
            <span>Time</span>
          </div>
          {recentTrades.map((t) => (
            <div
              key={t.id}
              onClick={() => onSelectPrice?.(t.price)}
              className="flex cursor-pointer items-center justify-between rounded px-1.5 py-0.5 hover:bg-[#101626]"
            >
              <span className={t.isBuyerMaker ? 'text-[#FF4D67]' : 'text-[#00D084]'}>
                {formatPrice(t.price)}
              </span>
              <span className="text-[#F8FAFC]">{formatQty(t.quantity)}</span>
              <span className="text-[#64748B]">{formatTimeShort(t.time)}</span>
            </div>
          ))}
        </div>
      )}
    </TerminalCard>
  );
};
