# AI Quick Trading — honest backtest & ensemble upgrade (2026-12-24)

## Why

Live Quick history showed 7 trades, 2W/5L (28.6% win rate), net -$0.06
after $0.1388 fees. Example: ETHUSDT SHORT 20x, 62s, gross +$0.02,
fees -$0.0198 — fees ate the whole move.

## Diagnosis of the old engine

- Single 1m timeframe, 90 candles, last (unclosed) candle repainting.
- Correlated votes triple-counted: EMA stack + MACD + 3-bar thrust + VWAP
  are all the same trend signal.
- Confidence was a linear formula (56-94), not a measured probability;
  auto threshold 78 was reachable by EMA+MACD alone.
- No SL/TP at all in Quick (timer exit only), leverage up to 20x chosen
  independently of volatility, durations 1/2/5m.
- No cost gate: round-trip taker fees ~0.10% of notional vs a momentum
  threshold of 0.12%.

## Backtest methodology

Script: `tools/backtest/quick_ensemble_backtest.py` (rerunnable).
Data: Binance Vision USD-M futures archive (`data.binance.vision`),
1m klines BTC/ETH/SOL/DOGE, 172,800 bars each, 2026-08-26 → 2026-12-23,
no gaps. Split: extra 09-01→11-01, train 11-02→11-29,
validation 11-30→12-23. Entry at signal-bar close, timed exit 1/2/5m,
no overlapping trades per symbol, costs 0.12% of notional round trip
(0.05% taker/side + 0.01% slippage/side). No lookahead: higher
timeframes use completed bars only. Live fapi/demo-fapi were geo-blocked
from the dev environment (HTTP 451), hence the archive.

## Results (validation, 4 symbols pooled, avg per trade % of notional)

| Horizon | Strategy | Trades | Net win | PF | Avg net | Avg gross |
|---|---|---|---|---|---|---|
| 1m | old (conf>=78) | 43,882 | 10.2% | 0.09 | -0.120% | -0.000% |
| 1m | ensemble+abstain | 2,162 | 27.1% | 0.34 | -0.112% | +0.008% |
| 2m | old | 31,332 | 15.7% | 0.16 | -0.120% | -0.000% |
| 2m | ensemble+abstain | 3,546 | 26.3% | 0.35 | -0.116% | +0.004% |
| 5m | old | 17,923 | 23.7% | 0.29 | -0.120% | +0.000% |
| 5m | ensemble+abstain | 4,794 | 25.9% | 0.35 | -0.127% | -0.007% |

Train/extra periods show the same pattern. Gross win rate 44-47% at
every old-confidence bucket (90-94 bucket was worse than 85-89):
confidence was uncalibrated and raising its threshold cannot fix it.
The ensemble abstains on ~81-96% of old candidates, cutting total bleed
by roughly 75-95%, but average trade expectancy stays negative:
**neither logic has a proven edge at 1-5m after taker fees.** Break-even
needs > +0.12% gross per trade; the gap is essentially the whole cost.

Limits: entry at bar close (live app evaluates intra-bar), assumed
slippage, pooled symbols vs single-position app, mostly downtrend
periods (extra calmer period agrees), funding ignored at 1-5m.

## What changed in the app

- `QuickEnsembleEngine`: 1m/5m/15m/1h agreement, BTC context for alts,
  regime detection (trend/range/volatile), overextension guard,
  stale/insufficient-data abstention.
- Economics gate: expected move (sigma x sqrt(duration)) must cover
  round-trip costs >= 2.5x or auto entry abstains. New 15m/30m
  durations; auto entry minimum 5m and leverage capped at 5x
  (manual choice unchanged).
- Calibrated probability capped at 58%; auto threshold default 55 on
  the new scale (legacy stored values migrate).
- Protective stop/target computed from costs/volatility and monitored
  on-device while the app is alive (Quick still has no exchange
  bracket; timer had the same limitation).
- Decision explanation in UI (Arabic/English): regime, agreement,
  expected move vs costs, target/stop, top factors, abstain reasons.
  Structured decision summary is stored as the trade entry reason, so
  closed-trade records link factors to net-after-fees outcome.

## Recommendation

Test on Testnet/Demo first with a meaningful sample (50+ auto trades)
before Mainnet. Do not expect a guaranteed win rate: the honest goal of
this upgrade is far fewer, better-filtered trades and capital
protection, not promised profit.

## External sources consulted

- Binance Developer Docs, USD-M Futures market data (klines intervals,
  limits and request weights): https://developers.binance.com/en/docs/catalog/core-trading-derivatives-trading-usd-s-m-futures/api/rest-api/market-data
- Binance public historical data archive (data.binance.vision), used for
  the backtest klines because live hosts were geo-blocked here.
- Walk-forward / out-of-sample validation, lookahead and overfitting
  avoidance, transaction-cost modelling: https://learn.thrive.fi/statistical-edge-backtesting
  and https://quantneuraledge.com/blog/backtesting-best-practices-building-edge

Applied: completed-bar higher timeframes only (no lookahead), train/
validation split with parameters fixed before validation, fees+slippage
in every trade, abstention instead of forced trades, calibrated
probability caps. No external code or text was copied.

## Mainnet auto-trading decision

Auto execution is restricted to Testnet/Demo until an out-of-sample
edge after fees is proven. Manual Mainnet trading remains available
with the same analysis and warnings. Near-zero error is not claimed:
markets are probabilistic, and the measured gross edge was ~0.

## External engines evaluated (ideas adapted, no code copied)

- Freqtrade (GPL-3.0, Python): protections (StoplossGuard, MaxDrawdown,
  CooldownPeriod, LowProfitPairs) and hyperopt discipline. Adopted:
  loss-streak guard concept, reimplemented in Kotlin
  (`QuickLossGuard`). Rejected: embedding the Python engine/hyperopt on
  a phone; hyperopt without out-of-sample discipline overfits.
  https://www.freqtrade.io/en/2022.2/hyperopt/
- NautilusTrader (LGPL-3.0, Rust/Python): event-driven backtest/live
  parity and pre-trade risk checks. Adopted: parity principle — same
  ensemble code path for analysis, scan and auto decisions, risk gates
  before execution. Rejected: heavy Rust runtime for an Android app.
  https://www.marketcalls.in/python/vectorbt-vs-nautilustrader.html
- VectorBT (Apache-2.0 + Commons Clause): vectorized parameter sweeps.
  Adopted: sweep/abstention analysis offline in the backtest script.
  Rejected: licence restriction and Python/Numba stack on-device.
- Microstructure research on Binance perpetuals (Dec 2026): top-of-book
  imbalance predicts 5m returns statistically, but predicted moves are
  smaller than the spread; funding/OI describe crowding/cost more than
  direction. Adopted: costs-first gating and treating funding/OI as
  context, not direction signals. Rejected: paid microstructure data
  and HFT-style signals a phone cannot execute profitably after fees.
  https://www.hft.guru/pdf/perp-microstructure.pdf
  https://www.quantscopex.com/research/strategy/bitcoin-order-flow-statistical-evaluation

## Improvement loop 2 (longer horizons + signal inversion)

Tested ensemble B at 15/30/60m and mechanically inverting the old
signal at 5m, same data/costs/splits:

| Variant | Validation trades | PF | Avg net/trade |
|---|---|---|---|
| Ensemble 15m, cost gate 2.5x | 2,247 | 0.55 | -0.123% |
| Ensemble 30m, cost gate 2.5x | 2,180 | 0.67 | -0.091% |
| Ensemble 60m, cost gate 2.5x | 1,464 | 0.79 | -0.077% |
| Inverted old signal 5m | 17,923 | 0.27 | -0.120% |

Longer horizons improve profit factor (costs amortize) but remain
negative in train and validation; mechanical inversion has no edge
either (gross ~0). Both ideas are therefore rejected as profit claims;
longer durations stay available for Testnet experimentation, and auto
remains Testnet-only. Next highest-impact step: collect 50+ live
Testnet auto trades with recorded factors, then recalibrate probability
and re-run walk-forward before any Mainnet auto consideration.

## Research round 2 (2026-12-24 evening)

Sources: Binance USD-M docs (premiumIndex/fundingRate, GTX post-only,
positioning endpoints), Freqtrade protections (GPL-3.0 — concepts only,
no code copied), NautilusTrader/Hummingbot/Jesse (server engines, not
phone-embeddable), microstructure/funding research (funding/OI measure
crowding, weak directional prediction), purged walk-forward methodology.

Measured on BTC/ETH (same archive/split/costs, ensemble B):
H=15 valid PF 0.47 avg net -0.127%; H=30 PF 0.65 avg -0.092%;
H=60 PF 0.81 avg -0.066%. Longer horizons bleed less but stay negative.
Maker-cost scenario (0.04% RT) H=15: PF 0.75 avg -0.047% — still
negative, and kline backtests overstate maker fills. No tested feature
proves a positive edge after fees; none was promoted as alpha.

Added (risk/fee reduction only): liquidity spread veto — ensemble now
receives the real order-book spread for the selected symbol (it was
never wired before) and abstains when spread > 0.05%, the thin-book
condition behind the INITUSDT -4131 exit failure. The veto also covers
the automatic opportunity-scan path: every deep-analysis candidate now
fetches its real best bid/ask spread (depth endpoint, same environment)
before ranking/auto entry, and Auto abstains (SPREAD_UNKNOWN) when a
candidate's spread cannot be fetched instead of silently assuming 0.
Scope limit: this is a pre-entry liquidity gate only — it does not
guarantee exit liquidity later, and manual trades are not blocked by it.

Rejected: order-book imbalance scalping (seconds-scale, phone latency),
market making, embedding Freqtrade/Jesse/Nautilus in Android, hyperopt/
ML/LLM sentiment, funding-fade and long/short-ratio contrarian signals,
grid/DCA/martingale, higher leverage. Funding/OI/taker-flow remain
candidates as crowding vetoes only, pending purged walk-forward proof
on untouched data. Auto stays Testnet-only.

### Hummingbot evaluation (user-suggested)
Sources: https://github.com/hummingbot/hummingbot (Apache-2.0,
Python/Cython), https://hummingbot.org/strategies/v2-strategies/executors/
Taken as original Kotlin concepts (no code copied): Controller/Executor
separation (ensemble decides, gateway owns order lifecycle — already our
shape, now explicit), position-executor triple barrier (TP/SL/time limit
— Quick already has protective stop/target + timer), pre-trade
spread/fees review (implemented as the spread veto above), executor
ownership tagging to avoid cross-module interference (documented gap).
Rejected for a $4.55 account on a phone: embedding the Python engine,
market making / Avellaneda-Stoikov quoting, XEMM/arbitrage, grid and
DCA ladders, TWAP splitting (order is already minimum size; splitting
multiplies fees), LP executors. Real MM/arbitrage need capital, queue
position and latency this setup does not have; Demo fills would mislead.

### Freqtrade / NautilusTrader / QuantConnect LEAN comparison
- Freqtrade (Python, GPL-3.0, https://www.freqtrade.io/en/stable/):
  ideas only, no code (GPL). Taken: Protections (loss-streak/cooldown
  guard, already in QuickLossGuard), lookahead/recursive-bias analysis
  discipline in backtests. Rejected: embedding, Hyperopt (overfits the
  consumed sample), FreqAI (heavy ML, no proven OOS edge here).
- NautilusTrader (Rust/Python, LGPL-3.0,
  https://nautilustrader.io/docs/latest/): taken as principle —
  backtest/live parity and pre-execution risk gates (our fee/spread/
  abstention gates run identically in analysis and auto entry).
  Rejected: embedding the runtime in Android.
- QuantConnect LEAN (C#/Python, Apache-2.0,
  https://github.com/QuantConnect/Lean): taken as concepts — explicit
  fill/slippage/fee models in backtests (0.12% RT cost model, maker
  scenario tested separately), alpha -> portfolio construction -> risk
  management separation (ensemble -> sizing caps -> guards). Rejected:
  embedding LEAN, multi-asset portfolio construction for a $4.55
  single-position account, paid QuantConnect data.
