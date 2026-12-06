#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
门店核销压测 + 并发重复核销拦截验证
=========================================
场景一（吞吐）：N 个线程各自核销**不同**券码，测核销 QPS 与分位延迟
场景二（正确性）：M 个线程同时核销**同一张**券，期望只有 1 个成功，其余 E0201

用法：
  python3 coupon_redeem_load.py --mode throughput --threads 20 --duration 30 --coupon-file redeem.txt
  python3 coupon_redeem_load.py --mode duplicate --threads 20 --coupon-no CPQ0000000000001
"""
import argparse, http.client, json, threading, time, sys

ap = argparse.ArgumentParser()
ap.add_argument("--host", default="127.0.0.1")
ap.add_argument("--port", type=int, default=18091)
ap.add_argument("--mode", default="throughput", choices=["throughput", "duplicate"])
ap.add_argument("--threads", type=int, default=20)
ap.add_argument("--duration", type=int, default=30)
ap.add_argument("--store", default="STORE-001")
ap.add_argument("--operator", default="perf-bot")
ap.add_argument("--coupon-file", default="redeem.txt")
ap.add_argument("--coupon-no", default="")
args = ap.parse_args()

lock = threading.Lock()
lat = []
codes = {}
dup_redeemed_in_this_run = set()   # duplicate 模式下用于校验唯一成功

COUPONS = []
if args.mode == "throughput":
    with open(args.coupon_file) as f:
        COUPONS = [line.strip() for line in f if line.strip()]
    if not COUPONS:
        print("券码文件为空")
        sys.exit(1)


def post_redeem(conn, coupon_no):
    body = json.dumps({"couponNo": coupon_no, "storeId": args.store, "operator": args.operator})
    t0 = time.time()
    conn.request("POST", "/api/v1/gbm/coupon/redeem", body=body,
                 headers={"Content-Type": "application/json"})
    resp = conn.getresponse()
    raw = resp.read()
    cost = (time.time() - t0) * 1000.0
    data = json.loads(raw.decode()) if raw else {}
    return data.get("code", "EMPTY"), cost


def worker(tid, start_at, stop_at, results):
    conn = http.client.HTTPConnection(args.host, args.port, timeout=15)
    idx = tid
    while True:
        if time.time() >= stop_at:
            break
        coupon = args.coupon_no if args.mode == "duplicate" else COUPONS[idx % len(COUPONS)]
        idx += args.threads
        try:
            code, cost = post_redeem(conn, coupon)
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
            results.append(code)
    try:
        conn.close()
    except Exception:
        pass


def pct(v, q):
    if not v:
        return 0
    s = sorted(v)
    return s[min(int(len(s) * q / 100), len(s) - 1)]


if args.mode == "duplicate":
    # 同一张券，所有线程只发一次，同时开火
    barrier = threading.Barrier(args.threads)
    results = []
    codes = {}
    lat = []

    def once(tid):
        conn = http.client.HTTPConnection(args.host, args.port, timeout=15)
        barrier.wait()
        try:
            code, cost = post_redeem(conn, args.coupon_no)
        except Exception as e:
            code, cost = "EXC:" + str(e)[:30], 0
        with lock:
            results.append(code)
            lat.append(cost)
            codes[code] = codes.get(code, 0) + 1
        try:
            conn.close()
        except Exception:
            pass

    ts = [threading.Thread(target=once, args=(i,)) for i in range(args.threads)]
    for t in ts:
        t.start()
    for t in ts:
        t.join()

    success = codes.get("0000", 0)
    duplicate = codes.get("E0201", 0)
    print("=" * 60)
    print("并发重复核销验证  券码 %s  并发 %d" % (args.coupon_no, args.threads))
    print("=" * 60)
    print("响应码分布:", codes)
    print("")
    print("成功核销 %d 次   重复拦截(E0201) %d 次" % (success, duplicate))
    if success == 1:
        print(">>> 结论：并发下只成功 1 次，重复核销被正确拦截 ✅")
    else:
        print(">>> 结论：异常！成功次数 = %d，期望 1 ❌" % success)
    sys.exit(0 if success == 1 else 2)

# throughput 模式
start_at = time.time() + 0.5
stop_at = start_at + args.duration
results = []
threads = [threading.Thread(target=worker, args=(i, start_at, stop_at, results)) for i in range(args.threads)]
t0 = time.time()
for t in threads:
    t.start()
for t in threads:
    t.join()
elapsed = time.time() - t0

total = len(results)
ok = codes.get("0000", 0)
print("=" * 60)
print("门店核销压测  并发 %d  时长 %.1fs  门店 %s" % (args.threads, elapsed, args.store))
print("=" * 60)
print("核销请求 %d   成功 %d   失败 %d   核销 TPS %.1f" %
      (total, ok, total - ok, ok / elapsed))
print("延迟(ms): p50=%d  p90=%d  p95=%d  p99=%d  max=%d" %
      (pct(lat, 50), pct(lat, 90), pct(lat, 95), pct(lat, 99), max(lat) if lat else 0))
print("响应码分布:", codes)
