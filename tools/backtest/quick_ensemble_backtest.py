#!/usr/bin/env python3
"""Quick Trading backtest: current logic vs multi-TF ensemble. /tmp only."""
import io, json, math, os, sys, urllib.request, zipfile
import numpy as np, pandas as pd

BASE = "https://data.binance.vision/data/futures/um"
SYMBOLS = ["BTCUSDT", "ETHUSDT", "SOLUSDT", "DOGEUSDT"]
DATA = "/tmp/quick_bt/data"; os.makedirs(DATA, exist_ok=True)
COST_RT = 0.0012          # 0.05% fee + 0.01% slippage, each side
FEE_RT = 0.0010

def fetch(sym):
    files = [f"{BASE}/monthly/klines/{sym}/1m/{sym}-1m-2026-08.zip",
             f"{BASE}/monthly/klines/{sym}/1m/{sym}-1m-2026-09.zip",
             f"{BASE}/monthly/klines/{sym}/1m/{sym}-1m-2026-10.zip",
             f"{BASE}/monthly/klines/{sym}/1m/{sym}-1m-2026-11.zip"] + \
            [f"{BASE}/daily/klines/{sym}/1m/{sym}-1m-2026-12-{d:02d}.zip" for d in range(1, 24)]
    frames = []
    for url in files:
        name = url.split("/")[-1]; path = os.path.join(DATA, name)
        if not os.path.exists(path):
            req = urllib.request.Request(url, headers={"User-Agent": "backtest-research"})
            with urllib.request.urlopen(req, timeout=60) as r:
                blob = r.read()
            with open(path, "wb") as f: f.write(blob)
        with zipfile.ZipFile(path) as z:
            raw = z.read(z.namelist()[0])
        df = pd.read_csv(io.BytesIO(raw), usecols=["open_time","open","high","low","close","volume"])
        frames.append(df)
    df = pd.concat(frames).drop_duplicates("open_time").sort_values("open_time").reset_index(drop=True)
    df["t"] = pd.to_datetime(df["open_time"], unit="ms", utc=True)
    df = df[(df.t >= "2026-08-26") & (df.t < "2026-12-24")].reset_index(drop=True)
    return df

def ema_windowed(c, period, win=90):
    """EMA seeded at start of trailing `win` bars, exactly as app (90 fetched candles)."""
    k = 2.0/(period+1.0); n = len(c); out = np.full(n, np.nan)
    if n < win: return out
    j = np.arange(win)
    w = k*(1-k)**(win-1-j); w[0] = (1-k)**(win-1)
    from numpy.lib.stride_tricks import sliding_window_view
    out[win-1:] = sliding_window_view(c, win) @ w
    return out

def ema_inf(c, period):
    return pd.Series(c).ewm(alpha=2.0/(period+1.0), adjust=False).mean().values

def rsi_wilder(c, period=14):
    n = len(c); out = np.full(n, 50.0)
    if n <= period: return out
    d = np.diff(c)
    ag = np.maximum(d[:period],0).mean(); al = np.maximum(-d[:period],0).mean()
    out[period] = 100.0 if al==0 else 100-100/(1+ag/al)
    for i in range(period, n-1):
        g = d[i] if d[i]>0 else 0.0; l = -d[i] if d[i]<0 else 0.0
        ag = (ag*(period-1)+g)/period; al = (al*(period-1)+l)/period
        out[i+1] = 100.0 if al==0 else 100-100/(1+ag/al)
    return out

def score_series(df):
    """Replicate QuickTradingEngine.analyzeDirection scoring on each bar close."""
    c = df.close.values; h = df.high.values; l = df.low.values; v = df.volume.values
    e9, e21, e50 = ema_windowed(c,9), ema_windowed(c,21), ema_windowed(c,50)
    rsi = rsi_wilder(c)
    macd_line = ema_inf(c,12)-ema_inf(c,26); macd_sig = ema_inf(macd_line,9); hist = macd_line-macd_sig
    typ = (h+l+c)/3.0
    pv = pd.Series(typ*v).rolling(90).sum().values; vv = pd.Series(v).rolling(90).sum().values
    vwap = np.where(vv>0, pv/np.maximum(vv,1e-12), c)
    vol_ratio = v / pd.Series(v).rolling(20).mean().values
    resist = pd.Series(h).rolling(24).max().values; support = pd.Series(l).rolling(24).min().values
    mom = np.full(len(c), np.nan); mom[3:] = (c[3:]-c[:-3])/c[:-3]*100.0
    s = np.zeros(len(c))
    bull_stack = (e9>e21)&(e21>=e50); bear_stack = (e9<e21)&(e21<=e50)
    s += np.where(bull_stack,2.4,np.where(bear_stack,-2.4,np.where(e9>e21,1.2,np.where(e9<e21,-1.2,0.0))))
    s += np.where((rsi>=52)&(rsi<=69),1.4,np.where((rsi>=31)&(rsi<=48),-1.4,
          np.where(rsi>74,-1.1,np.where(rsi<26,1.1,0.0))))
    s += np.where(hist>0, np.where(macd_line>macd_sig,1.6,0.7),
          np.where(hist<0, np.where(macd_line<macd_sig,-1.6,-0.7),0.0))
    s += np.where(mom>=0.12,1.5,np.where(mom<=-0.12,-1.5,0.0))
    s += np.where(c>vwap,0.8,np.where(c<vwap,-0.8,0.0))
    s = np.where(vol_ratio>=1.25, s*1.15, s)
    s = np.where((resist>c)&((resist-c)/c<0.0012)&(s>0), s-0.7, s)
    s = np.where((support>0)&(c>support)&((c-support)/c<0.0012)&(s<0), s+0.7, s)
    direction = np.where(s>=1.2,1,np.where(s<=-1.2,-1,0))
    conf = np.where(direction!=0,
                    np.clip(54+np.floor(np.abs(s)*6.8+0.5),56,94),
                    np.clip(35+np.floor(np.abs(s)*14.0+0.5),25,52))
    valid = ~np.isnan(e50) & ~np.isnan(mom)
    return dict(score=np.where(valid,s,np.nan), direction=direction, conf=conf,
                vol_ratio=vol_ratio, rsi=rsi, mom=mom)

def resample(df, minutes):
    g = df.set_index("t").resample(f"{minutes}min", origin="epoch").agg(
        open=("open","first"),high=("high","max"),low=("low","min"),
        close=("close","last"),volume=("volume","sum"),n=("close","count")).dropna()
    g = g[g.n==minutes].reset_index()   # only complete HTF bars
    return g

def htf_score_asof(df1, minutes):
    """Score of last COMPLETED HTF bar at each 1m bar close (no lookahead)."""
    g = resample(df1, minutes); sc = score_series(g)["score"]
    close_ms = (g.t.values.astype("datetime64[ms]").astype(np.int64) + minutes*60000)
    t1_close = df1.open_time.values + 60000
    idx = np.searchsorted(close_ms, t1_close, side="right") - 1
    out = np.full(len(df1), np.nan)
    ok = idx >= 0; out[ok] = sc[idx[ok]]
    return out

def prepare(sym):
    df = fetch(sym)
    gaps = int((np.diff(df.open_time.values) != 60000).sum())
    sc = score_series(df)
    for k,val in sc.items(): df[k] = val
    df["s5"] = htf_score_asof(df,5); df["s15"] = htf_score_asof(df,15); df["s60"] = htf_score_asof(df,60)
    df["ens"] = 0.35*df.score + 0.30*df.s5 + 0.20*df.s15 + 0.15*df.s60
    lr = np.log(df.close/df.close.shift(1))
    df["sigma1"] = lr.rolling(60).std().values     # per-minute return std (fraction)
    tr = np.maximum(df.high-df.low, np.maximum(abs(df.high-df.close.shift(1)), abs(df.low-df.close.shift(1))))
    df["atr_pct"] = (tr.ewm(alpha=1/14,adjust=False).mean()/df.close*100).values
    df["symbol"] = sym
    print(f"{sym}: bars={len(df)} {df.t.iloc[0]} .. {df.t.iloc[-1]} gaps={gaps} "
          f"close {df.close.iloc[0]:.4g}->{df.close.iloc[-1]:.4g}")
    return df

EXTRA = (pd.Timestamp("2026-09-01",tz="UTC"), pd.Timestamp("2026-11-02",tz="UTC"))
TRAIN = (pd.Timestamp("2026-11-02",tz="UTC"), pd.Timestamp("2026-11-30",tz="UTC"))
VALID = (pd.Timestamp("2026-11-30",tz="UTC"), pd.Timestamp("2026-12-24",tz="UTC"))

def candidates(df, horizon, strategy, cost_factor=1.25):
    cand = (df.direction.values!=0) & (df.conf.values>=78)
    if strategy=="A": return cand
    d = df.direction.values
    no_conflict = np.ones(len(df),bool)
    for col in ["s5","s15","s60"]:
        v = df[col].values
        no_conflict &= ~np.isnan(v) & ~((np.sign(v)!=d) & (np.abs(v)>=0.6))
    ens_ok = (np.sign(df.ens.values)==d) & (np.abs(df.ens.values)>=2.5)
    sigma_h = df.sigma1.values*math.sqrt(horizon)
    cost_ok = sigma_h >= cost_factor*COST_RT
    vol_ok = df.vol_ratio.values >= 0.8
    if strategy=="B":  return cand & no_conflict & ens_ok & cost_ok & vol_ok
    if strategy=="B2": # standalone ensemble, no conf>=78 gate
        dd = np.sign(df.ens.values)
        nc = np.ones(len(df),bool)
        for col in ["s5","s15","s60"]:
            v = df[col].values
            nc &= ~np.isnan(v) & ~((np.sign(v)!=dd) & (np.abs(v)>=0.6))
        return (np.abs(df.ens.values)>=3.0) & nc & cost_ok & vol_ok & (dd!=0)
    raise ValueError(strategy)

def simulate(dfs, horizon, strategy, cost=COST_RT, cost_factor=1.25):
    trades = []
    for sym,df in dfs.items():
        cand = candidates(df,horizon,strategy,cost_factor)
        if strategy=="B2": dirs = np.nan_to_num(np.sign(df.ens.values)).astype(int)
        else: dirs = df.direction.values
        c = df.close.values; t = df.t.values; conf = df.conf.values; score=df.score.values
        i = 0; n = len(df)
        idxs = np.where(cand)[0]
        next_free = 0
        for i in idxs:
            if i < next_free or i+horizon >= n: continue
            if t[i] < np.datetime64(EXTRA[0].tz_localize(None)): continue
            gross = dirs[i]*(c[i+horizon]/c[i]-1.0)
            trades.append(dict(symbol=sym,t=pd.Timestamp(t[i],tz="UTC"),dir=int(dirs[i]),
                               gross=gross,net=gross-cost,conf=float(conf[i]),score=float(score[i])))
            next_free = i+horizon+1   # re-enter earliest bar after exit bar
    tr = pd.DataFrame(trades)
    if len(tr): tr = tr.sort_values("t").reset_index(drop=True)
    return tr

def metrics(tr, lo, hi):
    if len(tr)==0: return dict(n=0)
    x = tr[(tr.t>=lo)&(tr.t<hi)]
    if len(x)==0: return dict(n=0)
    net = x.net.values; gross = x.gross.values
    wins = net[net>0]; losses = net[net<=0]
    cum = np.cumsum(net); dd = float(np.max(np.maximum.accumulate(cum)-cum)) if len(cum) else 0.0
    tstat = float(net.mean()/(net.std(ddof=1)/math.sqrt(len(net)))) if len(net)>2 and net.std(ddof=1)>0 else float("nan")
    return dict(n=int(len(x)), win_net=float((net>0).mean()*100), win_gross=float((gross>0).mean()*100),
                pf=float(wins.sum()/abs(losses.sum())) if len(losses) and losses.sum()!=0 else float("inf"),
                avg_net_pct=float(net.mean()*100), med_net_pct=float(np.median(net)*100),
                avg_gross_pct=float(gross.mean()*100), total_net_pct=float(net.sum()*100),
                maxdd_pct=dd*100, t=tstat, long_pct=float((x.dir>0).mean()*100))

if __name__ == "__main__":
    dfs = {s: prepare(s) for s in SYMBOLS}
    if len(sys.argv)>1 and sys.argv[1]=="explore":
        # TRAIN ONLY calibration check: candidate counts + sigma distribution
        for sym,df in dfs.items():
            m = (df.t>=TRAIN[0])&(df.t<TRAIN[1])
            cand = m & (df.conf>=78) & (df.direction!=0)
            print(sym, "train bars", int(m.sum()), "cand minutes", int(cand.sum()),
                  "sigma1% med/p90/p99", [round(float(x*100),4) for x in df.loc[m,"sigma1"].quantile([.5,.9,.99])],
                  "atr% med", round(float(df.loc[m,"atr_pct"].median()),4))
        for H in [1,2,5]:
            for strat in ["A","B","B2"]:
                tr = simulate(dfs,H,strat)
                print(f"H={H} {strat} train", metrics(tr,*TRAIN))
        sys.exit()
    out = {}
    for H in [1,2,5]:
        for strat in ["A","B","B2"]:
            tr = simulate(dfs,H,strat)
            tr.to_csv(f"/tmp/quick_bt/trades_{strat}_H{H}.csv", index=False)
            out[f"{strat}_H{H}"] = dict(extra=metrics(tr,*EXTRA), train=metrics(tr,*TRAIN), valid=metrics(tr,*VALID))
            # abstention: candidate minutes per split
            for split,(lo,hi) in [("extra",EXTRA),("train",TRAIN),("valid",VALID)]:
                cand_min = sum(int((((df.t>=lo)&(df.t<hi))&(df.conf>=78)&(df.direction!=0)).sum()) for df in dfs.values())
                b_min = sum(int((candidates(df,H,"B") & (df.t.values>=np.datetime64(lo.tz_localize(None))) &
                                 (df.t.values<np.datetime64(hi.tz_localize(None)))).sum()) for df in dfs.values())
                out[f"{strat}_H{H}"][split+"_cand_minutes"] = cand_min
                out[f"{strat}_H{H}"][split+"_B_minutes"] = b_min
    # sensitivities on validation, H=5 and H=1: cost variants
    sens = {}
    for H in [1,5]:
        for strat in ["A","B"]:
            for label,cost in [("fee_only_0.10",FEE_RT),("base_0.12",COST_RT),("slip2bp_0.14",0.0014)]:
                tr = simulate(dfs,H,strat,cost=cost)
                sens[f"{strat}_H{H}_{label}"] = metrics(tr,*VALID)
    # per-symbol validation H=1,5
    persym = {}
    for H in [1,5]:
        for strat in ["A","B"]:
            tr = simulate(dfs,H,strat)
            for sym in SYMBOLS:
                persym[f"{strat}_H{H}_{sym}"] = metrics(tr[tr.symbol==sym] if len(tr) else tr,*VALID)
    json.dump(dict(main=out,sens=sens,persym=persym), open("/tmp/quick_bt/results.json","w"), indent=1, default=str)
    for k,v in out.items():
        print(k, "EXTRA", {kk:(round(vv,3) if isinstance(vv,float) else vv) for kk,vv in v["extra"].items()},
              "cand_min", v["extra_cand_minutes"], "B_min", v["extra_B_minutes"])
        print(k, "TRAIN", {kk:(round(vv,3) if isinstance(vv,float) else vv) for kk,vv in v["train"].items()})
        print(k, "VALID", {kk:(round(vv,3) if isinstance(vv,float) else vv) for kk,vv in v["valid"].items()},
              "cand_min", v["valid_cand_minutes"], "B_min", v["valid_B_minutes"])
    print("\nREGIME price change % per split")
    for sym,df in dfs.items():
        row={}
        for name,(lo,hi) in [("extra",EXTRA),("train",TRAIN),("valid",VALID)]:
            d=df[(df.t>=lo)&(df.t<hi)]; row[name]=round(float((d.close.iloc[-1]/d.close.iloc[0]-1)*100),1)
        print(sym,row)
    print("\nCONF BUCKETS A H=5 (gross mean %, win gross %)")
    tr=simulate(dfs,5,"A")
    for name,(lo,hi) in [("train",TRAIN),("valid",VALID)]:
        x=tr[(tr.t>=lo)&(tr.t<hi)]
        for a,b in [(78,84),(85,89),(90,94)]:
            y=x[(x.conf>=a)&(x.conf<=b)]
            if len(y): print(name,a,b,"n",len(y),"gross_mean%",round(float(y.gross.mean()*100),4),
                             "win_gross%",round(float((y.gross>0).mean()*100),1))
    print("\nSENS valid"); [print(k,{kk:(round(vv,3) if isinstance(vv,float) else vv) for kk,vv in v.items()}) for k,v in sens.items()]
    print("\nPERSYM valid"); [print(k,{kk:(round(vv,3) if isinstance(vv,float) else vv) for kk,vv in v.items()}) for k,v in persym.items()]
