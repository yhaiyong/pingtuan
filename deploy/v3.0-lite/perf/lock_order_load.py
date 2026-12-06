#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
锁单接口吞吐压测（loopback）
================================
为什么要单独写：
  锁单是写链路，每请求要写 group_buy_order + group_buy_order_list，
  并且会先按 (user_id, out_trade_no) 查一次是否已存在 —— 这正是索引优化的目标。

  用 fixed 线程数跑满，测"饱和吞吐"，并对比加索引前后的差异。

用法：
  python3 lock_order_load.py --threads 40 --duration 30 --run k1
"""
import argparse, http.client, json, sys, threading, time

ap = argparse.ArgumentParser()
ap.add_argument("--host", default="127.0.0.1")
ap.add_argument("--port", type=int, default=18091)
ap.add_argument("--threads", type=int, default=40)
ap.add_argument("--duration", type=int, default=30)
ap.add_argument("--run", default="k1", help="轮次前缀（保证跨轮 userId/单号唯一）")
ap.add_argument("--rps", type=int, default=0,
                help="0=不限速(饱和吞吐压测)；>0=恒定该速率（令牌桶定速，测该负载下的延迟）")
ap.add_argument("--goods", default="9890002")
ap.add_argument("--activity", type=int, default=100202)
args = ap.parse_args()

lock = threading.Lock()
lat = []
codes = {}
ok = 0
fail = 0
_seq = 0
_seq_lock = threading.Lock()
start_at = time.time() + 1.0
stop_at = start_at + args.duration


def next_seq():
    global _seq
    with _seq_lock:
        _seq += 1
        return _seq


def worker(tid):
    global ok, fail
    conn = http.client.HTTPConnection(args.host, args.port, timeout=15)
    while time.time() < stop_at:
        n = next_seq()

        # 定速模式：按全局序号计算本次请求应当发出的时刻，早到就等待
        if args.rps > 0:
            sleep_for = (start_at + n / float(args.rps)) - time.time()
            if sleep_for > 0:
                time.sleep(sleep_for)

        uid = "%s-%d-%d" % (args.run, tid, n)
        trade_no = ("%s%d" % (args.run, n))[:12]
        body = json.dumps({
            "userId": uid, "source": "s01", "channel": "c01",
            "goodsId": args.goods, "activityId": args.activity,
            "outTradeNo": trade_no,
            "notifyConfigVO": {"notifyType": "MQ"}
        })
        t0 = time.time()
        try:
            conn.request("POST", "/api/v1/gbm/trade/lock_market_pay_order",
                         body=body, headers={"Content-Type": "application/json"})
            resp = conn.getresponse()
            raw = resp.read()
            cost = (time.time() - t0) * 1000.0
            data = json.loads(raw.decode()) if raw else {}
            code = data.get("code", "EMPTY")
        except Exception as e:
            code, cost = "EXC:" + str(e)[:30], 0
            try:
                conn.close()
            except Exception:
                pass
            conn = http.client.HTTPConnection(args.host, args.port, timeout=15)
        with lock:
            lat.append(cost)
            codes[code] = codes.get(code, 0) + 1
            if code == "0000":
                ok += 1
            else:
                fail += 1
    try:
        conn.close()
    except Exception:
        pass


def pct(v, q):
    if not v:
        return 0
    s = sorted(v)
    return s[min(int(len(s) * q / 100), len(s) - 1)]


ts = [threading.Thread(target=worker, args=(i,)) for i in range(args.threads)]
t0 = time.time()
for t in ts:
    t.start()
for t in ts:
    t.join()
elapsed = time.time() - t0

total = ok + fail
print("=" * 60)
print("锁单接口压测  并发 %d  时长 %.1fs  RUN=%s" % (args.threads, elapsed, args.run))
print("=" * 60)
print("请求 %d   成功 %d   失败 %d   成功率 %.2f%%" % (total, ok, fail, ok * 100.0 / max(total, 1)))
print(">>> 锁单 TPS: %.1f   (QPS %.1f)" % (ok / elapsed, total / elapsed))
print("延迟(ms): p50=%d  p90=%d  p95=%d  p99=%d  max=%d" %
      (pct(lat, 50), pct(lat, 90), pct(lat, 95), pct(lat, 99), max(lat) if lat else 0))
print("响应码分布:", codes)
