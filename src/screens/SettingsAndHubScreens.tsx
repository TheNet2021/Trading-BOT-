import React, { useState } from 'react';
import {
  Activity,
  Bot,
  CheckCircle2,
  Cpu,
  History,
  KeyRound,
  Lock,
  Palette,
  RefreshCw,
  Shield,
  Sliders,
  Wallet,
  XCircle,
} from 'lucide-react';
import { useTrading } from '../store/TradingContext';
import { apiClient } from '../services/apiClient';
import { AppRoute, ThemePreset } from '../types/trading';
import { SectionHeaderRow, SecurityGuardBanner, StatusPill, TerminalCard } from '../components/FintechPrimitives';

export const ControlHubScreen: React.FC = () => {
  const { navigate, binanceStatus, lockTerminal, settings, riskConfig, capitalConfig } = useTrading();

  const cards: Array<{ route: AppRoute; title: string; subtitle: string; badge?: string; icon: React.ReactNode }> = [
    {
      route: 'binance_connection',
      title: 'Binance Futures Vault',
      subtitle: 'Connect encrypted LIVE / TESTNET API keys & run 10-point diagnostics',
      badge: binanceStatus.live.connected || binanceStatus.testnet.connected ? 'CONNECTED' : 'UNLINKED',
      icon: <KeyRound className="h-5 w-5 text-[#00D084]" />,
    },
    {
      route: 'ai_agent_config',
      title: 'AI Agent & Keep Tracking',
      subtitle: 'Autonomy level, Gemini model routing, Keep Tracking trailing SL/TP',
      badge: settings.autonomyMode,
      icon: <Bot className="h-5 w-5 text-[var(--accent-light)]" />,
    },
    {
      route: 'capital_management',
      title: 'Capital & Paper Vault',
      subtitle: 'Paper equity reset, allocation per trade, reserve buffer & compounding',
      badge: `$${Math.round(capitalConfig.paperBalanceUsdt).toLocaleString()}`,
      icon: <Wallet className="h-5 w-5 text-[#38BDF8]" />,
    },
    {
      route: 'risk_management',
      title: 'Deterministic Risk Guardrails',
      subtitle: 'Max leverage, daily loss circuit breaker, R:R floor & No-Leverage lock',
      badge: riskConfig.noLeverageMode ? '1x LOCK' : `${riskConfig.maxLeverage}x MAX`,
      icon: <Shield className="h-5 w-5 text-[#F59E0B]" />,
    },
    {
      route: 'trading_history',
      title: 'Trading History Ledger',
      subtitle: 'Audit all Paper, Testnet & Live fills and realized PnL',
      icon: <History className="h-5 w-5 text-[#94A3B8]" />,
    },
    {
      route: 'ai_decision_logs',
      title: 'AI Decision Audit Logs',
      subtitle: 'Inspect Gemini Quant decisions, gate checks & rationale',
      icon: <Cpu className="h-5 w-5 text-[#A78BFA]" />,
    },
    {
      route: 'app_settings',
      title: 'App Settings & Worker',
      subtitle: '3 Theme Presets, EN/AR RTL language, currency & optional Cloudflare Worker',
      badge: settings.themePreset,
      icon: <Sliders className="h-5 w-5 text-[#F8FAFC]" />,
    },
  ];

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <SectionHeaderRow
          title="Institutional Control Hub"
          subtitle="Manage exchange connections, autonomous agent rules, risk guardrails & audit logs"
        />
        <button
          type="button"
          onClick={lockTerminal}
          className="inline-flex items-center gap-1.5 rounded-lg border border-[#232F4B] bg-[#0A0E19] px-3 py-1.5 text-xs font-semibold text-[#94A3B8] hover:border-[#FF4D67] hover:text-[#FF4D67]"
        >
          <Lock className="h-3.5 w-3.5" /> Lock Terminal
        </button>
      </div>

      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
        {cards.map((c) => (
          <TerminalCard key={c.route} onClick={() => navigate(c.route)} className="p-4">
            <div className="mb-3 flex items-center justify-between">
              <div className="flex h-10 w-10 items-center justify-center rounded-xl border border-[#232F4B] bg-[#101626]">
                {c.icon}
              </div>
              {c.badge && <StatusPill label={c.badge} tone="accent" />}
            </div>
            <h3 className="font-display text-sm font-bold text-[#F8FAFC]">{c.title}</h3>
            <p className="mt-1 text-xs text-[#94A3B8]">{c.subtitle}</p>
          </TerminalCard>
        ))}
      </div>
    </div>
  );
};

export const BinanceConnectionScreen: React.FC = () => {
  const { binanceStatus, connectBinance, disconnectBinance, diagnostics, runDiagnostics } = useTrading();
  const [env, setEnv] = useState<'LIVE' | 'TESTNET'>('LIVE');
  const [apiKey, setApiKey] = useState('');
  const [apiSecret, setApiSecret] = useState('');
  const [connecting, setConnecting] = useState(false);
  const [diagRunning, setDiagRunning] = useState(false);

  const activeInfo = env === 'LIVE' ? binanceStatus.live : binanceStatus.testnet;

  const handleConnect = async (e: React.FormEvent) => {
    e.preventDefault();
    setConnecting(true);
    const ok = await connectBinance(apiKey, apiSecret, env);
    setConnecting(false);
    if (ok) {
      setApiKey('');
      setApiSecret('');
    }
  };

  const handleDiag = async () => {
    setDiagRunning(true);
    await runDiagnostics(env);
    setDiagRunning(false);
  };

  return (
    <div className="space-y-4">
      <SectionHeaderRow
        title="Binance USD-M Futures Connection"
        subtitle="HMAC-SHA256 authenticated execution with AES-256-GCM server vault storage"
      />
      <SecurityGuardBanner
        title="Server-Side Encrypted Credential Vault"
        subtitle="Your Binance API secret is encrypted with AES-256-GCM on the Express server and is never returned to browser state."
      />

      <div className="grid gap-4 lg:grid-cols-12">
        <TerminalCard className="space-y-4 p-5 lg:col-span-6">
          <div className="flex gap-2">
            {(['LIVE', 'TESTNET'] as const).map((e) => (
              <button
                key={e}
                type="button"
                onClick={() => setEnv(e)}
                className={`flex-1 rounded-lg py-2 text-xs font-bold ${
                  env === e ? 'bg-[var(--accent)] text-white' : 'bg-[#05070E] text-[#94A3B8]'
                }`}
              >
                Binance Futures {e}
              </button>
            ))}
          </div>

          <div className="flex items-center justify-between rounded-xl border border-[#232F4B] bg-[#05070E] p-3 text-xs">
            <span className="text-[#94A3B8]">Vault Status ({env}):</span>
            {activeInfo.connected ? (
              <div className="flex items-center gap-2">
                <StatusPill label={`CONNECTED (${activeInfo.maskedKey})`} tone="profit" />
                <button
                  type="button"
                  onClick={() => disconnectBinance(env)}
                  className="text-[11px] font-semibold text-[#FF4D67] hover:underline"
                >
                  Revoke
                </button>
              </div>
            ) : (
              <StatusPill label="NOT CONNECTED" tone="neutral" />
            )}
          </div>

          <form onSubmit={handleConnect} className="space-y-3">
            <div>
              <label className="text-xs font-semibold text-[#94A3B8]">Binance API Key ({env})</label>
              <input
                type="text"
                value={apiKey}
                onChange={(e) => setApiKey(e.target.value)}
                placeholder="Paste Binance Futures API Key"
                className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 font-mono-num text-xs text-[#F8FAFC] outline-none focus:border-[var(--accent)]"
              />
            </div>
            <div>
              <label className="text-xs font-semibold text-[#94A3B8]">Binance API Secret ({env})</label>
              <input
                type="password"
                value={apiSecret}
                onChange={(e) => setApiSecret(e.target.value)}
                placeholder="Paste Binance Futures API Secret"
                className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 font-mono-num text-xs text-[#F8FAFC] outline-none focus:border-[var(--accent)]"
              />
            </div>
            <button
              type="submit"
              disabled={connecting || !apiKey.trim() || !apiSecret.trim()}
              className="w-full rounded-xl bg-[#00D084] py-2.5 text-xs font-bold text-[#05070E] disabled:opacity-40"
            >
              {connecting ? 'Verifying with Binance Futures...' : `Verify & Save ${env} Key`}
            </button>
          </form>
        </TerminalCard>

        <TerminalCard className="space-y-3 p-5 lg:col-span-6">
          <div className="flex items-center justify-between">
            <span className="text-xs font-bold text-[#F8FAFC] uppercase">10-Point Exchange Diagnostics</span>
            <button
              type="button"
              disabled={diagRunning}
              onClick={handleDiag}
              className="inline-flex items-center gap-1.5 rounded-lg bg-[var(--accent)] px-3 py-1.5 text-xs font-bold text-white"
            >
              <RefreshCw className={`h-3.5 w-3.5 ${diagRunning ? 'animate-spin' : ''}`} /> Run Diagnostics
            </button>
          </div>
          {diagnostics.length === 0 ? (
            <p className="text-xs text-[#94A3B8]">
              Click Run Diagnostics to verify host reachability, server clock sync, vault encryption, and Futures permissions.
            </p>
          ) : (
            <div className="space-y-1.5">
              {diagnostics.map((d) => (
                <div
                  key={d.name}
                  className="flex items-center justify-between rounded-lg border border-[#232F4B]/60 bg-[#05070E] px-3 py-2 text-xs"
                >
                  <div className="flex items-center gap-2">
                    {d.status === 'PASS' ? (
                      <CheckCircle2 className="h-3.5 w-3.5 text-[#00D084]" />
                    ) : d.status === 'WARN' ? (
                      <Activity className="h-3.5 w-3.5 text-[#F59E0B]" />
                    ) : (
                      <XCircle className="h-3.5 w-3.5 text-[#FF4D67]" />
                    )}
                    <span className="font-medium text-[#F8FAFC]">{d.name}</span>
                  </div>
                  <span className="font-mono-num text-[11px] text-[#94A3B8]">{d.detail}</span>
                </div>
              ))}
            </div>
          )}
        </TerminalCard>
      </div>
    </div>
  );
};

export const AiAgentConfigScreen: React.FC = () => {
  const { settings, updateSettings, keepTracking, updateKeepTracking, showToast } = useTrading();
  const [testing, setTesting] = useState(false);
  const [testResult, setTestResult] = useState<string>('');

  const handleTestAi = async () => {
    setTesting(true);
    try {
      const res = await apiClient.testGeminiConnection(settings.aiModel, settings.workerUrl, settings.workerToken);
      setTestResult(`Connected (${res.modelUsed} • ${res.latencyMs}ms): ${res.message}`);
      showToast('Gemini AI Quant Engine verified', 'success');
    } catch (err) {
      setTestResult(`Error: ${(err as Error).message}`);
      showToast((err as Error).message, 'error');
    } finally {
      setTesting(false);
    }
  };

  return (
    <div className="space-y-4">
      <SectionHeaderRow
        title="AI Quant Engine & Keep Tracking Guard"
        subtitle="Configure autonomy level, Gemini model selection, and dynamic trailing SL/TP"
      />
      <div className="grid gap-4 lg:grid-cols-2">
        <TerminalCard className="space-y-4 p-5">
          <h3 className="text-xs font-bold text-[#F8FAFC] uppercase">Autonomy & Model Routing</h3>
          <div>
            <label className="text-xs text-[#94A3B8]">Autonomy Mode</label>
            <select
              value={settings.autonomyMode}
              onChange={(e) => updateSettings({ autonomyMode: e.target.value as any })}
              className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 text-xs text-[#F8FAFC]"
            >
              <option value="ADVISORY">ADVISORY (Signals Only)</option>
              <option value="SEMI_AUTO">SEMI_AUTO (One-Click Confirm)</option>
              <option value="FULL_AUTO">FULL_AUTO (Autonomous Execution)</option>
            </select>
          </div>
          <div>
            <label className="text-xs text-[#94A3B8]">Primary Gemini Model</label>
            <select
              value={settings.aiModel}
              onChange={(e) => updateSettings({ aiModel: e.target.value })}
              className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 text-xs text-[#F8FAFC]"
            >
              <option value="gemini-4-hydrogen">gemini-4-hydrogen (Default Fast Quant)</option>
              <option value="gemini-3.5-flash-lite">gemini-3.5-flash-lite (Ultra Low Latency)</option>
              <option value="gemini-3.8-flash">gemini-3.8-flash (Balanced Flash)</option>
              <option value="gemini-4-argon">gemini-4-argon (Deep Reasoning)</option>
            </select>
          </div>
          <div>
            <label className="text-xs text-[#94A3B8]">Autonomous Scan Interval (Seconds)</label>
            <input
              type="number"
              min={15}
              max={600}
              value={settings.autoLoopIntervalSec}
              onChange={(e) => updateSettings({ autoLoopIntervalSec: Number(e.target.value) })}
              className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 font-mono-num text-xs text-[#F8FAFC]"
            />
          </div>

          <button
            type="button"
            disabled={testing}
            onClick={handleTestAi}
            className="w-full rounded-xl bg-[var(--accent)] py-2.5 text-xs font-bold text-white"
          >
            {testing ? 'Testing Gemini Engine...' : 'Test Gemini AI Connectivity'}
          </button>
          {testResult && <div className="rounded-lg border border-[#232F4B] bg-[#05070E] p-2.5 font-mono-num text-xs text-[#00D084]">{testResult}</div>}
        </TerminalCard>

        <TerminalCard className="space-y-4 p-5">
          <h3 className="text-xs font-bold text-[#F8FAFC] uppercase">Keep Tracking Dynamic SL/TP Guard</h3>
          <label className="flex items-center justify-between text-xs text-[#F8FAFC]">
            <span>Enable Keep Tracking Guard</span>
            <input
              type="checkbox"
              checked={keepTracking.enabled}
              onChange={(e) => updateKeepTracking({ enabled: e.target.checked })}
              className="h-4 w-4 accent-[var(--accent)]"
            />
          </label>
          <label className="flex items-center justify-between text-xs text-[#F8FAFC]">
            <span>Trailing Break-Even Stop-Loss</span>
            <input
              type="checkbox"
              checked={keepTracking.trailingSlEnabled}
              onChange={(e) => updateKeepTracking({ trailingSlEnabled: e.target.checked })}
              className="h-4 w-4 accent-[var(--accent)]"
            />
          </label>
          <label className="flex items-center justify-between text-xs text-[#F8FAFC]">
            <span>Dynamic Take-Profit Runner Extension</span>
            <input
              type="checkbox"
              checked={keepTracking.dynamicTpExtendEnabled}
              onChange={(e) => updateKeepTracking({ dynamicTpExtendEnabled: e.target.checked })}
              className="h-4 w-4 accent-[var(--accent)]"
            />
          </label>
          <div>
            <label className="text-xs text-[#94A3B8]">Break-Even Trigger Profit Move (%)</label>
            <input
              type="number"
              step="0.1"
              value={keepTracking.breakEvenTriggerPct}
              onChange={(e) => updateKeepTracking({ breakEvenTriggerPct: Number(e.target.value) })}
              className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 font-mono-num text-xs text-[#F8FAFC]"
            />
          </div>
          <div>
            <label className="text-xs text-[#94A3B8]">Profit Lock Ratio (0.25 – 0.85)</label>
            <input
              type="number"
              step="0.05"
              min={0.25}
              max={0.85}
              value={keepTracking.trailingLockRatio}
              onChange={(e) => updateKeepTracking({ trailingLockRatio: Number(e.target.value) })}
              className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 font-mono-num text-xs text-[#F8FAFC]"
            />
          </div>
        </TerminalCard>
      </div>
    </div>
  );
};

export const CapitalManagementScreen: React.FC = () => {
  const { capitalConfig, updateCapitalConfig, resetPaperAccount } = useTrading();
  const [resetAmt, setResetAmt] = useState(capitalConfig.initialPaperCapital);

  return (
    <div className="space-y-4">
      <SectionHeaderRow title="Capital & Paper Vault Management" subtitle="Configure position sizing allocations and paper vault balance" />
      <TerminalCard className="grid gap-4 p-5 md:grid-cols-2">
        <div className="space-y-3">
          <div>
            <label className="text-xs text-[#94A3B8]">Max Margin Allocation / Trade (%)</label>
            <input
              type="number"
              value={capitalConfig.maxAllocationPerTradePct}
              onChange={(e) => updateCapitalConfig({ maxAllocationPerTradePct: Number(e.target.value) })}
              className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 font-mono-num text-xs text-[#F8FAFC]"
            />
          </div>
          <div>
            <label className="text-xs text-[#94A3B8]">Reserve Liquidity Buffer (%)</label>
            <input
              type="number"
              value={capitalConfig.reserveBufferPct}
              onChange={(e) => updateCapitalConfig({ reserveBufferPct: Number(e.target.value) })}
              className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 font-mono-num text-xs text-[#F8FAFC]"
            />
          </div>
          <label className="flex items-center justify-between text-xs text-[#F8FAFC]">
            <span>Auto-Compound Realized Profits</span>
            <input
              type="checkbox"
              checked={capitalConfig.compoundProfits}
              onChange={(e) => updateCapitalConfig({ compoundProfits: e.target.checked })}
            />
          </label>
        </div>

        <div className="space-y-3 rounded-xl border border-[#232F4B] bg-[#05070E] p-4">
          <div className="text-xs font-bold text-[#F8FAFC] uppercase">Reset Paper Trading Vault</div>
          <div className="font-mono-num text-lg font-bold text-[#00D084]">
            Current: {capitalConfig.paperBalanceUsdt.toFixed(2)} USDT
          </div>
          <input
            type="number"
            value={resetAmt}
            onChange={(e) => setResetAmt(Number(e.target.value))}
            className="w-full rounded-lg border border-[#232F4B] bg-[#0A0E19] px-3 py-2 font-mono-num text-xs text-[#F8FAFC]"
          />
          <button
            type="button"
            onClick={() => resetPaperAccount(resetAmt)}
            className="w-full rounded-xl bg-[var(--accent)] py-2.5 text-xs font-bold text-white"
          >
            Reset Paper Capital to {resetAmt.toLocaleString()} USDT
          </button>
        </div>
      </TerminalCard>
    </div>
  );
};

export const RiskManagementScreen: React.FC = () => {
  const { riskConfig, updateRiskConfig } = useTrading();
  return (
    <div className="space-y-4">
      <SectionHeaderRow title="Deterministic Risk Guardrails" subtitle="Enforced locally and server-side on every manual and autonomous order" />
      <TerminalCard className="grid gap-4 p-5 sm:grid-cols-2 lg:grid-cols-3">
        {[
          { label: 'Max Risk / Trade (%)', key: 'maxRiskPerTradePct', step: 0.25 },
          { label: 'Max Open Positions', key: 'maxOpenPositions', step: 1 },
          { label: 'Max Leverage (x)', key: 'maxLeverage', step: 1 },
          { label: 'Daily Loss Limit (%)', key: 'dailyLossLimitPct', step: 0.5 },
          { label: 'Min Risk/Reward Ratio', key: 'minRiskRewardRatio', step: 0.1 },
          { label: 'Min AI Confidence (%)', key: 'minAiConfidence', step: 1 },
        ].map((f) => (
          <div key={f.key}>
            <label className="text-xs text-[#94A3B8]">{f.label}</label>
            <input
              type="number"
              step={f.step}
              value={(riskConfig as any)[f.key]}
              onChange={(e) => updateRiskConfig({ [f.key]: Number(e.target.value) })}
              className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 font-mono-num text-xs text-[#F8FAFC]"
            />
          </div>
        ))}
        <label className="flex items-center justify-between rounded-xl border border-[#232F4B] bg-[#05070E] p-3 text-xs text-[#F8FAFC]">
          <span>Allow Margin Shorting</span>
          <input
            type="checkbox"
            checked={riskConfig.allowMarginShort}
            onChange={(e) => updateRiskConfig({ allowMarginShort: e.target.checked })}
          />
        </label>
        <label className="flex items-center justify-between rounded-xl border border-[#232F4B] bg-[#05070E] p-3 text-xs text-[#F8FAFC]">
          <span>Mandatory Auto SL/TP</span>
          <input
            type="checkbox"
            checked={riskConfig.autoAttachSlTp}
            onChange={(e) => updateRiskConfig({ autoAttachSlTp: e.target.checked })}
          />
        </label>
        <label className="flex items-center justify-between rounded-xl border border-[#232F4B] bg-[#05070E] p-3 text-xs text-[#F59E0B]">
          <span>No-Leverage Lock (1x Only)</span>
          <input
            type="checkbox"
            checked={riskConfig.noLeverageMode}
            onChange={(e) => updateRiskConfig({ noLeverageMode: e.target.checked })}
          />
        </label>
      </TerminalCard>
    </div>
  );
};

export const AppSettingsScreen: React.FC = () => {
  const { settings, updateSettings, showToast } = useTrading();
  const [workerStatus, setWorkerStatus] = useState('');

  const presets: Array<{ id: ThemePreset; label: string; color: string }> = [
    { id: 'CYBER_VIOLET', label: 'Cyber Violet', color: '#8B5CF6' },
    { id: 'ELECTRIC_BLUE', label: 'Electric Blue', color: '#38BDF8' },
    { id: 'INSTITUTIONAL', label: 'Institutional Indigo', color: '#6366F1' },
  ];

  const handleTestWorker = async () => {
    try {
      const res = await apiClient.checkHealth(settings.workerUrl, settings.workerToken);
      setWorkerStatus(res.workerHealth ? 'Worker reachable & healthy' : 'Local server healthy (no remote worker configured)');
      showToast('Health check passed', 'success');
    } catch (err) {
      setWorkerStatus((err as Error).message);
    }
  };

  return (
    <div className="space-y-4">
      <SectionHeaderRow title="App Settings & Appearance" subtitle="Theme accent presets, EN/AR RTL localization & Cloudflare Worker bridge" />
      <div className="grid gap-4 lg:grid-cols-2">
        <TerminalCard className="space-y-4 p-5">
          <div className="flex items-center gap-2 text-xs font-bold text-[#F8FAFC] uppercase">
            <Palette className="h-4 w-4 text-[var(--accent-light)]" /> Theme Accent Preset
          </div>
          <div className="grid gap-2 sm:grid-cols-3">
            {presets.map((p) => (
              <button
                key={p.id}
                type="button"
                onClick={() => updateSettings({ themePreset: p.id })}
                className={`flex items-center gap-2 rounded-xl border px-3 py-2.5 text-xs font-semibold ${
                  settings.themePreset === p.id
                    ? 'border-[var(--accent)] bg-[var(--accent-muted)] text-white'
                    : 'border-[#232F4B] bg-[#05070E] text-[#94A3B8]'
                }`}
              >
                <span className="h-3 w-3 rounded-full" style={{ backgroundColor: p.color }} />
                {p.label}
              </button>
            ))}
          </div>

          <div className="grid grid-cols-2 gap-3">
            <div>
              <label className="text-xs text-[#94A3B8]">Language (RTL Auto)</label>
              <select
                value={settings.language}
                onChange={(e) => updateSettings({ language: e.target.value as any })}
                className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 text-xs text-[#F8FAFC]"
              >
                <option value="en">English (LTR)</option>
                <option value="ar">العربية (RTL)</option>
              </select>
            </div>
            <div>
              <label className="text-xs text-[#94A3B8]">Display Currency</label>
              <select
                value={settings.currency}
                onChange={(e) => updateSettings({ currency: e.target.value as any })}
                className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 text-xs text-[#F8FAFC]"
              >
                <option value="USDT">USDT</option>
                <option value="USD">USD ($)</option>
              </select>
            </div>
          </div>
        </TerminalCard>

        <TerminalCard className="space-y-3 p-5">
          <h3 className="text-xs font-bold text-[#F8FAFC] uppercase">Optional Cloudflare Worker Endpoint</h3>
          <p className="text-xs text-[#94A3B8]">
            Leave blank to use the built-in Express server engine. Provide your Cloudflare Worker URL & token if you want remote Worker routing.
          </p>
          <input
            type="url"
            value={settings.workerUrl}
            onChange={(e) => updateSettings({ workerUrl: e.target.value })}
            placeholder="https://nemotrade-worker.your-subdomain.workers.dev"
            className="w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 text-xs text-[#F8FAFC]"
          />
          <input
            type="password"
            value={settings.workerToken}
            onChange={(e) => updateSettings({ workerToken: e.target.value })}
            placeholder="X-Worker-Token (Optional)"
            className="w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 text-xs text-[#F8FAFC]"
          />
          <button
            type="button"
            onClick={handleTestWorker}
            className="w-full rounded-xl bg-[var(--accent)] py-2.5 text-xs font-bold text-white"
          >
            Test Server / Worker Health
          </button>
          {workerStatus && <div className="text-xs text-[#00D084]">{workerStatus}</div>}
        </TerminalCard>
      </div>
    </div>
  );
};
