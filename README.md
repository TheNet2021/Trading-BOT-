# NEMOTRADE AI

Autonomous Binance USD-M Perpetual Futures trading platform powered by Gemini AI and a full-stack React + TypeScript + Express engine.

## Features
- **Live Futures Market Feed**: Real-time Binance USD-M Perpetual tickers, candlesticks, order book depth, funding rates, and recent trades via WebSocket + multi-host server proxy.
- **3 Execution Modes**: Paper Trading Vault (`$10,000` default resettable), Binance Futures Testnet, and Binance Futures Live with AES-256-GCM encrypted server credential vault and HMAC-SHA256 signing.
- **Autonomous Gemini Quant Engine**: Multi-factor market scanner, Strategy Gate evaluator, Chart Vision multimodal screenshot analyzer, Interactive Quant Desk Chat, and Keep Tracking dynamic trailing SL/TP guard.
- **Interactive Pro Candlestick Chart**: HTML5 Canvas chart with mouse/touch pan & zoom, OHLCV crosshair, EMA 9/21/50, SMA20, Bollinger Bands, VWAP, Fibonacci, Support/Resistance, and VOL/RSI/MACD sub-panes.
- **15 Pro Tools & Walk-Forward Backtester**: Position size, PnL, R:R, Compound Growth, Binance Fees, Liquidation, Break-Even, Fibonacci, Pivots, Volatility/ATR, Pearson Correlation Matrix, Funding Monitor, Price Alerts, Sessions Clock, Trading Journal, and 70/30 walk-forward strategy testing.
- **Bilingual & Theme Presets**: Cyber Violet, Electric Blue, and Institutional Indigo presets plus English (LTR) and Arabic (RTL).

## Development
```bash
npm install
npm run dev
```

## Production Build
```bash
npm run build
npm start
```
