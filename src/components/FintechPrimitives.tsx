import React from 'react';
import { ShieldCheck, Radio } from 'lucide-react';

export const TerminalCard: React.FC<{
  children: React.ReactNode;
  className?: string;
  onClick?: () => void;
}> = ({ children, className = '', onClick }) => (
  <div
    onClick={onClick}
    className={`rounded-xl border border-[#232F4B] bg-[#0A0E19] ${
      onClick ? 'cursor-pointer transition-colors hover:border-[#3B4E78]' : ''
    } ${className}`}
  >
    {children}
  </div>
);

export const GlowHeroCard: React.FC<{
  children: React.ReactNode;
  className?: string;
}> = ({ children, className = '' }) => (
  <div
    className={`relative overflow-hidden rounded-xl border border-[#3B4E78]/80 bg-gradient-to-br from-[#101626] via-[#0A0E19] to-[#080B14] shadow-[0_0_32px_-12px_var(--accent)] ${className}`}
  >
    <div
      className="pointer-events-none absolute -top-24 -right-24 h-52 w-52 rounded-full opacity-20 blur-3xl"
      style={{ background: 'var(--accent)' }}
    />
    <div className="relative z-10">{children}</div>
  </div>
);

export type PillTone = 'neutral' | 'profit' | 'loss' | 'warning' | 'accent';

const TONE_MAP: Record<PillTone, string> = {
  neutral: 'border-[#232F4B] bg-[#101626] text-[#94A3B8]',
  profit: 'border-[#00D084]/35 bg-[#00D084]/12 text-[#00D084]',
  loss: 'border-[#FF4D67]/35 bg-[#FF4D67]/12 text-[#FF4D67]',
  warning: 'border-[#F59E0B]/35 bg-[#F59E0B]/12 text-[#F59E0B]',
  accent: 'border-[var(--accent)]/40 bg-[var(--accent-muted)] text-[var(--accent-light)]',
};

export const StatusPill: React.FC<{
  label: string;
  tone?: PillTone;
  className?: string;
}> = ({ label, tone = 'neutral', className = '' }) => (
  <span
    className={`inline-flex items-center gap-1.5 rounded-md border px-2 py-0.5 text-[11px] font-semibold tracking-wide uppercase ${TONE_MAP[tone]} ${className}`}
  >
    {label}
  </span>
);

export const LiveStreamPill: React.FC<{ connected: boolean; source: string }> = ({ connected, source }) => (
  <span
    className={`inline-flex items-center gap-1.5 rounded-md border px-2 py-1 text-[11px] font-medium ${
      connected
        ? 'border-[#00D084]/35 bg-[#00D084]/10 text-[#00D084]'
        : 'border-[#232F4B] bg-[#101626] text-[#94A3B8]'
    }`}
  >
    <Radio className={`h-3 w-3 ${connected ? 'animate-pulse text-[#00D084]' : 'text-[#94A3B8]'}`} />
    <span>{connected ? 'LIVE WS' : source === 'synthetic_fallback' ? 'SIM FEED' : 'REST POLL'}</span>
  </span>
);

export const SectionHeaderRow: React.FC<{
  title: string;
  subtitle?: string;
  action?: React.ReactNode;
}> = ({ title, subtitle, action }) => (
  <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
    <div>
      <h2 className="font-display text-sm font-bold tracking-wide text-[#F8FAFC] uppercase">{title}</h2>
      {subtitle && <p className="text-xs text-[#94A3B8]">{subtitle}</p>}
    </div>
    {action}
  </div>
);

export const SegmentedTabRow: React.FC<{
  tabs: Array<{ id: string; label: string }>;
  activeId: string;
  onChange: (id: string) => void;
  className?: string;
}> = ({ tabs, activeId, onChange, className = '' }) => (
  <div className={`inline-flex flex-wrap gap-1 rounded-lg border border-[#232F4B] bg-[#05070E] p-1 ${className}`}>
    {tabs.map((tab) => {
      const active = tab.id === activeId;
      return (
        <button
          key={tab.id}
          type="button"
          onClick={() => onChange(tab.id)}
          className={`rounded-md px-3 py-1.5 text-xs font-semibold transition-colors ${
            active
              ? 'bg-[var(--accent)] text-white shadow-sm'
              : 'text-[#94A3B8] hover:bg-[#101626] hover:text-[#F8FAFC]'
          }`}
        >
          {tab.label}
        </button>
      );
    })}
  </div>
);

export const MetricKeyValueRow: React.FC<{
  label: string;
  value: string;
  valueClassName?: string;
}> = ({ label, value, valueClassName = 'text-[#F8FAFC]' }) => (
  <div className="flex items-center justify-between border-b border-[#232F4B]/50 py-1.5 text-xs last:border-b-0">
    <span className="text-[#94A3B8]">{label}</span>
    <span className={`font-mono-num font-semibold ${valueClassName}`}>{value}</span>
  </div>
);

export const SecurityGuardBanner: React.FC<{ title: string; subtitle: string }> = ({ title, subtitle }) => (
  <div className="flex items-start gap-3 rounded-xl border border-[#00D084]/30 bg-[#00D084]/8 p-3.5">
    <ShieldCheck className="mt-0.5 h-5 w-5 shrink-0 text-[#00D084]" />
    <div>
      <div className="text-xs font-bold text-[#F8FAFC]">{title}</div>
      <div className="mt-0.5 text-xs text-[#94A3B8]">{subtitle}</div>
    </div>
  </div>
);

export const EmptyStatePanel: React.FC<{
  icon: React.ReactNode;
  title: string;
  description: string;
  action?: React.ReactNode;
}> = ({ icon, title, description, action }) => (
  <div className="flex flex-col items-center justify-center rounded-xl border border-dashed border-[#232F4B] bg-[#0A0E19]/60 px-6 py-10 text-center">
    <div className="mb-3 flex h-11 w-11 items-center justify-center rounded-lg border border-[#232F4B] bg-[#101626] text-[#94A3B8]">
      {icon}
    </div>
    <h3 className="text-sm font-semibold text-[#F8FAFC]">{title}</h3>
    <p className="mt-1 max-w-sm text-xs text-[#94A3B8]">{description}</p>
    {action && <div className="mt-4">{action}</div>}
  </div>
);
