#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
拼团全链路压测：成团 TPS
========================================
一个「业务事务」= 一次成功成团 = 4 个 HTTP 请求：
  ① 锁单A（不传 teamId）→ 开团，返回 teamId
  ② 锁单B（传 teamId）  → 参团，lock_count 到 target
  ③ 结算A               → complete_count +1
  ④ 结算B               → complete_count 到 target → 成团，写 notify_task

指标定义：
  QPS       = 总请求数 / 时长
  成团 TPS  = 成功成团数 / 时长   （成功 = 4 步全部 code=0000）

为什么要用脚本而不是纯 JMeter：
  每轮迭代需要一个「只递增一次」的序号给 A/B 两个用户和两个单号，
  JMeter 的 ${__counter()} 每次求值都会自增，跨 4 个请求复用同一值不方便；
  脚本里用一个全局计数器即可保证。

用法：
  python fullchain_loadtest.py --threads 20 --duration 60 --run r1 \
      --host 123.207.243.175 --port 80
"""
import argparse, json, threading, time, urllib.request, urllib.error
import collections, itertools, sys

ap = argparse.ArgumentParser()
ap.add_argument("--host", default="123.207.243.175")
ap.add_argument("--port", type=int, default=80)
ap.add_argument("--threads", type=int, default=20)
ap.add_argument("--duration", type=int, default=60)
ap.add_argument("--run", default="r1", help="轮次前缀，2 字符以内，用于保证跨轮唯一")
ap.add_argument("--goods", default="9890002")
ap.add_argument("--activity", type=int, default=100202)
args = ap.parse_args()

# 关键：绕过系统代理！
# urllib 默认读取 Windows 的代理设置（本机开着 127.0.0.1:7890），
# 走代理会让压测数据失真：延迟放大 5 倍（40ms -> 203ms），
# 且代理节点不稳定时返回 502，被误判成服务端故障。
# JMeter 默认不走系统代理，所以之前的 JMeter 数据不受影响。
_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))

BASE = "http://%s:%d" % (args.host, args.port)
LOCK = BASE + "/api/v1/gbm/trade/lock_market_pay_order"
SETTLE = BASE + "/api/v1/gbm/trade/settlement_market_pay_order"

_seq = itertools.count(1)
_seq_lock = threading.Lock()
stat_lock = threading.Lock()

# 统计容器
steps = {"lockA": [], "lockB": [], "settleA": [], "settleB": []}
errors = collections.Counter()
tx_ok = 0
tx_fail = 0
tx_latency = []
stop_at = 0


def post(url, payload, timeout=15):
    body = json.dumps(payload).encode()
    req = urllib.request.Request(url, data=body, headers={"Content-Type": "application/json"})
    t0 = time.time()
    try:
        with _OPENER.open(req, timeout=timeout) as r:
            data = json.loads(r.read().decode())
        return data, (time.time() - t0) * 1000.0
    except Exception as e:
        return {"code": "EXC", "info": str(e)[:60]}, (time.time() - t0) * 1000.0


def worker():
    global tx_ok, tx_fail
    while time.time() < stop_at:
        with _seq_lock:
            n = next(_seq)
        uid_a = "%s-A-%d" % (args.run, n)
        uid_b = "%s-B-%d" % (args.run, n)
        no_a = ("%sa%d" % (args.run, n))[:12]
        no_b = ("%sb%d" % (args.run, n))[:12]
        notify = {"notifyType": "MQ"}
        lat = []
        ok = True

        # ① 锁单A：开团
        r1, l1 = post(LOCK, dict(userId=uid_a, source="s01", channel="c01",
                                 goodsId=args.goods, activityId=args.activity,
                                 outTradeNo=no_a, notifyConfigVO=notify))
        lat.append(l1)
        team = (r1.get("data") or {}).get("teamId")
        if r1.get("code") != "0000" or not team:
            with stat_lock:
                errors["lockA:%s(%s)" % (r1.get("code"), r1.get("info", "")[:24])] += 1
            ok = False

        if ok:
            # ② 锁单B：参团
            r2, l2 = post(LOCK, dict(userId=uid_b, teamId=team, source="s01",
                                     channel="c01", goodsId=args.goods,
                                     activityId=args.activity, outTradeNo=no_b,
                                     notifyConfigVO=notify))
            lat.append(l2)
            if r2.get("code") != "0000":
                with stat_lock:
                    errors["lockB:%s(%s)" % (r2.get("code"), r2.get("info", "")[:24])] += 1
                ok = False

        if ok:
            # ③ 结算A
            now_ms = int(time.time() * 1000)
            r3, l3 = post(SETTLE, dict(userId=uid_a, source="s01", channel="c01",
                                       outTradeNo=no_a, outTradeTime=now_ms))
            lat.append(l3)
            if r3.get("code") != "0000":
                with stat_lock:
                    errors["settleA:%s(%s)" % (r3.get("code"), r3.get("info", "")[:24])] += 1
                ok = False

        if ok:
            # ④ 结算B：触发成团
            r4, l4 = post(SETTLE, dict(userId=uid_b, source="s01", channel="c01",
                                       outTradeNo=no_b, outTradeTime=int(time.time() * 1000)))
            lat.append(l4)
            if r4.get("code") != "0000":
                with stat_lock:
                    errors["settleB:%s(%s)" % (r4.get("code"), r4.get("info", "")[:24])] += 1
                ok = False

        with stat_lock:
            names = ["lockA", "lockB", "settleA", "settleB"]
            for i, l in enumerate(lat):
                steps[names[i]].append(l)
            if ok:
                tx_ok += 1
                tx_latency.append(sum(lat))
            else:
                tx_fail += 1


def pct(vals, q):
    if not vals:
        return 0
    s = sorted(vals)
    return s[min(int(len(s) * q / 100), len(s) - 1)]


t0 = time.time()
stop_at = t0 + args.duration
threads_ = [threading.Thread(target=worker) for _ in range(args.threads)]
for t in threads_:
    t.start()
for t in threads_:
    t.join()
elapsed = time.time() - t0

total_req = sum(len(v) for v in steps.values())
print("=" * 62)
print("全链路压测  RUN=%s  并发=%d  时长=%.1fs" % (args.run, args.threads, elapsed))
print("=" * 62)
print("业务事务（成团）  成功 %d   失败 %d   成功率 %.2f%%" %
      (tx_ok, tx_fail, tx_ok * 100.0 / max(tx_ok + tx_fail, 1)))
print("")
print("  >>> 成团 TPS        : %.2f 次/秒" % (tx_ok / elapsed))
print("  >>> 请求 QPS        : %.2f 请求/秒" % (total_req / elapsed))
print("  >>> 每事务平均请求数 : %.2f" % (total_req / max(tx_ok + tx_fail, 1)))
print("")
print("成团事务端到端延迟（4 步合计，ms）: p50=%d p95=%d p99=%d max=%d" %
      (pct(tx_latency, 50), pct(tx_latency, 95), pct(tx_latency, 99),
       max(tx_latency) if tx_latency else 0))
print("")
print("分步延迟（ms）:")
for k in ["lockA", "lockB", "settleA", "settleB"]:
    v = steps[k]
    if v:
        print("  %-8s n=%5d  avg=%4d  p50=%4d  p95=%4d  p99=%4d  max=%5d" %
              (k, len(v), sum(v) / len(v), pct(v, 50), pct(v, 95), pct(v, 99), max(v)))
print("")
if errors:
    print("失败分布:")
    for k, c in errors.most_common(10):
        print("  %-40s x %d" % (k[:40], c))
else:
    print("失败分布: 无")
