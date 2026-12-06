#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
拼团交易平台 —— 零依赖压测脚本 v2（只用标准库）

改进点：
  1. 支持 GET/POST，新增 dcc 模式（不查库，作为对照实验）
  2. 结束时打印压测进程自身 CPU 占用，用于判断"是否是压测端瓶颈"
  3. --tag 给 userId 加前缀，多进程并行时不会撞限流

模式：
  dcc   : GET /api/v1/gbm/dcc/update_config  （不查库，纯 Redis 发布）
  index : POST 试算（查 3~5 次 DB）
  lock  : POST 锁单（Redis 占库存 + DB 事务）
  pay   : POST 小商城下单（跨服务调用 + RSA 签名）
"""
import argparse
import json
import os
import resource
import threading
import time
from http.client import HTTPConnection


class Stats:
    def __init__(self):
        self.lat = []
        self.errs = {}
        self.lock = threading.Lock()

    def ok(self, ms):
        with self.lock:
            self.lat.append(ms)

    def err(self, k):
        with self.lock:
            self.errs[k] = self.errs.get(k, 0) + 1


def pct(s, p):
    if not s:
        return 0.0
    return s[int(round((len(s) - 1) * p))]


def build(mode, tag, wid, seq):
    uid = "%s-%d-%d" % (tag, wid, seq)
    if mode == "dcc":
        return "GET", "/api/v1/gbm/dcc/update_config?key=benchProbe&value=0", None
    if mode == "index":
        return "POST", "/api/v1/gbm/index/query_group_buy_market_config", \
            {"userId": uid, "source": "s01", "channel": "c01", "goodsId": "9890002"}
    if mode == "lock":
        otn = ("%02d%06d%04d" % (wid, seq % 1000000, int(time.time()) % 10000))[:12]
        return "POST", "/api/v1/gbm/trade/lock_market_pay_order", {
            "userId": uid, "teamId": None, "activityId": 100202, "goodsId": "9890002",
            "source": "s01", "channel": "c01", "outTradeNo": otn,
            "notifyConfigVO": {"notifyType": "MQ", "notifyMQ": "topic.team_success", "notifyUrl": None},
        }
    if mode == "pay":
        return "POST", "/api/v1/alipay/create_pay_order", \
            {"userId": uid, "productId": "9890002", "marketType": 0}
    raise SystemExit("unknown mode " + mode)


def worker(host, port, mode, tag, stop_at, wid, st, timeout):
    conn = HTTPConnection(host, port, timeout=timeout)
    seq = 0
    while time.time() < stop_at:
        seq += 1
        method, path, body = build(mode, tag, wid, seq)
        payload = json.dumps(body).encode() if body is not None else None
        headers = {"Content-Type": "application/json"} if payload else {}
        t0 = time.perf_counter()
        try:
            conn.request(method, path, payload, headers)
            resp = conn.getresponse()
            raw = resp.read()
            ms = (time.perf_counter() - t0) * 1000.0
            if resp.status != 200:
                st.err("HTTP%d" % resp.status)
                conn.close(); conn = HTTPConnection(host, port, timeout=timeout)
                continue
            try:
                j = json.loads(raw)
            except Exception:
                st.err("bad-json"); continue
            if j.get("code") == "0000":
                st.ok(ms)
            else:
                st.err("code=%s:%s" % (j.get("code"), str(j.get("info"))[:24]))
        except Exception as e:
            st.err(type(e).__name__)
            try:
                conn.close()
            except Exception:
                pass
            conn = HTTPConnection(host, port, timeout=timeout)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=18091)
    ap.add_argument("--mode", required=True, choices=["dcc", "index", "lock", "pay"])
    ap.add_argument("--conc", type=int, default=20)
    ap.add_argument("--duration", type=int, default=15)
    ap.add_argument("--timeout", type=int, default=20)
    ap.add_argument("--tag", default="bench")
    ap.add_argument("--label", default="")
    a = ap.parse_args()

    self0 = resource.getrusage(resource.RUSAGE_SELF)
    st = Stats()
    stop_at = time.time() + a.duration
    ts = [threading.Thread(target=worker,
                           args=(a.host, a.port, a.mode, a.tag, stop_at, i, st, a.timeout),
                           daemon=True) for i in range(a.conc)]
    t0 = time.time()
    for t in ts:
        t.start()
    for t in ts:
        t.join()
    wall = time.time() - t0
    self1 = resource.getrusage(resource.RUSAGE_SELF)
    cpu_s = (self1.ru_utime - self0.ru_utime) + (self1.ru_stime - self0.ru_stime)

    lat = sorted(st.lat)
    n = len(lat)
    fails = sum(st.errs.values())
    print("---- %s ----" % (a.label or a.mode))
    print("  并发=%d 时长=%.1fs 总数=%d 成功=%d 失败=%d TPS=%.1f"
          % (a.conc, wall, n + fails, n, fails, n / wall if wall else 0))
    if n:
        print("  延迟ms avg=%.1f P50=%.1f P90=%.1f P95=%.1f P99=%.1f max=%.1f"
              % (sum(lat) / n, pct(lat, .5), pct(lat, .9), pct(lat, .95), pct(lat, .99), lat[-1]))
    print("  压测进程自身CPU=%.0f%% 核（>75%% 说明压测端可能成为瓶颈）" % (cpu_s / wall * 100 if wall else 0))
    if st.errs:
        top = sorted(st.errs.items(), key=lambda kv: -kv[1])[:4]
        print("  错误: " + ", ".join("%s×%d" % kv for kv in top))
    print()


if __name__ == "__main__":
    main()
