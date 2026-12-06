# JMeter 压测执行 SOP（按测试工程师流程）

> 以 group-buy-market v3.0 为例，所有命令、参数、数字均为本项目实际值。

---

## 阶段 0：定义压测目标（不做这步，后面全是白干）

测试工程师拿到需求，先写「压测方案」，哪怕只有半页：

| 项 | 本项目 |
|---|---|
| **压什么** | ① 营销试算（读）`/api/v1/gbm/index/query_group_buy_market_config`<br>② 锁单（写）`/api/v1/gbm/trade/lock_market_pay_order`<br>③ 全链路成团（4 步）|
| **为什么压它** | 读接口流量占比最高且无副作用；写接口是核心交易；全链路反映真实业务容量 |
| **通过标准** | 错误率 < 0.1%、p99 < 1.5s、成团 TPS 可量化 |
| **不压什么** | 支付回调（依赖支付宝网关，压出来是外部系统的性能）、登录/微信（外部依赖）|
| **数据风险** | 锁单会写库、发 MQ，压完必须清理 |
| **回滚预案** | 压测参数都是环境变量，改回去 `docker compose up -d --force-recreate` 即可 |

---

## 阶段 1：环境与工具准备

### 1.1 装 JMeter（绿色版就够）

```
下载 apache-jmeter-5.6.3.zip → 解压 D:\Software\jmeter\
设 JAVA_HOME（本项目用 JDK8）
JDK 21 也能跑 JMeter，但和被测应用的 JDK 一致更省事
```

建一个启动器固定 JAVA_HOME 和堆大小（JMeter 默认堆 512m，压测时不够）：

```bat
set "JAVA_HOME=D:\environments\java\jdk_1.8"
set "HEAP=-Xms256m -Xmx1024m"
cd /d "%~dp0"
call "%~dp0jmeter.bat" %*
```

### 1.2 确认被测环境可观测

压测不是只看客户端数字，**必须先确认服务端指标可读**：

```bash
# Spring Boot Actuator 是否开放
curl http://127.0.0.1:18091/actuator/health
curl http://127.0.0.1:18091/actuator/metrics/tomcat.threads.config.max   # 线程数上限
curl http://127.0.0.1:18091/actuator/metrics/jvm.memory.used             # 堆占用
curl http://127.0.0.1:18091/actuator/metrics/jvm.gc.pause                # GC 累计系数
curl http://127.0.0.1:18091/actuator/metrics/http.server.requests        # 请求计数（用于对账）
```

### 1.3 记录基线（压测前必做）

```bash
free -m                                   # 内存水位
docker stats --no-stream                  # 各容器占用
mysql> select count(*) from group_buy_order_list;      # 数据基线
rabbitmqctl list_queues name messages     # MQ 积压
```

本项目基线：团 0 / 明细 0 / notify_task 35 / 5 个 MQ 队列全 0 / 可用内存 1623MB。

### 1.4 确认网络路径（容易被忽略）

```
本机 JMeter ──公网──> nginx:80 ──> 容器:18091 ──> MySQL/Redis
```

- **代理**：如果本机开着 HTTP 代理，JMeter 默认**不走**系统代理（Java 的 http.proxyHost 未设即为直连）；
  但如果是 **TUN/透明代理**，会劫持所有流量 → 延迟数据失真。
- 验证方法：`ping` / 单请求手工测 5 次，看 RTT 是否稳定。

---

## 阶段 2：接口契约确认（测试工程师的必修课）

**先手工打通一次，再写脚本。** 这一步能发现 80% 的脚本问题。

```bash
curl -s -X POST http://123.207.243.175/api/v1/gbm/trade/lock_market_pay_order \
  -H 'Content-Type: application/json' \
  -d '{"userId":"probe01","source":"s01","channel":"c01","goodsId":"9890002",
       "activityId":100202,"outTradeNo":"Pprobe000001",
       "notifyConfigVO":{"notifyType":"MQ"}}'
```

本项目在这一步发现的三个契约问题：

| 现象 | 原因 | 处理 |
|---|---|---|
| `{"code":"0001","info":"未知失败"}` + 日志 NPE | `notifyConfigVO` 未传，Controller 第 71 行直接调 `getNotifyType()` | 必传 `{"notifyType":"MQ"}` |
| 第 2 次同单号返回成功但 teamId 为 null | 单号幂等：查到未支付订单直接返回 | 压测必须每请求唯一单号 |
| 换 userId 仍报 E0103 | 活动 `take_limit_count=1`（每人限购一次） | 压测必须每请求唯一 userId |
| `outTradeTime` 传 `"2026-10-19 07:03:05"` 报 400 | 字段是 `Date`，Jackson 只认毫秒时间戳或 ISO-8601 | 传 `1792395361000` |

**记录成「接口压测约束清单」**，这是写脚本的依据：

| 接口 | 必填 | 唯一性约束 | 字段长度限制 | 成功码 |
|---|---|---|---|---|
| 试算 | userId/source/channel/goodsId | 无 | — | `0000` |
| 锁单 | 以上 + activityId + outTradeNo + **notifyConfigVO** | userId 每活动唯一、outTradeNo 全局唯一 | outTradeNo ≤ **12 字符** | `0000` |
| 结算 | userId/source/channel/outTradeNo/outTradeTime | 同上 | outTradeTime 毫秒 | `0000` |

---

## 阶段 3：编写 JMX 脚本

### 3.1 结构（GUI 只用来编排，不用来跑）

```
Test Plan
├─ 用户定义的变量：GOODS_ID=9890002, ACTIVITY_ID=100202
├─ Thread Group「试算-读」
│   ├─ HTTP Header Manager：Content-Type: application/json
│   ├─ HTTP Request（POST）
│   │   ├─ 协议/域名/端口：http / ${__P(host,123.207.243.175)} / ${__P(port,80)}
│   │   ├─ 路径：/api/v1/gbm/index/query_group_buy_market_config
│   │   ├─ Body Data：
│   │   │   {"userId":"perf-${__threadNum}-${__counter(FALSE)}",
│   │   │    "source":"s01","channel":"c01","goodsId":"${GOODS_ID}"}
│   │   └─ JSON Assertion / Response Assertion：包含 "code":"0000"
│   └─ 线程数 ${__P(THREADS,50)}、Ramp-up 10、调度器时长 ${__P(DURATION,60)}
└─ Thread Group「锁单-写」（enabled=false，用 -J 控制开关）
```

### 3.2 三个关键设计

**(a) 参数化用函数而非固定值**

```jmeter
userId     : perf-${__threadNum}-${__counter(FALSE)}   // 线程号+线程内计数，保证唯一
outTradeNo : ${__P(RUN,r0)}${__counter(TRUE)}          // 全局计数，保证跨线程唯一
```

> ⚠️ `${RUN}` 是**变量**引用，取不到 `-J` 传的属性，会原样发出字面量。
> 必须写 `${__P(RUN,r0)}`。本项目因此产生过 6%~37% 的假错误。

**(b) 断言必须断言业务码，不能只看 HTTP 200**

本项目所有业务失败都返回 **HTTP 200 + 业务码**：

```jmeter
Response Assertion → 字段: 响应数据 → 包含 → "code":"0000"
```

只断 HTTP 200 的话，E0103（限购）会被当成成功。

**(c) 线程组时长用调度器**

Ramp-up 10 秒 + 调度器 60 秒，保证稳态区间足够。

### 3.3 关联（全链路才需要）

成团链路要传递 teamId：

```
HTTP 锁单A → JSON Extractor：$.data.teamId → 变量 teamId（默认 NOTFOUND）
HTTP 锁单B → Body 里用 ${teamId}
```

由于一个事务要 4 个请求且需要「每轮只递增一次」的序号，本项目全链路改用 Python 脚本
（JMeter 的 `${__counter()}` 每次求值都自增，跨 4 个请求复用同一值不方便）。

---

## 阶段 4：小流量试运行（Smoke）

**永远不要第一次就用 100 并发。** 先 5 线程 × 10 秒：

```powershell
jmeter.bat -n -t gbm-loadtest.jmx -l smoke.jtl "-JTHREADS=5" "-JDURATION=10"
```

本项目 smoke 结果：`632 in 00:00:10 = 63.0/s  Avg: 46ms  Err: 0 (0.00%)`

**验证四件事**：
1. 请求能打通（有响应码 200）
2. 断言正确（不是全过也不是全挂）
3. 唯一性参数生效（日志里 userId 不重复）
4. 数据变化符合预期（DB 增加的行数 = 成功请求数）

> 本项目就是用这一步发现 `${RUN}` 没替换的 —— 日志里出现了字面量 `lk-${RUN}-8-1052`。

---

## 阶段 5：基线压测（阶梯加压找拐点）

| 参数 | 取值 | 理由 |
|---|---|---|
| 阶梯 | 10 / 20 / 40 / 50 / 100 / 150 | 低于饱和点和高于饱和点都要有 |
| 每档时长 | 40~60 秒 | 太短受 JIT 预热影响，太长浪费时间 |
| Ramp-up | 10 秒 | 避免瞬时冲击（除非专门测瞬时）|
| 重复次数 | **每组 ≥2 轮，取中位数** | 单次 max 可能 14s 也可能 60s |
| 丢弃 | **第 1 轮** | JIT 预热 + ramp-up 计入窗口，QPS 系统性偏低 |

本项目实测：第 1 轮 QPS 141~155，第 3 轮 217~225 —— **差 50%，不丢首轮就会得出错误结论**。

---

## 阶段 6：正式执行（CLI，绝不用 GUI）

```powershell
$env:JAVA_HOME='D:\environments\java\jdk_1.8'
D:\Software\jmeter\apache-jmeter-5.6.3\bin\jmeter.bat -n `
  -t deploy\v3.0-lite\perf\gbm-loadtest.jmx `
  -l deploy\v3.0-lite\perf\result-100.jtl `
  -e -o deploy\v3.0-lite\perf\report-100 `
  "-JTHREADS=100" "-JDURATION=60"
```

| 参数 | 含义 | 注意 |
|---|---|---|
| `-n` | 非 GUI 模式 | GUI 自己会吃 CPU，100 并发以上测的就变成发压机了 |
| `-t` | 脚本路径 | |
| `-l` | 结果文件 jtl | 每次用新文件，否则追加 |
| `-e -o` | 生成 HTML 报告到目录 | 目录必须不存在 |
| `-Jkey=value` | 覆盖 `${__P(key,default)}` | **值不能含点**（见踩坑 1）|

**同时开服务端采样**（另开一个窗口，每 2~3 秒记一次）：

```bash
while true; do
  echo "$(date +%H:%M:%S) cpu_idle=$(top -bn1 | awk '/Cpu\(s\)/{print $8}') \
mem_avail=$(free -m | awk 'NR==2{print $7}') \
heap=$(curl -s localhost:18091/actuator/metrics/jvm.memory.used | ...) \
gc=$(curl -s localhost:18091/actuator/metrics/jvm.gc.pause | ...)"
  sleep 2
done
```

> ⚠️ `docker stats --no-stream` 每 2 秒跑一次会干扰被测容器，本项目曾因此污染数据。

---

## 阶段 7：结果分析

### 7.1 jtl 里有什么

```
timeStamp, elapsed, label, responseCode, responseMessage, threadName,
dataType, success, failureMessage, bytes, sentBytes, grpThreads,
allThreads, URL, Latency, IdleTime, Connect
```

`elapsed` = 响应时间（ms），`success` = 断言结果，这两列就够算所有指标。

### 7.2 算分位数（JMeter 汇总只给 avg/min/max，没有 p95/p99）

```powershell
$rows = Import-Csv result-100.jtl
$el = @($rows | ForEach-Object { [int]$_.elapsed } | Sort-Object)
$n = $el.Count
"p50=$($el[[int]($n*0.50)]) p95=$($el[[int]($n*0.95)]) p99=$($el[[int]($n*0.99)])"
```

本项目 100 并发：`avg=441 p50=150 p90=1251 p95=2006 p99=3412 max=14587`

### 7.3 看 HTML 报告

`report-100/index.html` 含 TPS 曲线、响应时间分位、错误率，可直接作为报告附件。

### 7.4 三方对账（最容易被跳过、但最能证明结论可信）

| 数据源 | 本项目读数 |
|---|---|
| JMeter 收到响应 | 1,791 |
| 应用实际处理（actuator `http.server.requests`）| **1,792** |
| 数据库写入行数 | 1,228 |
| 断言通过数 | 1,127 |

三个数对得上，才说明"没有丢请求、没有重复计数"。
本项目的空响应误解、假错误，都是靠对账才发现问题在自己这边。

---

## 阶段 8：问题定位与回归（A/B 对照实验）

测试工程师发现性能问题后，要做**单变量对照**，而不是猜。

本项目：怀疑 Tomcat 线程数，于是做三组 × 三轮：

| 组 | max-connections | threads.max | accept-count | p99 中位 |
|---|---|---|---|---|
| A（课程默认）| 20 | 20 | 10 | **5,555 ms** |
| B | 8192 | 100 | 100 | **1,488 ms** ← 采用 |
| C | 8192 | 200 | 100 | 1,909 ms |

流程：改配置 → 重建容器 → **读 actuator 确认生效** → 压 3 轮 → 取中位数对比。

> 关键：**必须验证配置真的生效**。本项目第一次读 `tomcat.threads.config.max` 发现是 20 而不是以为的 200，
> 才知道课程配置按「1核2G」写死了 20 个连接。

回归验证：修复后同参数重压，p99 从 5555 → 1488ms（↓73%），错误率仍为 0。

---

## 阶段 9：报告与结论

一份能交付的压测报告至少包含：

1. **结论先行**：单实例饱和点多少、瓶颈是什么、p99 多少
2. **环境**：机器规格、是否共享、部署方式
3. **方法**：工具、脚本、阶梯、轮次、数据构造方式
4. **数据**：每档 QPS/延迟分位/错误率，最好有服务端资源曲线
5. **分析**：瓶颈定位过程（含被推翻的假设）
6. **优化建议**：按性价比排序，带预期收益
7. **局限**：数据量、只压读/写、时长、共享环境 —— **必须写，否则结论不可信**

---

## 阶段 10：清理与收尾

```sql
-- 清理压测数据
DELETE FROM group_buy_order WHERE team_id IN (SELECT team_id FROM group_buy_order_list);
DELETE FROM group_buy_order_list;
DELETE FROM notify_task WHERE team_id IN (...);
```

```bash
# 检查 MQ 无积压
rabbitmqctl list_queues name messages
# 确认服务健康
curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1/
```

本项目清理后：团 0 / 明细 0 / notify_task 35 / 5 个队列全 0。

---

## 附：本项目踩过的 6 个坑（都写进报告了）

| # | 现象 | 根因 | 解决 |
|---|---|---|---|
| 1 | `Unknown arg: .207.243.175` | `-Jhost=1.2.3.4` 被 Java 启动器按点拆开 | host/port 写进 JMX 默认值，CLI 只传纯数字参数 |
| 2 | 压测 0 请求、`summary = 0 in 00:00:00` | PowerShell 循环里 `-JTHREADS=$t` 被拆成 `-JTHREADS=` + `50` | 加引号 `"-JTHREADS=50"` |
| 3 | 6%~37% 业务错误，且逐轮上升 | `${RUN}` 取不到 `-J` 属性，userId 跨轮重复 → 撞限购 | 改 `${__P(RUN,r0)}` |
| 4 | 响应体全为空，误判"服务端返回空 body" | `-Jjmeter.save.saveservice.response_data=true` 未生效 | 用 Python 直连抓响应体确认 |
| 5 | 10% 请求返回 502，但 nginx access log 里 502 为 0 | 本机 `127.0.0.1:7890` 代理拦截（Python urllib 默认读系统代理）| `ProxyHandler({})` 绕代理 |
| 6 | JMeter 跑 10 秒实际耗时 24 秒 | TUN 模式代理透明劫持；且 Python 多线程客户端吞吐只有 JMeter 的 1/5 | 把加压器部署到服务端走 loopback |

> 这 6 个坑里有 5 个是**测试侧**问题，不是被测系统问题。
> 这正是测试工程师和"跑个脚本看数字"的区别 —— **先证明数据可信，再下结论**。
