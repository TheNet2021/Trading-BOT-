import React, { useState } from 'react';
import { ShieldCheck, Cpu, Lock, Delete, Languages, ArrowRight } from 'lucide-react';
import { useTrading } from '../store/TradingContext';
import { getStrings } from '../domain/appStrings';

export const AuthScreen: React.FC = () => {
  const { unlockWithPin, settings, updateSettings } = useTrading();
  const s = getStrings(settings.language);
  const [pin, setPin] = useState('');
  const [error, setError] = useState('');

  const handleDigit = (d: string) => {
    setError('');
    if (pin.length >= 4) return;
    const next = pin + d;
    setPin(next);
    if (next.length === 4) {
      const ok = unlockWithPin(next);
      if (!ok) {
        setError(s.invalidPin);
        setTimeout(() => setPin(''), 400);
      }
    }
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!unlockWithPin(pin)) {
      setError(s.invalidPin);
      setPin('');
    }
  };

  return (
    <div className="relative flex min-h-screen items-center justify-center overflow-hidden bg-[#05070E] px-4 py-8">
      {/* Ambient accent glow */}
      <div
        className="pointer-events-none absolute -top-40 left-1/2 h-96 w-96 -translate-x-1/2 rounded-full opacity-20 blur-3xl"
        style={{ background: 'var(--accent)' }}
      />

      <div className="relative z-10 grid w-full max-w-5xl gap-6 lg:grid-cols-12">
        {/* Left Hero & Security Pillars */}
        <div className="flex flex-col justify-between rounded-2xl border border-[#232F4B] bg-[#0A0E19] p-6 lg:col-span-7">
          <div>
            <div className="mb-5 flex items-center justify-between">
              <div className="flex items-center gap-3">
                <img
                  src="/assets/img_launcher_logo.jpg"
                  alt="NEMOTRADE AI"
                  className="h-11 w-11 rounded-xl border border-[#3B4E78] object-cover"
                />
                <div>
                  <h1 className="font-display text-xl font-bold tracking-tight text-[#F8FAFC]">{s.appName}</h1>
                  <p className="text-xs text-[#94A3B8]">{s.subtitle}</p>
                </div>
              </div>
              <button
                type="button"
                onClick={() => updateSettings({ language: settings.language === 'en' ? 'ar' : 'en' })}
                className="inline-flex items-center gap-1.5 rounded-lg border border-[#232F4B] bg-[#101626] px-3 py-1.5 text-xs font-semibold text-[#F8FAFC] hover:border-[var(--accent)]"
              >
                <Languages className="h-3.5 w-3.5 text-[var(--accent-light)]" />
                {settings.language === 'en' ? 'العربية' : 'English'}
              </button>
            </div>

            <div className="relative mb-5 overflow-hidden rounded-xl border border-[#232F4B]">
              <img
                src="/assets/img_nemotron_hero.jpg"
                alt="Quant Execution Core"
                className="h-44 w-full object-cover opacity-85"
              />
              <div className="absolute inset-0 bg-gradient-to-t from-[#05070E] via-[#05070E]/30 to-transparent" />
              <div className="absolute bottom-3 left-4 right-4 flex items-center justify-between">
                <span className="rounded-md border border-[var(--accent)]/40 bg-[#05070E]/80 px-2.5 py-1 text-[11px] font-semibold text-[var(--accent-light)]">
                  BINANCE USD-M PERPETUALS
                </span>
                <span className="font-mono-num text-[11px] text-[#00D084]">ENGINE READY</span>
              </div>
            </div>
          </div>

          <div className="grid gap-3 sm:grid-cols-3">
            <div className="rounded-xl border border-[#232F4B] bg-[#101626]/70 p-3.5">
              <Lock className="mb-2 h-4 w-4 text-[var(--accent-light)]" />
              <div className="text-xs font-bold text-[#F8FAFC]">AES-256 Vault</div>
              <p className="mt-1 text-[11px] text-[#94A3B8]">
                Binance API keys stay encrypted server-side and never leave the vault.
              </p>
            </div>
            <div className="rounded-xl border border-[#232F4B] bg-[#101626]/70 p-3.5">
              <ShieldCheck className="mb-2 h-4 w-4 text-[#00D084]" />
              <div className="text-xs font-bold text-[#F8FAFC]">Deterministic Risk</div>
              <p className="mt-1 text-[11px] text-[#94A3B8]">
                Hard stop-loss, R:R floor, leverage caps, and daily drawdown circuit breakers.
              </p>
            </div>
            <div className="rounded-xl border border-[#232F4B] bg-[#101626]/70 p-3.5">
              <Cpu className="mb-2 h-4 w-4 text-[#38BDF8]" />
              <div className="text-xs font-bold text-[#F8FAFC]">Gemini Quant AI</div>
              <p className="mt-1 text-[11px] text-[#94A3B8]">
                Autonomous multi-factor market scanner, Chart Vision, and Keep Tracking guard.
              </p>
            </div>
          </div>
        </div>

        {/* Right PIN Pad Card */}
        <form
          onSubmit={handleSubmit}
          className="flex flex-col justify-between rounded-2xl border border-[#232F4B] bg-[#0A0E19] p-6 lg:col-span-5"
        >
          <div>
            <h2 className="font-display text-lg font-bold text-[#F8FAFC]">{s.unlockTitle}</h2>
            <p className="mt-1 text-xs text-[#94A3B8]">{s.unlockSubtitle}</p>

            {/* 4-dot PIN display */}
            <div className="my-5 flex items-center justify-center gap-3">
              {[0, 1, 2, 3].map((idx) => {
                const filled = idx < pin.length;
                return (
                  <div
                    key={idx}
                    className={`flex h-12 w-12 items-center justify-center rounded-xl border font-mono-num text-lg font-bold transition-all ${
                      filled
                        ? 'border-[var(--accent)] bg-[var(--accent-muted)] text-white'
                        : 'border-[#232F4B] bg-[#05070E] text-[#64748B]'
                    }`}
                  >
                    {filled ? '•' : ''}
                  </div>
                );
              })}
            </div>

            <input
              type="password"
              inputMode="numeric"
              maxLength={4}
              value={pin}
              onChange={(e) => {
                setError('');
                const cleaned = e.target.value.replace(/\D/g, '').slice(0, 4);
                setPin(cleaned);
                if (cleaned.length === 4 && unlockWithPin(cleaned)) return;
              }}
              placeholder="PIN (1995)"
              aria-label={s.pinLabel}
              className="mb-4 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 text-center font-mono-num text-sm tracking-widest text-[#F8FAFC] outline-none focus:border-[var(--accent)]"
            />

            {error && (
              <div className="mb-3 rounded-lg border border-[#FF4D67]/40 bg-[#FF4D67]/10 px-3 py-2 text-center text-xs text-[#FF4D67]">
                {error}
              </div>
            )}

            {/* Numeric Keypad */}
            <div className="grid grid-cols-3 gap-2">
              {['1', '2', '3', '4', '5', '6', '7', '8', '9', 'CLR', '0', 'DEL'].map((key) => (
                <button
                  key={key}
                  type="button"
                  onClick={() => {
                    if (key === 'CLR') {
                      setPin('');
                      setError('');
                    } else if (key === 'DEL') {
                      setPin((p) => p.slice(0, -1));
                    } else {
                      handleDigit(key);
                    }
                  }}
                  className="flex h-12 items-center justify-center rounded-xl border border-[#232F4B] bg-[#101626] font-mono-num text-sm font-bold text-[#F8FAFC] transition-colors hover:border-[var(--accent)] hover:bg-[#172035]"
                >
                  {key === 'DEL' ? <Delete className="h-4 w-4" /> : key}
                </button>
              ))}
            </div>
          </div>

          <div className="mt-5 space-y-2">
            <button
              type="submit"
              className="flex w-full items-center justify-center gap-2 rounded-xl bg-[var(--accent)] py-3 text-sm font-bold text-white transition-opacity hover:opacity-90"
            >
              <span>{s.unlockButton}</span>
              <ArrowRight className="h-4 w-4" />
            </button>
            <button
              type="button"
              onClick={() => unlockWithPin('1995')}
              className="w-full rounded-xl border border-[#232F4B] bg-[#101626] py-2.5 text-xs font-semibold text-[#94A3B8] hover:border-[var(--accent)] hover:text-[#F8FAFC]"
            >
              {s.quickDemoAccess}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
};
