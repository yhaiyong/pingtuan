#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
优惠券查询接口压测：精确控制 RPS + 统计分位延迟
======================================================
为什么不用 JMeter 跑这个场景：
  1. 目标延迟是毫秒级（P95 < 5ms），必须排除公网 RTT 与本机代理干扰
     → 加压器放在服务器上走 loopback
  2. 需要"每秒精确发 200 个请求"的恒定速率，令牌桶实现比 JMeter 的
     Constant Throughput Timer 更直观、误差更小

用法（在服务器上执行）：
  python3 coupon_query_load.py --rps 200 --duration 60 --threads 8 \
      --coupon-file coupons.txt
"""
import argparse, http.client, json, sys, threading, time

ap = argparse.ArgumentParser()
ap.add_argument("--host", default="127.0.0.1")
ap.add_argument("--port", type=int, default=18091)
ap.add_argument("--rps", type=int, default=200, help="每秒请求数")
ap.add_argument("--duration", type=int, default=60)
ap.add_argument("--threads", type=int, default=8)
ap.add_argument("--coupon-file", default="coupons.txt", help="每行一个券码")
args = ap.parse_args()

with open(args.coupon_file) as f:
    COUPONS = [line.strip() for line in f if line.strip()]
if not COUPONS:
    print("券码文件为空")
    sys.exit(1)

lat = []
codes = {}
ok = 0
fail = 0
lock = threading.Lock()
start_at = time.time() + 1.0
stop_at = start_at + args.duration


def worker(tid):
    global ok, fail
    idx = tid
    # 每个线程复用一条长连接（keep-alive），避免把建连时间算进延迟
    conn = http.client.HTTPConnection(args.host, args.port, timeout=10)
    while True:
        now = time.time()
        if now >= stop_at:
            break
        # 令牌桶：按全局目标速率计算下一个允许发送的时刻
        seq = next_seq()
        due = start_at + seq / float(args.rps)
        sleep_for = due - time.time()
        if sleep_for > 0:
            time.sleep(sleep_for)

        coupon = COUPONS[idx % len(COUPONS)]
        idx += args.threads
        path = "/api/v1/gbm/coupon/query?couponNo=" + coupon
        t0 = time.time()
        try:
            conn.request("GET", path, headers={"Connection": "keep-alive"})
            resp = conn.getresponse()
            body = resp.read()
            cost = (time.time() - t0) * 1000.0
            data = json.loads(body.decode()) if body else {}
            code = data.get("code", "EMPTY")
            with lock:
                lat.append(cost)
                codes[code] = codes.get(code, 0) + 1
                if code == "0000":
                    ok += 1
                else:
                    fail += 1
        except Exception as e:
            with lock:
                fail += 1
                codes["EXC:" + str(e)[:30]] = codes.get("EXC:" + str(e)[:30], 0) + 1
            try:
                conn.close()
            except Exception:
                pass
            conn = http.client.HTTPConnection(args.host, args.port, timeout=10)
    try:
        conn.close()
    except Exception:
        pass


_seq = 0
_seq_lock = threading.Lock()


def next_seq():
    global _seq
    with _seq_lock:
        _seq += 1
        return _seq


def pct(v, q):
    if not v:
        return 0
    s = sorted(v)
    return s[min(int(len(s) * q / 100), len(s) - 1)]


threads = [threading.Thread(target=worker, args=(i,)) for i in range(args.threads)]
t0 = time.time()
for t in threads:
    t.start()
for t in threads:
    t.join()
elapsed = time.time() - t0

total = ok + fail
print("=" * 60)
print("优惠券查询压测  目标 %d RPS  并发 %d  时长 %.1fs" % (args.rps, args.threads, elapsed))
print("=" * 60)
print("请求总数 %d   成功 %d   失败 %d   成功率 %.2f%%" %
      (total, ok, fail, ok * 100.0 / max(total, 1)))
print("实际 RPS %.1f   (目标 %d)" % (total / elapsed, args.rps))
print("")
print("延迟(ms): p50=%d  p90=%d  p95=%d  p99=%d  max=%d" %
      (pct(lat, 50), pct(lat, 90), pct(lat, 95), pct(lat, 99), max(lat) if lat else 0))
print("平均 %.2f ms" % (sum(lat) / len(lat) if lat else 0))
print("")
print("响应码分布:", codes)
