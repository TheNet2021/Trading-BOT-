import React from 'react';
import { CheckCircle2, AlertTriangle } from 'lucide-react';
import { OrderEligibilityResult } from '../types/trading';
import { formatCurrency, formatQty } from '../domain/priceFormatter';
import { MetricKeyValueRow, StatusPill, TerminalCard } from './FintechPrimitives';

export const OrderEligibilityPanel: React.FC<{ eligibility: OrderEligibilityResult }> = ({ eligibility }) => (
  <TerminalCard className="p-3.5">
    <div className="mb-2 flex items-center justify-between">
      <div className="flex items-center gap-2">
        {eligibility.eligible ? (
          <CheckCircle2 className="h-4 w-4 text-[#00D084]" />
        ) : (
          <AlertTriangle className="h-4 w-4 text-[#F59E0B]" />
        )}
        <span className="text-xs font-bold tracking-wide text-[#F8FAFC] uppercase">
          Order Eligibility ({eligibility.symbol})
        </span>
      </div>
      <StatusPill
        label={eligibility.eligible ? 'ELIGIBLE' : 'BLOCKED'}
        tone={eligibility.eligible ? 'profit' : 'warning'}
      />
    </div>
    <MetricKeyValueRow label="Available Margin" value={formatCurrency(eligibility.availableBalance)} />
    <MetricKeyValueRow label="Min Binance Notional" value={formatCurrency(eligibility.minNotionalRequired)} />
    <MetricKeyValueRow
      label={`Min Margin @ ${eligibility.leverageUsed}x`}
      value={formatCurrency(eligibility.minMarginRequired)}
    />
    <MetricKeyValueRow label="Suggested Safe Qty" value={`${formatQty(eligibility.suggestedQuantity)}`} />
    {!eligibility.eligible && eligibility.reasons.length > 0 && (
      <div className="mt-2 rounded-lg border border-[#F59E0B]/30 bg-[#F59E0B]/10 p-2 text-[11px] text-[#F59E0B]">
        {eligibility.reasons[0]}
      </div>
    )}
  </TerminalCard>
);
