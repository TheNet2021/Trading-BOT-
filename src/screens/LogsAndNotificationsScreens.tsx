import React, { useState } from 'react';
import { Bell, CheckCheck, History, BrainCircuit, Trash2 } from 'lucide-react';
import { useTrading } from '../store/TradingContext';
import { formatCurrency, formatDateTime, formatPrice, formatQty } from '../domain/priceFormatter';
import { EmptyStatePanel, SectionHeaderRow, SegmentedTabRow, StatusPill, TerminalCard } from '../components/FintechPrimitives';

export const NotificationsScreen: React.FC = () => {
  const { notifications, markAllNotificationsRead, clearNotifications } = useTrading();
  const [cat, setCat] = useState<'ALL' | 'TRADE' | 'AI' | 'RISK' | 'ALERT' | 'SYSTEM'>('ALL');

  const items = cat === 'ALL' ? notifications : notifications.filter((n) => n.category === cat);

  return (
    <div className="space-y-4">
      <SectionHeaderRow
        title="Notifications Center"
        subtitle="Trade fills, risk circuit breakers, price alerts, and system events"
        action={
          <div className="flex gap-2">
            <button
              type="button"
              onClick={markAllNotificationsRead}
              className="inline-flex items-center gap-1 rounded-lg border border-[#232F4B] bg-[#0A0E19] px-3 py-1.5 text-xs font-semibold text-[#F8FAFC]"
            >
              <CheckCheck className="h-3.5 w-3.5 text-[#00D084]" /> Mark Read
            </button>
            <button
              type="button"
              onClick={clearNotifications}
              className="inline-flex items-center gap-1 rounded-lg border border-[#232F4B] bg-[#0A0E19] px-3 py-1.5 text-xs font-semibold text-[#FF4D67]"
            >
              <Trash2 className="h-3.5 w-3.5" /> Clear
            </button>
          </div>
        }
      />

      <SegmentedTabRow
        tabs={[
          { id: 'ALL', label: `All (${notifications.length})` },
          { id: 'TRADE', label: 'Trades' },
          { id: 'AI', label: 'AI' },
          { id: 'RISK', label: 'Risk' },
          { id: 'ALERT', label: 'Alerts' },
          { id: 'SYSTEM', label: 'System' },
        ]}
        activeId={cat}
        onChange={(id) => setCat(id as any)}
      />

      {items.length === 0 ? (
        <EmptyStatePanel
          icon={<Bell className="h-5 w-5" />}
          title="No Notifications"
          description="You are all caught up across trade executions, risk checks, and alerts."
        />
      ) : (
        <div className="space-y-2">
          {items.map((n) => (
            <TerminalCard key={n.id} className={`p-3.5 ${!n.read ? 'border-[var(--accent)]/60' : ''}`}>
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <StatusPill
                    label={n.category}
                    tone={
                      n.severity === 'CRITICAL' || n.severity === 'WARNING'
                        ? 'warning'
                        : n.severity === 'SUCCESS'
                        ? 'profit'
                        : 'accent'
                    }
                  />
                  <span className="text-xs font-bold text-[#F8FAFC]">{n.title}</span>
                </div>
                <span className="font-mono-num text-[10px] text-[#64748B]">{formatDateTime(n.timestamp)}</span>
              </div>
              <p className="mt-1.5 text-xs text-[#94A3B8]">{n.message}</p>
            </TerminalCard>
          ))}
        </div>
      )}
    </div>
  );
};

export const TradingHistoryScreen: React.FC = () => {
  const { tradeHistory, settings } = useTrading();
  const [modeFilter, setModeFilter] = useState<'ALL' | 'PAPER' | 'TESTNET' | 'LIVE'>('ALL');
  const list = modeFilter === 'ALL' ? tradeHistory : tradeHistory.filter((t) => t.mode === modeFilter);

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <SectionHeaderRow title="Trading History & Fills" subtitle="Complete execution ledger across Paper, Testnet & Live" />
        <SegmentedTabRow
          tabs={[
            { id: 'ALL', label: 'All' },
            { id: 'PAPER', label: 'Paper' },
            { id: 'TESTNET', label: 'Testnet' },
            { id: 'LIVE', label: 'Live' },
          ]}
          activeId={modeFilter}
          onChange={(id) => setModeFilter(id as any)}
        />
      </div>

      {list.length === 0 ? (
        <EmptyStatePanel
          icon={<History className="h-5 w-5" />}
          title="No Historical Fills"
          description="Executed trades and closed positions will appear in this audit ledger."
        />
      ) : (
        <TerminalCard className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead>
              <tr className="border-b border-[#232F4B] bg-[#05070E] text-[10px] text-[#64748B] uppercase">
                <th className="px-3 py-2.5">Contract</th>
                <th className="px-3 py-2.5">Side / Action</th>
                <th className="px-3 py-2.5">Mode</th>
                <th className="px-3 py-2.5">Qty</th>
                <th className="px-3 py-2.5">Entry / Exit</th>
                <th className="px-3 py-2.5">Realized PnL</th>
                <th className="px-3 py-2.5">Timestamp</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#232F4B]/60 font-mono-num">
              {list.map((t) => (
                <tr key={t.id}>
                  <td className="px-3 py-2.5 font-sans font-bold text-[#F8FAFC]">{t.symbol}</td>
                  <td className="px-3 py-2.5">
                    <StatusPill label={`${t.side} • ${t.action}`} tone={t.side === 'LONG' ? 'profit' : 'loss'} />
                  </td>
                  <td className="px-3 py-2.5 font-sans text-[#94A3B8]">{t.mode}</td>
                  <td className="px-3 py-2.5">{formatQty(t.quantity)}</td>
                  <td className="px-3 py-2.5">
                    {formatPrice(t.entryPrice)} {t.exitPrice ? `→ ${formatPrice(t.exitPrice)}` : ''}
                  </td>
                  <td className={`px-3 py-2.5 font-bold ${t.realizedPnl >= 0 ? 'text-[#00D084]' : 'text-[#FF4D67]'}`}>
                    {t.realizedPnl >= 0 ? '+' : ''}
                    {formatCurrency(t.realizedPnl, settings.currency)}
                  </td>
                  <td className="px-3 py-2.5 text-[#64748B]">{formatDateTime(t.timestamp)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </TerminalCard>
      )}
    </div>
  );
};

export const AiDecisionLogsScreen: React.FC = () => {
  const { aiDecisions } = useTrading();
  return (
    <div className="space-y-4">
      <SectionHeaderRow title="AI Decision Audit Logs" subtitle="Structured Gemini Quant Engine reasoning, gates & outcomes" />
      {aiDecisions.length === 0 ? (
        <EmptyStatePanel
          icon={<BrainCircuit className="h-5 w-5" />}
          title="No AI Decisions Yet"
          description="Trigger a market scan or start the Autonomous Engine to inspect AI decisions here."
        />
      ) : (
        <div className="space-y-3">
          {aiDecisions.map((d) => (
            <TerminalCard key={d.id} className="p-4">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <span className="font-display text-sm font-bold text-[#F8FAFC]">{d.symbol}</span>
                  <StatusPill
                    label={d.action}
                    tone={d.action === 'OPEN_LONG' ? 'profit' : d.action === 'OPEN_SHORT' ? 'loss' : 'neutral'}
                  />
                  <StatusPill label={`${d.confidence}%`} tone="accent" />
                  <StatusPill label={d.gateStatus} tone={d.gateStatus === 'GATE_PASSED' ? 'profit' : 'warning'} />
                </div>
                <span className="font-mono-num text-[11px] text-[#64748B]">{formatDateTime(d.timestamp)}</span>
              </div>
              <p className="mt-2 text-xs text-[#94A3B8]">{d.rationale}</p>
              <div className="mt-2 flex flex-wrap gap-4 font-mono-num text-[11px] text-[#64748B]">
                <span>Entry ${formatPrice(d.entryPrice)}</span>
                <span>SL ${formatPrice(d.stopLoss)}</span>
                <span>TP ${formatPrice(d.takeProfit)}</span>
                <span>Model: {d.modelUsed}</span>
                <span>Executed: {d.executed ? 'YES' : 'NO'}</span>
              </div>
            </TerminalCard>
          ))}
        </div>
      )}
    </div>
  );
};
