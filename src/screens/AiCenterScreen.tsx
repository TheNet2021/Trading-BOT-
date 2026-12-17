import React, { useMemo, useState } from 'react';
import {
  Bot,
  Camera,
  CheckCircle2,
  MessageSquare,
  Play,
  Radar,
  Send,
  Sparkles,
  Square,
  Trash2,
  Upload,
  XCircle,
} from 'lucide-react';
import { useTrading } from '../store/TradingContext';
import { analyzeTechnicalSnapshot } from '../domain/technicalIndicators';
import { evaluateStrategyGate } from '../domain/strategyGateEvaluator';
import { formatPrice, formatTimeShort } from '../domain/priceFormatter';
import {
  SectionHeaderRow,
  SegmentedTabRow,
  StatusPill,
  TerminalCard,
} from '../components/FintechPrimitives';
import { RankedCandidatesPanel } from '../components/RankedCandidatesPanel';
import { OrderEligibilityPanel } from '../components/OrderEligibilityPanel';

export const AiCenterScreen: React.FC = () => {
  const {
    selectedSymbol,
    selectedTimeframe,
    candles,
    strategies,
    aiEngineRunning,
    isScanning,
    startAiEngine,
    stopAiEngine,
    scanMarketsNow,
    marketSentiment,
    aiAnalysisSummary,
    rankedCandidates,
    selectedEligibility,
    aiDecisions,
    aiActivity,
    executeAiDecision,
    chartVisionResult,
    isAnalyzingVision,
    analyzeChartImage,
    chatMessages,
    isChatting,
    sendChatMessage,
    clearChat,
    navigate,
    openTradeWithDraft,
    settings,
  } = useTrading();

  const [tab, setTab] = useState<'SIGNALS' | 'VISION' | 'CHAT'>('SIGNALS');
  const [visionPreview, setVisionPreview] = useState<string>('');
  const [visionMime, setVisionMime] = useState<string>('image/jpeg');
  const [visionSymbol, setVisionSymbol] = useState(selectedSymbol);
  const [visionTf, setVisionTf] = useState(selectedTimeframe);
  const [chatInput, setChatInput] = useState('');

  const activeStrategy = strategies.find((s) => s.isActive) || strategies[0];
  const snap = useMemo(() => analyzeTechnicalSnapshot(selectedSymbol, candles), [selectedSymbol, candles]);
  const gateEval = useMemo(
    () =>
      evaluateStrategyGate(
        activeStrategy,
        snap,
        snap.quantScore >= 0 ? 'LONG' : 'SHORT',
        Math.min(95, Math.abs(snap.quantScore) + 35)
      ),
    [activeStrategy, snap]
  );

  const handleImagePick = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    setVisionMime(file.type || 'image/jpeg');
    const reader = new FileReader();
    reader.onload = () => {
      if (typeof reader.result === 'string') setVisionPreview(reader.result);
    };
    reader.readAsDataURL(file);
  };

  const handleChatSend = async (e: React.FormEvent) => {
    e.preventDefault();
    const text = chatInput.trim();
    if (!text || isChatting) return;
    setChatInput('');
    await sendChatMessage(text);
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <SectionHeaderRow
          title="AI Quant Center"
          subtitle={`Autonomous Gemini Engine (${settings.aiModel}) • Sentiment: ${marketSentiment}`}
        />
        <SegmentedTabRow
          tabs={[
            { id: 'SIGNALS', label: 'Quant Signals' },
            { id: 'VISION', label: 'Chart Vision' },
            { id: 'CHAT', label: 'AI Analyst Chat' },
          ]}
          activeId={tab}
          onChange={(id) => setTab(id as any)}
        />
      </div>

      {tab === 'SIGNALS' && (
        <div className="space-y-4">
          <TerminalCard className="flex flex-wrap items-center justify-between gap-4 p-4">
            <div className="flex items-start gap-3">
              <div className="flex h-10 w-10 items-center justify-center rounded-xl border border-[var(--accent)]/40 bg-[var(--accent-muted)] text-[var(--accent-light)]">
                <Bot className="h-5 w-5" />
              </div>
              <div>
                <div className="flex items-center gap-2">
                  <span className="font-display text-sm font-bold text-[#F8FAFC]">
                    Pipeline Status: {aiEngineRunning ? 'AUTONOMOUS ACTIVE' : 'MANUAL STANDBY'}
                  </span>
                  <StatusPill label={settings.autonomyMode} tone="accent" />
                </div>
                <p className="mt-1 max-w-2xl text-xs text-[#94A3B8]">{aiAnalysisSummary}</p>
              </div>
            </div>

            <div className="flex gap-2">
              <button
                type="button"
                onClick={() => scanMarketsNow(true)}
                disabled={isScanning}
                className="inline-flex items-center gap-1.5 rounded-lg border border-[#232F4B] bg-[#101626] px-3 py-2 text-xs font-semibold text-[#F8FAFC] hover:border-[var(--accent)]"
              >
                <Radar className={`h-3.5 w-3.5 ${isScanning ? 'animate-spin text-[var(--accent-light)]' : ''}`} />
                {isScanning ? 'Analyzing...' : 'Analyze Now'}
              </button>
              {!aiEngineRunning ? (
                <button
                  type="button"
                  onClick={startAiEngine}
                  className="inline-flex items-center gap-1.5 rounded-lg bg-[#00D084] px-3.5 py-2 text-xs font-bold text-[#05070E]"
                >
                  <Play className="h-3.5 w-3.5 fill-current" /> Start Loop
                </button>
              ) : (
                <button
                  type="button"
                  onClick={stopAiEngine}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-[#F59E0B]/40 bg-[#F59E0B]/15 px-3.5 py-2 text-xs font-bold text-[#F59E0B]"
                >
                  <Square className="h-3.5 w-3.5 fill-current" /> Stop Loop
                </button>
              )}
            </div>
          </TerminalCard>

          <div className="grid gap-4 lg:grid-cols-2">
            {/* Strategy Gate Evaluator */}
            <TerminalCard className="p-4">
              <div className="mb-2.5 flex items-center justify-between">
                <span className="text-xs font-bold text-[#F8FAFC] uppercase">
                  Strategy Gate ({gateEval.strategyName})
                </span>
                <StatusPill label={gateEval.passed ? 'GATE PASSED' : 'FILTERED'} tone={gateEval.passed ? 'profit' : 'warning'} />
              </div>
              <div className="space-y-2">
                {gateEval.checks.map((c) => (
                  <div
                    key={c.label}
                    className="flex items-center justify-between rounded-lg border border-[#232F4B]/60 bg-[#05070E] px-3 py-2 text-xs"
                  >
                    <div className="flex items-center gap-2">
                      {c.passed ? (
                        <CheckCircle2 className="h-3.5 w-3.5 text-[#00D084]" />
                      ) : (
                        <XCircle className="h-3.5 w-3.5 text-[#FF4D67]" />
                      )}
                      <span className="font-medium text-[#F8FAFC]">{c.label}</span>
                    </div>
                    <span className="font-mono-num text-[11px] text-[#94A3B8]">{c.detail}</span>
                  </div>
                ))}
              </div>
            </TerminalCard>

            <OrderEligibilityPanel eligibility={selectedEligibility} />
          </div>

          <RankedCandidatesPanel candidates={rankedCandidates} onSelectSymbol={(s) => navigate('trade', s)} />

          <div className="grid gap-4 lg:grid-cols-12">
            {/* AI Decisions */}
            <TerminalCard className="p-4 lg:col-span-7">
              <h3 className="mb-3 text-xs font-bold text-[#F8FAFC] uppercase">Gemini Quant Decisions</h3>
              {aiDecisions.length === 0 ? (
                <p className="text-xs text-[#94A3B8]">Click Analyze Now to generate structured trade proposals.</p>
              ) : (
                <div className="space-y-3">
                  {aiDecisions.slice(0, 8).map((d) => (
                    <div key={d.id} className="rounded-xl border border-[#232F4B] bg-[#05070E] p-3">
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <div className="flex items-center gap-2">
                          <span className="font-display text-sm font-bold text-[#F8FAFC]">{d.symbol}</span>
                          <StatusPill
                            label={d.action}
                            tone={d.action === 'OPEN_LONG' ? 'profit' : d.action === 'OPEN_SHORT' ? 'loss' : 'neutral'}
                          />
                          <StatusPill label={`${d.confidence}%`} tone="accent" />
                        </div>
                        {(d.action === 'OPEN_LONG' || d.action === 'OPEN_SHORT') && (
                          <button
                            type="button"
                            disabled={d.executed}
                            onClick={() => executeAiDecision(d)}
                            className="rounded-lg bg-[var(--accent)] px-3 py-1 text-[11px] font-bold text-white disabled:opacity-40"
                          >
                            {d.executed ? 'Executed' : 'Execute Setup'}
                          </button>
                        )}
                      </div>
                      <p className="mt-1.5 text-xs text-[#94A3B8]">{d.rationale}</p>
                      <div className="mt-2 flex flex-wrap gap-4 font-mono-num text-[11px] text-[#64748B]">
                        <span>Entry ${formatPrice(d.entryPrice)}</span>
                        <span className="text-[#FF4D67]">SL ${formatPrice(d.stopLoss)}</span>
                        <span className="text-[#00D084]">TP ${formatPrice(d.takeProfit)}</span>
                        <span>R:R {d.riskRewardRatio.toFixed(2)}</span>
                        <span>{d.modelUsed}</span>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </TerminalCard>

            {/* Live Activity Feed */}
            <TerminalCard className="p-4 lg:col-span-5">
              <h3 className="mb-3 text-xs font-bold text-[#F8FAFC] uppercase">Engine Activity Feed</h3>
              {aiActivity.length === 0 ? (
                <p className="text-xs text-[#94A3B8]">No engine events logged yet.</p>
              ) : (
                <div className="max-h-96 space-y-2 overflow-y-auto">
                  {aiActivity.slice(0, 25).map((a) => (
                    <div key={a.id} className="rounded-lg border border-[#232F4B]/60 bg-[#05070E] p-2.5 text-xs">
                      <div className="flex items-center justify-between">
                        <span className="font-semibold text-[#F8FAFC]">{a.title}</span>
                        <span className="font-mono-num text-[10px] text-[#64748B]">
                          {formatTimeShort(a.timestamp)}
                        </span>
                      </div>
                      <p className="mt-0.5 text-[11px] text-[#94A3B8]">{a.detail}</p>
                    </div>
                  ))}
                </div>
              )}
            </TerminalCard>
          </div>
        </div>
      )}

      {tab === 'VISION' && (
        <div className="grid gap-4 lg:grid-cols-12">
          <TerminalCard className="space-y-4 p-4 lg:col-span-6">
            <div className="flex items-center gap-2">
              <Camera className="h-4 w-4 text-[var(--accent-light)]" />
              <h3 className="text-xs font-bold text-[#F8FAFC] uppercase">Upload Candlestick Screenshot</h3>
            </div>
            <div className="grid grid-cols-2 gap-3">
              <div>
                <label className="text-[10px] font-semibold text-[#94A3B8] uppercase">Symbol Hint</label>
                <input
                  type="text"
                  value={visionSymbol}
                  onChange={(e) => setVisionSymbol(e.target.value.toUpperCase())}
                  className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 text-xs text-[#F8FAFC] outline-none"
                />
              </div>
              <div>
                <label className="text-[10px] font-semibold text-[#94A3B8] uppercase">Timeframe</label>
                <input
                  type="text"
                  value={visionTf}
                  onChange={(e) => setVisionTf(e.target.value)}
                  className="mt-1 w-full rounded-lg border border-[#232F4B] bg-[#05070E] px-3 py-2 text-xs text-[#F8FAFC] outline-none"
                />
              </div>
            </div>

            <label className="flex cursor-pointer flex-col items-center justify-center rounded-xl border border-dashed border-[#3B4E78] bg-[#05070E] p-6 text-center hover:border-[var(--accent)]">
              <Upload className="mb-2 h-6 w-6 text-[var(--accent-light)]" />
              <span className="text-xs font-semibold text-[#F8FAFC]">Select TradingView or Exchange Chart Image</span>
              <span className="mt-1 text-[11px] text-[#64748B]">PNG, JPG or WEBP</span>
              <input type="file" accept="image/*" onChange={handleImagePick} className="hidden" />
            </label>

            {visionPreview && (
              <img
                src={visionPreview}
                alt="Chart Preview"
                className="max-h-64 w-full rounded-xl border border-[#232F4B] object-contain"
              />
            )}

            <button
              type="button"
              disabled={!visionPreview || isAnalyzingVision}
              onClick={() => analyzeChartImage(visionPreview, visionMime, visionSymbol, visionTf)}
              className="flex w-full items-center justify-center gap-2 rounded-xl bg-[var(--accent)] py-2.5 text-xs font-bold text-white disabled:opacity-40"
            >
              <Sparkles className="h-4 w-4" />
              {isAnalyzingVision ? 'Running Gemini Vision...' : 'Analyze Chart with Gemini Vision'}
            </button>
          </TerminalCard>

          <TerminalCard className="p-4 lg:col-span-6">
            <h3 className="mb-3 text-xs font-bold text-[#F8FAFC] uppercase">Structured Vision Output</h3>
            {!chartVisionResult ? (
              <p className="text-xs text-[#94A3B8]">
                Upload a chart screenshot and run Gemini Vision to detect patterns, S/R levels, and Entry/SL/TP setup.
              </p>
            ) : (
              <div className="space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex items-center gap-2">
                    <span className="font-display text-base font-bold text-[#F8FAFC]">{chartVisionResult.symbol}</span>
                    <StatusPill
                      label={chartVisionResult.action}
                      tone={
                        chartVisionResult.action === 'OPEN_LONG'
                          ? 'profit'
                          : chartVisionResult.action === 'OPEN_SHORT'
                          ? 'loss'
                          : 'neutral'
                      }
                    />
                    <StatusPill label={`${chartVisionResult.confidence}%`} tone="accent" />
                  </div>
                  <button
                    type="button"
                    onClick={() =>
                      openTradeWithDraft({
                        symbol: chartVisionResult.symbol,
                        side: chartVisionResult.action === 'OPEN_SHORT' ? 'SHORT' : 'LONG',
                        entryPrice: chartVisionResult.entryPrice || undefined,
                        stopLoss: chartVisionResult.stopLoss || undefined,
                        takeProfit: chartVisionResult.takeProfit || undefined,
                      })
                    }
                    className="rounded-lg bg-[#00D084] px-3 py-1.5 text-xs font-bold text-[#05070E]"
                  >
                    Load in Terminal
                  </button>
                </div>

                <div className="grid grid-cols-2 gap-2 text-xs font-mono-num">
                  <div className="rounded-lg border border-[#232F4B] bg-[#05070E] p-2.5">
                    <div className="text-[10px] text-[#64748B]">Pattern</div>
                    <div className="font-sans font-semibold text-[#F8FAFC]">{chartVisionResult.patternDetected}</div>
                  </div>
                  <div className="rounded-lg border border-[#232F4B] bg-[#05070E] p-2.5">
                    <div className="text-[10px] text-[#64748B]">Trend Bias</div>
                    <div className="font-bold text-[var(--accent-light)]">{chartVisionResult.trendBias}</div>
                  </div>
                  <div className="rounded-lg border border-[#232F4B] bg-[#05070E] p-2.5">
                    <div className="text-[10px] text-[#64748B]">Entry / R:R</div>
                    <div className="text-[#F8FAFC]">
                      ${formatPrice(chartVisionResult.entryPrice)} ({chartVisionResult.riskRewardRatio.toFixed(2)}:1)
                    </div>
                  </div>
                  <div className="rounded-lg border border-[#232F4B] bg-[#05070E] p-2.5">
                    <div className="text-[10px] text-[#64748B]">SL / TP</div>
                    <div>
                      <span className="text-[#FF4D67]">${formatPrice(chartVisionResult.stopLoss)}</span> /{' '}
                      <span className="text-[#00D084]">${formatPrice(chartVisionResult.takeProfit)}</span>
                    </div>
                  </div>
                </div>

                <div className="rounded-xl border border-[#232F4B] bg-[#05070E] p-3 text-xs leading-relaxed text-[#94A3B8]">
                  {chartVisionResult.analysisSummary}
                </div>
              </div>
            )}
          </TerminalCard>
        </div>
      )}

      {tab === 'CHAT' && (
        <TerminalCard className="flex h-[560px] flex-col p-4">
          <div className="mb-3 flex flex-wrap items-center justify-between gap-2 border-b border-[#232F4B] pb-3">
            <div className="flex items-center gap-2">
              <MessageSquare className="h-4 w-4 text-[var(--accent-light)]" />
              <span className="text-xs font-bold text-[#F8FAFC] uppercase">
                Institutional Quant Desk Chat ({selectedSymbol})
              </span>
            </div>
            <button
              type="button"
              onClick={clearChat}
              className="inline-flex items-center gap-1 text-xs text-[#94A3B8] hover:text-[#FF4D67]"
            >
              <Trash2 className="h-3.5 w-3.5" /> Clear
            </button>
          </div>

          <div className="mb-3 flex flex-wrap gap-1.5">
            {[
              `Assess ${selectedSymbol} momentum and key liquidation zones`,
              'Review my current margin exposure and risk caps',
              'Should I prefer LONG or SHORT bias right now?',
            ].map((chip) => (
              <button
                key={chip}
                type="button"
                onClick={() => sendChatMessage(chip)}
                className="rounded-lg border border-[#232F4B] bg-[#101626] px-2.5 py-1 text-[11px] text-[#94A3B8] hover:border-[var(--accent)] hover:text-white"
              >
                {chip}
              </button>
            ))}
          </div>

          <div className="flex-1 space-y-3 overflow-y-auto pr-1">
            {chatMessages.length === 0 && (
              <div className="py-12 text-center text-xs text-[#64748B]">
                Ask NEMOTRADE AI about live market structure, position sizing, or strategy parameters.
              </div>
            )}
            {chatMessages.map((m) => (
              <div key={m.id} className={`flex ${m.role === 'user' ? 'justify-end' : 'justify-start'}`}>
                <div
                  className={`max-w-[82%] rounded-xl px-3.5 py-2.5 text-xs leading-relaxed ${
                    m.role === 'user'
                      ? 'bg-[var(--accent)] text-white'
                      : 'border border-[#232F4B] bg-[#05070E] text-[#F8FAFC]'
                  }`}
                >
                  <div className="whitespace-pre-wrap">{m.content}</div>
                  {m.modelUsed && (
                    <div className="mt-1 text-[10px] text-[#64748B]">
                      {m.modelUsed} • {formatTimeShort(m.timestamp)}
                    </div>
                  )}
                </div>
              </div>
            ))}
            {isChatting && <div className="text-xs text-[var(--accent-light)]">NEMOTRADE AI is thinking...</div>}
          </div>

          <form onSubmit={handleChatSend} className="mt-3 flex gap-2 border-t border-[#232F4B] pt-3">
            <input
              type="text"
              value={chatInput}
              onChange={(e) => setChatInput(e.target.value)}
              placeholder="Ask AI Quant Analyst..."
              className="flex-1 rounded-xl border border-[#232F4B] bg-[#05070E] px-3.5 py-2 text-xs text-[#F8FAFC] outline-none focus:border-[var(--accent)]"
            />
            <button
              type="submit"
              disabled={!chatInput.trim() || isChatting}
              className="inline-flex items-center gap-1.5 rounded-xl bg-[var(--accent)] px-4 py-2 text-xs font-bold text-white disabled:opacity-40"
            >
              <Send className="h-3.5 w-3.5" /> Send
            </button>
          </form>
        </TerminalCard>
      )}
    </div>
  );
};
