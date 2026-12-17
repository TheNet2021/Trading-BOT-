import React, { useEffect, useMemo, useRef, useState } from 'react';
import { Maximize2, Minimize2, ZoomIn, ZoomOut } from 'lucide-react';
import { Candle } from '../types/trading';
import {
  computeBollingerSeries,
  computeEmaSeries,
  computeMacdSeries,
  computeRsiSeries,
  computeSmaSeries,
  computeVwapSeries,
} from '../domain/technicalIndicators';
import { formatPrice } from '../domain/priceFormatter';

interface OverlayFlags {
  ema9: boolean;
  ema21: boolean;
  ema50: boolean;
  sma20: boolean;
  boll: boolean;
  vwap: boolean;
  fib: boolean;
  sr: boolean;
}

export interface PriceLineMarker {
  label: string;
  price: number;
  color: string;
}

export const ProCandlestickChart: React.FC<{
  symbol: string;
  candles: Candle[];
  timeframe: string;
  onTimeframeChange: (tf: string) => void;
  priceLines?: PriceLineMarker[];
  height?: number;
}> = ({ symbol, candles, timeframe, onTimeframeChange, priceLines = [], height = 380 }) => {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const containerRef = useRef<HTMLDivElement | null>(null);
  const [subPane, setSubPane] = useState<'VOL' | 'RSI' | 'MACD'>('VOL');
  const [overlays, setOverlays] = useState<OverlayFlags>({
    ema9: true,
    ema21: true,
    ema50: false,
    sma20: false,
    boll: false,
    vwap: true,
    fib: false,
    sr: true,
  });
  const [visibleCount, setVisibleCount] = useState(72);
  const [panOffset, setPanOffset] = useState(0);
  const [hoverIdx, setHoverIdx] = useState<number | null>(null);
  const [fullscreen, setFullscreen] = useState(false);

  const dragRef = useRef<{ active: boolean; startX: number; startPan: number }>({
    active: false,
    startX: 0,
    startPan: 0,
  });

  const timeframes = ['1m', '5m', '15m', '1h', '4h', '1d'];

  const indicators = useMemo(() => {
    const closes = candles.map((c) => c.close);
    return {
      ema9: computeEmaSeries(closes, 9),
      ema21: computeEmaSeries(closes, 21),
      ema50: computeEmaSeries(closes, 50),
      sma20: computeSmaSeries(closes, 20),
      boll: computeBollingerSeries(closes, 20, 2),
      vwap: computeVwapSeries(candles),
      rsi: computeRsiSeries(closes, 14),
      macd: computeMacdSeries(closes),
    };
  }, [candles]);

  const clampedStart = useMemo(() => {
    const maxStart = Math.max(0, candles.length - visibleCount);
    return Math.max(0, Math.min(maxStart, maxStart - panOffset));
  }, [candles.length, visibleCount, panOffset]);

  const visibleCandles = useMemo(
    () => candles.slice(clampedStart, clampedStart + visibleCount),
    [candles, clampedStart, visibleCount]
  );

  const activeCandle = useMemo(() => {
    if (hoverIdx !== null && visibleCandles[hoverIdx]) return visibleCandles[hoverIdx];
    return visibleCandles.at(-1) || null;
  }, [hoverIdx, visibleCandles]);

  useEffect(() => {
    const canvas = canvasRef.current;
    const wrap = containerRef.current;
    if (!canvas || !wrap || visibleCandles.length === 0) return;

    const dpr = window.devicePixelRatio || 1;
    const width = wrap.clientWidth;
    const chartHeight = fullscreen ? Math.max(460, window.innerHeight - 170) : height;
    canvas.width = Math.floor(width * dpr);
    canvas.height = Math.floor(chartHeight * dpr);
    canvas.style.width = `${width}px`;
    canvas.style.height = `${chartHeight}px`;

    const ctx = canvas.getContext('2d');
    if (!ctx) return;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

    // Background
    ctx.fillStyle = '#05070E';
    ctx.fillRect(0, 0, width, chartHeight);

    const rightPad = 76;
    const topPad = 14;
    const bottomPad = 24;
    const subHeight = Math.round(chartHeight * 0.22);
    const mainHeight = chartHeight - topPad - bottomPad - subHeight - 10;
    const plotWidth = Math.max(80, width - rightPad);

    let hi = Math.max(...visibleCandles.map((c) => c.high));
    let lo = Math.min(...visibleCandles.map((c) => c.low));
    for (const pl of priceLines) {
      if (pl.price > 0) {
        hi = Math.max(hi, pl.price);
        lo = Math.min(lo, pl.price);
      }
    }
    const padRange = Math.max(hi - lo, hi * 0.002) * 0.08;
    hi += padRange;
    lo -= padRange;
    const priceToY = (p: number) => topPad + ((hi - p) / Math.max(1e-9, hi - lo)) * mainHeight;

    // Grid lines
    ctx.strokeStyle = 'rgba(35, 47, 75, 0.45)';
    ctx.lineWidth = 1;
    ctx.font = '10px "JetBrains Mono", monospace';
    ctx.fillStyle = '#64748B';
    for (let g = 0; g <= 4; g++) {
      const y = topPad + (mainHeight / 4) * g;
      const p = hi - ((hi - lo) / 4) * g;
      ctx.beginPath();
      ctx.moveTo(0, y);
      ctx.lineTo(plotWidth, y);
      ctx.stroke();
      ctx.fillText(formatPrice(p), plotWidth + 6, y + 3);
    }

    const barStep = plotWidth / visibleCandles.length;
    const bodyWidth = Math.max(2, Math.min(12, barStep * 0.65));

    // Support / Resistance & Fibonacci
    if (overlays.sr) {
      const sup = Math.min(...visibleCandles.map((c) => c.low));
      const res = Math.max(...visibleCandles.map((c) => c.high));
      [
        { p: sup, color: 'rgba(0, 208, 132, 0.45)', label: 'SUP' },
        { p: res, color: 'rgba(255, 77, 103, 0.45)', label: 'RES' },
      ].forEach((lvl) => {
        const y = priceToY(lvl.p);
        ctx.save();
        ctx.setLineDash([4, 4]);
        ctx.strokeStyle = lvl.color;
        ctx.beginPath();
        ctx.moveTo(0, y);
        ctx.lineTo(plotWidth, y);
        ctx.stroke();
        ctx.restore();
        ctx.fillStyle = lvl.color;
        ctx.fillText(lvl.label, 6, y - 3);
      });
    }

    if (overlays.fib) {
      const fibHi = Math.max(...visibleCandles.map((c) => c.high));
      const fibLo = Math.min(...visibleCandles.map((c) => c.low));
      [0.236, 0.382, 0.5, 0.618, 0.786].forEach((ratio) => {
        const p = fibHi - (fibHi - fibLo) * ratio;
        const y = priceToY(p);
        ctx.save();
        ctx.setLineDash([2, 4]);
        ctx.strokeStyle = 'rgba(245, 158, 11, 0.35)';
        ctx.beginPath();
        ctx.moveTo(0, y);
        ctx.lineTo(plotWidth, y);
        ctx.stroke();
        ctx.restore();
        ctx.fillStyle = '#F59E0B';
        ctx.fillText(`${(ratio * 100).toFixed(1)}%`, 42, y - 2);
      });
    }

    // Helper for drawing overlay lines
    const drawSeriesLine = (series: number[], color: string, widthPx = 1.4) => {
      ctx.strokeStyle = color;
      ctx.lineWidth = widthPx;
      ctx.beginPath();
      visibleCandles.forEach((_, idx) => {
        const globalIdx = clampedStart + idx;
        const val = series[globalIdx];
        if (val === undefined) return;
        const x = idx * barStep + barStep / 2;
        const y = priceToY(val);
        if (idx === 0) ctx.moveTo(x, y);
        else ctx.lineTo(x, y);
      });
      ctx.stroke();
    };

    if (overlays.boll) {
      drawSeriesLine(indicators.boll.upper, 'rgba(56, 189, 248, 0.55)', 1);
      drawSeriesLine(indicators.boll.middle, 'rgba(148, 163, 184, 0.45)', 1);
      drawSeriesLine(indicators.boll.lower, 'rgba(56, 189, 248, 0.55)', 1);
    }
    if (overlays.ema9) drawSeriesLine(indicators.ema9, '#38BDF8', 1.5);
    if (overlays.ema21) drawSeriesLine(indicators.ema21, '#A78BFA', 1.5);
    if (overlays.ema50) drawSeriesLine(indicators.ema50, '#F59E0B', 1.5);
    if (overlays.sma20) drawSeriesLine(indicators.sma20, '#E2E8F0', 1.2);
    if (overlays.vwap) drawSeriesLine(indicators.vwap, '#EC4899', 1.3);

    // Candlesticks
    visibleCandles.forEach((c, idx) => {
      const xCenter = idx * barStep + barStep / 2;
      const isUp = c.close >= c.open;
      const color = isUp ? '#00D084' : '#FF4D67';
      const yHigh = priceToY(c.high);
      const yLow = priceToY(c.low);
      const yOpen = priceToY(c.open);
      const yClose = priceToY(c.close);

      ctx.strokeStyle = color;
      ctx.lineWidth = 1.2;
      ctx.beginPath();
      ctx.moveTo(xCenter, yHigh);
      ctx.lineTo(xCenter, yLow);
      ctx.stroke();

      ctx.fillStyle = color;
      const top = Math.min(yOpen, yClose);
      const h = Math.max(1.5, Math.abs(yClose - yOpen));
      ctx.fillRect(xCenter - bodyWidth / 2, top, bodyWidth, h);
    });

    // Entry / SL / TP lines
    for (const pl of priceLines) {
      if (pl.price <= 0) continue;
      const y = priceToY(pl.price);
      if (y < topPad || y > topPad + mainHeight) continue;
      ctx.save();
      ctx.setLineDash([5, 3]);
      ctx.strokeStyle = pl.color;
      ctx.lineWidth = 1.4;
      ctx.beginPath();
      ctx.moveTo(0, y);
      ctx.lineTo(plotWidth, y);
      ctx.stroke();
      ctx.restore();
      ctx.fillStyle = pl.color;
      ctx.fillRect(plotWidth + 2, y - 8, rightPad - 4, 16);
      ctx.fillStyle = '#05070E';
      ctx.fillText(`${pl.label}`, plotWidth + 5, y + 3);
    }

    // Current Price Line
    const lastClose = visibleCandles.at(-1)?.close ?? 0;
    const lastY = priceToY(lastClose);
    ctx.fillStyle = '#8B5CF6';
    ctx.fillRect(plotWidth + 2, lastY - 9, rightPad - 4, 18);
    ctx.fillStyle = '#FFFFFF';
    ctx.fillText(formatPrice(lastClose), plotWidth + 5, lastY + 3);

    // Sub-pane (Volume / RSI14 / MACD)
    const subTop = topPad + mainHeight + 10;
    ctx.strokeStyle = '#232F4B';
    ctx.beginPath();
    ctx.moveTo(0, subTop);
    ctx.lineTo(width, subTop);
    ctx.stroke();

    if (subPane === 'VOL') {
      const maxVol = Math.max(...visibleCandles.map((c) => c.volume), 1);
      visibleCandles.forEach((c, idx) => {
        const xCenter = idx * barStep + barStep / 2;
        const barH = (c.volume / maxVol) * (subHeight - 6);
        ctx.fillStyle = c.close >= c.open ? 'rgba(0, 208, 132, 0.45)' : 'rgba(255, 77, 103, 0.45)';
        ctx.fillRect(xCenter - bodyWidth / 2, subTop + subHeight - barH, bodyWidth, barH);
      });
      ctx.fillStyle = '#64748B';
      ctx.fillText('VOL', 6, subTop + 11);
    } else if (subPane === 'RSI') {
      [70, 30].forEach((lvl) => {
        const y = subTop + ((100 - lvl) / 100) * subHeight;
        ctx.save();
        ctx.setLineDash([3, 3]);
        ctx.strokeStyle = 'rgba(148, 163, 184, 0.3)';
        ctx.beginPath();
        ctx.moveTo(0, y);
        ctx.lineTo(plotWidth, y);
        ctx.stroke();
        ctx.restore();
      });
      ctx.strokeStyle = '#A78BFA';
      ctx.lineWidth = 1.4;
      ctx.beginPath();
      visibleCandles.forEach((_, idx) => {
        const r = indicators.rsi[clampedStart + idx] ?? 50;
        const x = idx * barStep + barStep / 2;
        const y = subTop + ((100 - r) / 100) * subHeight;
        if (idx === 0) ctx.moveTo(x, y);
        else ctx.lineTo(x, y);
      });
      ctx.stroke();
      ctx.fillStyle = '#A78BFA';
      ctx.fillText(`RSI(14) ${(indicators.rsi.at(-1) ?? 50).toFixed(1)}`, 6, subTop + 11);
    } else {
      const sliceHist = visibleCandles.map((_, i) => indicators.macd.histogram[clampedStart + i] ?? 0);
      const maxAbs = Math.max(1e-6, ...sliceHist.map((v) => Math.abs(v)));
      const zeroY = subTop + subHeight / 2;
      sliceHist.forEach((v, idx) => {
        const xCenter = idx * barStep + barStep / 2;
        const h = (v / maxAbs) * (subHeight * 0.45);
        ctx.fillStyle = v >= 0 ? 'rgba(0, 208, 132, 0.6)' : 'rgba(255, 77, 103, 0.6)';
        ctx.fillRect(xCenter - bodyWidth / 2, v >= 0 ? zeroY - h : zeroY, bodyWidth, Math.abs(h));
      });
      ctx.fillStyle = '#38BDF8';
      ctx.fillText('MACD(12,26,9)', 6, subTop + 11);
    }

    // Time Axis
    ctx.fillStyle = '#64748B';
    const ticks = 5;
    for (let t = 0; t < ticks; t++) {
      const idx = Math.min(visibleCandles.length - 1, Math.floor((visibleCandles.length / ticks) * t));
      const c = visibleCandles[idx];
      const x = idx * barStep;
      const d = new Date(c.openTime);
      const lbl = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
      ctx.fillText(lbl, x + 2, chartHeight - 6);
    }

    // Crosshair
    if (hoverIdx !== null && visibleCandles[hoverIdx]) {
      const x = hoverIdx * barStep + barStep / 2;
      ctx.save();
      ctx.setLineDash([3, 3]);
      ctx.strokeStyle = 'rgba(248, 250, 252, 0.35)';
      ctx.beginPath();
      ctx.moveTo(x, topPad);
      ctx.lineTo(x, subTop + subHeight);
      ctx.stroke();
      ctx.restore();
    }
  }, [visibleCandles, indicators, overlays, subPane, priceLines, hoverIdx, clampedStart, height, fullscreen]);

  const handleMouseMove = (e: React.MouseEvent<HTMLCanvasElement>) => {
    const rect = e.currentTarget.getBoundingClientRect();
    const x = e.clientX - rect.left;
    const plotWidth = Math.max(80, rect.width - 76);
    if (dragRef.current.active) {
      const deltaPx = e.clientX - dragRef.current.startX;
      const candlesDelta = Math.round(deltaPx / Math.max(4, plotWidth / visibleCount));
      setPanOffset(Math.max(0, Math.min(candles.length - visibleCount, dragRef.current.startPan + candlesDelta)));
      return;
    }
    const idx = Math.floor((x / plotWidth) * visibleCandles.length);
    if (idx >= 0 && idx < visibleCandles.length) setHoverIdx(idx);
    else setHoverIdx(null);
  };

  const handleWheel = (e: React.WheelEvent<HTMLCanvasElement>) => {
    e.preventDefault();
    setVisibleCount((prev) => Math.max(24, Math.min(180, prev + (e.deltaY > 0 ? 8 : -8))));
  };

  const toggleOverlay = (key: keyof OverlayFlags) =>
    setOverlays((prev) => ({ ...prev, [key]: !prev[key] }));

  return (
    <div
      className={`${
        fullscreen
          ? 'fixed inset-0 z-50 flex flex-col bg-[#05070E] p-4'
          : 'rounded-xl border border-[#232F4B] bg-[#0A0E19] p-3'
      }`}
    >
      {/* Top Toolbar */}
      <div className="mb-2 flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-1.5">
          <span className="mr-1 font-display text-xs font-bold text-[#F8FAFC]">{symbol}</span>
          {timeframes.map((tf) => (
            <button
              key={tf}
              type="button"
              onClick={() => onTimeframeChange(tf)}
              className={`rounded px-2 py-1 text-[11px] font-semibold transition-colors ${
                timeframe === tf
                  ? 'bg-[var(--accent)] text-white'
                  : 'bg-[#101626] text-[#94A3B8] hover:text-[#F8FAFC]'
              }`}
            >
              {tf}
            </button>
          ))}
        </div>

        <div className="flex flex-wrap items-center gap-1">
          {(['ema9', 'ema21', 'ema50', 'sma20', 'boll', 'vwap', 'fib', 'sr'] as Array<keyof OverlayFlags>).map(
            (key) => (
              <button
                key={key}
                type="button"
                onClick={() => toggleOverlay(key)}
                className={`rounded border px-1.5 py-0.5 text-[10px] font-semibold uppercase ${
                  overlays[key]
                    ? 'border-[var(--accent)] bg-[var(--accent-muted)] text-[var(--accent-light)]'
                    : 'border-[#232F4B] bg-[#05070E] text-[#64748B]'
                }`}
              >
                {key}
              </button>
            )
          )}
          <div className="mx-1 h-4 w-px bg-[#232F4B]" />
          {(['VOL', 'RSI', 'MACD'] as const).map((sp) => (
            <button
              key={sp}
              type="button"
              onClick={() => setSubPane(sp)}
              className={`rounded px-1.5 py-0.5 text-[10px] font-semibold ${
                subPane === sp ? 'bg-[#172035] text-[#F8FAFC]' : 'text-[#64748B]'
              }`}
            >
              {sp}
            </button>
          ))}
          <button
            type="button"
            title="Zoom In"
            onClick={() => setVisibleCount((v) => Math.max(24, v - 12))}
            className="rounded border border-[#232F4B] bg-[#101626] p-1 text-[#94A3B8] hover:text-white"
          >
            <ZoomIn className="h-3.5 w-3.5" />
          </button>
          <button
            type="button"
            title="Zoom Out"
            onClick={() => setVisibleCount((v) => Math.min(180, v + 12))}
            className="rounded border border-[#232F4B] bg-[#101626] p-1 text-[#94A3B8] hover:text-white"
          >
            <ZoomOut className="h-3.5 w-3.5" />
          </button>
          <button
            type="button"
            title="Toggle Fullscreen"
            onClick={() => setFullscreen((f) => !f)}
            className="rounded border border-[#232F4B] bg-[#101626] p-1 text-[#94A3B8] hover:text-white"
          >
            {fullscreen ? <Minimize2 className="h-3.5 w-3.5" /> : <Maximize2 className="h-3.5 w-3.5" />}
          </button>
        </div>
      </div>

      {/* OHLCV Readout Strip */}
      {activeCandle && (
        <div className="mb-2 flex flex-wrap items-center gap-3 text-[11px] font-mono-num text-[#94A3B8]">
          <span>
            O <strong className="text-[#F8FAFC]">{formatPrice(activeCandle.open)}</strong>
          </span>
          <span>
            H <strong className="text-[#00D084]">{formatPrice(activeCandle.high)}</strong>
          </span>
          <span>
            L <strong className="text-[#FF4D67]">{formatPrice(activeCandle.low)}</strong>
          </span>
          <span>
            C{' '}
            <strong className={activeCandle.close >= activeCandle.open ? 'text-[#00D084]' : 'text-[#FF4D67]'}>
              {formatPrice(activeCandle.close)}
            </strong>
          </span>
          <span>
            V <strong className="text-[#F8FAFC]">{activeCandle.volume.toFixed(1)}</strong>
          </span>
        </div>
      )}

      {/* Canvas Container */}
      <div ref={containerRef} className="relative w-full overflow-hidden rounded-lg border border-[#232F4B]/60">
        {candles.length === 0 && (
          <div
            style={{ height: fullscreen ? 460 : height }}
            className="flex items-center justify-center bg-[#05070E] text-xs text-[#94A3B8]"
          >
            Loading {symbol} {timeframe} market candles...
          </div>
        )}
        <canvas
          ref={canvasRef}
          onMouseDown={(e) => {
            dragRef.current = { active: true, startX: e.clientX, startPan: panOffset };
          }}
          onMouseUp={() => {
            dragRef.current.active = false;
          }}
          onMouseLeave={() => {
            dragRef.current.active = false;
            setHoverIdx(null);
          }}
          onMouseMove={handleMouseMove}
          onTouchStart={(e) => {
            if (e.touches[0]) {
              dragRef.current = { active: true, startX: e.touches[0].clientX, startPan: panOffset };
            }
          }}
          onTouchMove={(e) => {
            if (!dragRef.current.active || !e.touches[0]) return;
            const rect = e.currentTarget.getBoundingClientRect();
            const plotWidth = Math.max(80, rect.width - 76);
            const deltaPx = e.touches[0].clientX - dragRef.current.startX;
            const candlesDelta = Math.round(deltaPx / Math.max(4, plotWidth / visibleCount));
            setPanOffset(Math.max(0, Math.min(candles.length - visibleCount, dragRef.current.startPan + candlesDelta)));
          }}
          onTouchEnd={() => {
            dragRef.current.active = false;
          }}
          onWheel={handleWheel}
          className={`${candles.length === 0 ? 'hidden' : 'block'} cursor-crosshair select-none touch-pan-y`}
        />
      </div>
    </div>
  );
};
