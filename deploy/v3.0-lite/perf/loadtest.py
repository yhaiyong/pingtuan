#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
拼团 v3.0 —— 零依赖压测脚本（只用 Python 标准库，服务器无需安装任何东西）

压测两条核心接口：
  read  试算/查团   POST /api/v1/gbm/index/query_group_buy_market_config
  lock  锁单        POST /api/v1/gbm/trade/lock_market_pay_order

关键设计（对着这套部署的坑来的）：
  1) 试算接口有 @RateLimiterAccessInterceptor(key="userId", permitsPerSecond=1.0)，
     按 userId 每秒 1 次。所以**每个请求都用全新 userId**，否则满屏「接口限流」，
     而且 blacklistCount=1 还可能把用户打进黑名单。
  2) 活动 take_limit_count=1（每人限购 1 次），同一 userId 第二次锁单会被业务拒绝。
     所以锁单模式也**每个请求一个新 userId + 新 outTradeNo**（outTradeNo ≤ 12 字符且唯一）。
  3) 用线程池真并发（urllib 是阻塞的，asyncio 里直接调会变串行）。

用法：
  python3 loadtest.py --mode read --concurrency 20 --duration 60
  python3 loadtest.py --mode lock --concurrency 10 --duration 60 --activity 100202

参数：
  --base       拼团服务地址（默认 http://127.0.0.1:18091，压测机在别的机器就换成内网 IP）
  --mode       read | lock
  --concurrency 并发线程数
  --duration   持续秒数
  --goods      商品 ID，默认 9890002
  --activity   活动 ID，默认 100202（lock 模式必填且要和 goods 匹配）
  --timeout    单请求超时秒，默认 10
"""
import argparse
import json
import threading
import time
import urllib.error
import urllib.request
from collections import Counter

# ---------------------------------------------------------------- 全局状态
lock = threading.Lock()
latencies = []          # 毫秒
outcomes = Counter()    # "ok" / "http:500" / "限流:..." / "错误:..."
seq = 0                 # 递增序号，用于生成唯一 userId / outTradeNo
stop_at = 0.0

BASE36 = "0123456789abcdefghijklmnopqrstuvwxyz"


def b36(n, width=11):
    s = ""
    while n:
        n, r = divmod(n, 36)
        s = BASE36[r] + s
    return s.rjust(width, "0")[-width:]


def next_ids():
    """返回 (userId, outTradeNo)，保证全局唯一"""
    global seq
    with lock:
        seq += 1
        n = seq
    return "perf%d" % n, "P" + b36(n)


def post(url, payload, timeout):
    data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers={"Content-Type": "application/json"})
    t0 = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            body = r.read()
        return (time.perf_counter() - t0) * 1000, r.status, body
    except urllib.error.HTTPError as e:
        return (time.perf_counter() - t0) * 1000, e.code, e.read()
    except Exception as e:  # 连接拒绝 / 超时
        return (time.perf_counter() - t0) * 1000, 0, str(e).encode()


def worker(args, read_url, lock_url):
    while time.time() < stop_at:
        uid, trade_no = next_ids()
        if args.mode == "read":
            url = read_url
            payload = {"userId": uid, "source": "s01", "channel": "c01", "goodsId": args.goods}
        else:
            url = lock_url
            payload = {"userId": uid, "source": "s01", "channel": "c01",
                       "goodsId": args.goods, "activityId": args.activity,
                       "outTradeNo": trade_no}

        ms, status, body = post(url, payload, args.timeout)

        tag = "ok"
        try:
            obj = json.loads(body.decode("utf-8", "ignore"))
            code, info = obj.get("code"), obj.get("info") or ""
            if code != "0000":
                tag = "业务:%s" % (info or code)
            elif status != 200:
                tag = "http:%s" % status
        except Exception:
            tag = "http:%s(非JSON)" % status

        with lock:
            latencies.append(ms)
            outcomes[tag] += 1


def pct(sorted_list, p):
    if not sorted_list:
        return 0.0
    k = int(len(sorted_list) * p / 100.0)
    return sorted_list[min(k, len(sorted_list) - 1)]


def main():
    global stop_at
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://127.0.0.1:18091")
    ap.add_argument("--mode", choices=["read", "lock"], default="read")
    ap.add_argument("--concurrency", type=int, default=10)
    ap.add_argument("--duration", type=int, default=60)
    ap.add_argument("--goods", default="9890002")
    ap.add_argument("--activity", type=int, default=100202)
    ap.add_argument("--timeout", type=int, default=10)
    args = ap.parse_args()

    read_url = args.base.rstrip("/") + "/api/v1/gbm/index/query_group_buy_market_config"
    lock_url = args.base.rstrip("/") + "/api/v1/gbm/trade/lock_market_pay_order"
    target = read_url if args.mode == "read" else lock_url

    print("=" * 68)
    print(" 拼团压测  mode=%s  concurrency=%d  duration=%ds" % (args.mode, args.concurrency, args.duration))
    print(" target = %s" % target)
    print(" goods=%s activity=%s" % (args.goods, args.activity))
    if args.mode == "lock":
        print(" ⚠️  lock 模式会真实写入 group_buy_order_list / pay_order，压完记得清理")
    print("=" * 68)

    # 冒烟：先打 1 发确认接口/参数没问题
    ms, status, body = post(target, {"userId": "perf-boot", "source": "s01", "channel": "c01",
                                     "goodsId": args.goods, "activityId": args.activity,
                                     "outTradeNo": "Pboot0000001"}, args.timeout)
    print(" 冒烟请求: %.0fms http=%s  %s" % (ms, status, body.decode("utf-8", "ignore")[:160]))
    print("-" * 68)

    stop_at = time.time() + args.duration
    threads = [threading.Thread(target=worker, args=(args, read_url, lock_url), daemon=True)
               for _ in range(args.concurrency)]
    t0 = time.time()
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    elapsed = time.time() - t0

    with lock:
        total = len(latencies)
        s = sorted(latencies)
        oc = outcomes.copy()

    ok = oc.get("ok", 0)
    print("\n结果（%.1f 秒）" % elapsed)
    print("  总请求 : %d" % total)
    print("  QPS    : %.1f" % (total / elapsed if elapsed else 0))
    print("  成功   : %d (%.1f%%)" % (ok, ok * 100.0 / total if total else 0))
    print("  延迟ms : p50=%.0f  p90=%.0f  p95=%.0f  p99=%.0f  max=%.0f  avg=%.0f"
          % (pct(s, 50), pct(s, 90), pct(s, 95), pct(s, 99), s[-1] if s else 0,
             sum(s) / len(s) if s else 0))
    if len(oc) > 1 or ok != total:
        print("  结果分布:")
        for k, v in oc.most_common(8):
            print("    %-28s %d" % (k, v))
    print()


if __name__ == "__main__":
    main()
