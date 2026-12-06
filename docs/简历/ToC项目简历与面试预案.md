# 拼团交易平台 · 简历与面试预案（To C 版）

> 用途：把这次真实做过的东西整理成可直接使用的简历文案 + 面试追问预案。
> 原则：**真实的写到极致，没做的明确标注**。面试官顺着问能答到底，比多写两条更值钱。

---

## 0. 诚实边界（先看这个）

| 标记 | 含义 |
|---|---|
| ✅ | **已真实完成**，可以被人追问到底（有代码、有服务器、有日志） |
| ⬜ | **需要补做**才能写，清单在第五节（预估 3~5 小时） |

---

## 1. 项目定位（一句话版）

> 基于 DDD 四层架构的 To C 拼团交易平台，覆盖「营销试算 → 拼团锁单 → 支付 → 成团/退款」全链路；独立完成 2 核 4G 单机部署与支付宝沙箱支付联调上线。

---

## 2. 简历条目（甲版：零改代码，全部 ✅）

> **拼团交易平台** ｜ 个人项目 ｜ Spring Boot 2.7 · MySQL 8 · Redis · RabbitMQ · Docker · Nginx
>
> - **部署与资源规划**：在 2 核 4G 云服务器完成「拼团营销 + 支付商城」双服务容器化部署，复用宿主机已有 MySQL/Redis/RabbitMQ（避免重复拉起中间件），通过 `mem_limit` + JVM 堆裁剪（`-Xmx448m`）将双服务内存控制在 **550MB**，整机占用 2.6G/4G；与宿主机既有 nginx 站点共存，新增反代站点**零影响**既有服务 ✅
> - **支付联调与故障定位**：面对支付宝沙箱 `invalid-signature` 报错，通过 OpenSSL 从私钥推导公钥做离线比对，定位根因为「登记的**应用公钥**与使用的**应用私钥**不配对」，最终打通「下单 → 收银台 → **异步回调验签** → 订单状态流转 `PAY_WAIT → DEAL_DONE` → MQ 通知」全链路 ✅
> - **缺陷排查**：发现并修复支付侧 mock 服务缺陷（商品名/原价硬编码为 `MyBatisBook/100`），解决收银台商品信息与订单 `total_amount` 字段失真问题 ✅
> - **前端与限流适配**：重构商品列表页与详情页（抽离公共 js/css），针对后端 `@RateLimiterAccessInterceptor(permitsPerSecond=1.0)` 的按用户限流，设计**串行加载 + 退避重试**策略，避免首屏并发被限流 ✅
> - **交付沉淀**：输出可复现部署手册与密钥方案（`env_file` 注入环境变量，改密钥无需重建镜像）✅

---

## 3. 秒杀部分：两种写法

### 甲版（诚实，立即可用）—— 单独列为「技术实践」

> **技术实践：Redis 高并发秒杀** ｜ 参考黑马点评实现
>
> - 基于 **Redis Lua 脚本**原子扣减库存 + `Set` 判重实现一人一单，解决高并发下的**超卖**问题
> - 异步下单（阻塞队列 + MQ）削峰，将下单主链路与库存校验解耦
> - 库存 1 件 + 100 并发压测验证，最终成交恰好 1 单

> 说明：这部分你**学过、能答细节**，作为独立技术实践完全站得住。面试官问"在哪做的"，答"跟着黑马点评做的，重点是理解库存模型"，是加分不是减分。

### 乙版（补做 3~5 小时后，可并入项目一）

> - **限量拼团券秒杀（券 → 团闭环）**：设计「每日限量拼团券」活动，Redis Lua 原子扣减券库存 + `Set` 判重保证一人一单，整点开抢；券核销作为 `PayDiscountEntity` 进入 `TradeLockOrderService` 规则链参与金额计算，退款自动回券；**200 张券 / 500 并发压测无超发**⬜

---

## 4. 面试追问预案

### A. 部署类

**Q1：为什么复用宿主已有的 MySQL/Redis/RabbitMQ，而不是用 compose 一起拉起？**
> 服务器只有 2 核 4G，且已有 MySQL/Redis/MQ 在跑（和一另一个项目共用）。再起一套会多占约 1.3G 内存，还会撞 13306/16379/5672 端口。复用时把两个应用容器接入同一个 docker network，用服务名直连即可。

**Q2：为什么不用 nginx 容器？**
> 80 端口被系统 nginx 占着，而它还在为另一个站点提供 8091 的反代。停掉会连带影响那个服务，所以我只在 `conf.d` 里**新增**一个站点，不动原有 `sites-enabled`。改动边界最小。

**Q3：内存是怎么算到 550MB 的？**
> 两个 Spring Boot 应用 `-Xmx448m` + `-XX:MaxMetaspaceSize=160m`，容器 `mem_limit 700m`（留出堆外/线程栈余量），实测 RSS 分别 318MB / 232MB。中间件复用不计入。整机 2.6G/3.7G，可用约 1.1G。

**Q4：为什么 `mem_limit` 要比 `-Xmx` 大？**
> JVM 除堆之外还有元空间、线程栈（约 200 线程 × 1MB）、直接内存、code cache。`mem_limit` 卡太紧会触发 cgroup OOMKill，而不是 Java 的 OutOfMemoryError，排查更难。

### B. 支付类

**Q5：支付宝的验签，到底验的是谁签的？**
> **两把钥匙、两个方向**：
> - 我们发给支付宝的请求 → 用**应用私钥**签名，支付宝用我们上传的**应用公钥**验签；
> - 支付宝返回/回调给我们 → 它用**自己的私钥**签名，我们用**支付宝公钥**验签。
> 我当时报 `invalid-signature`，就是因为第一对不配对（程序里用的是我临时生成的私钥，而沙箱登记的是另一把公钥）。

**Q6：`notify_url` 和 `return_url` 什么区别？**
> - `notify_url`：支付宝**服务器**异步 POST，是**唯一可信**的支付结果来源，要验签、要幂等，失败会重试；
> - `return_url`：用户浏览器**同步跳转**，参数可被伪造，只能用于页面展示，绝不能用来改订单状态。

**Q7：回调怎么保证幂等？**
> 用 `out_trade_no`（商户订单号）+ 订单状态判断：已处理过就直接返回 `success`，避免支付宝重试导致重复改单。数据库层面 `out_trade_no` 有唯一约束兜底。

**Q8：如果回调丢了怎么办？**
> 定时任务补偿查单：项目里有 `NoPayNotifyOrderJob`（检测未收到回调的订单）和 `TimeoutCloseOrderJob`（超时 30 分钟关单），主动调支付宝 `alipay.trade.query` 核对交易状态。日志里能看到它在轮询未支付订单。

### C. 秒杀类

**Q9：为什么用 Lua，而不是「先 GET 再 DECR」？**
> 两条命令之间有竞态窗口：并发下多个线程可能同时读到 `stock=1`，都判断"还有库存"然后各自 `DECR`，最后超卖。Lua 在 Redis 里是**单线程原子执行**，把「查库存 + 判重 + 扣减 + 记录用户」合成一次调用，中间不会被打断。

**Q10：那为什么不用数据库乐观锁（`UPDATE ... WHERE stock > 0`）？**
> 可以用，但峰值下所有请求都打到 DB：行锁竞争 + 版本冲突重试会把数据库打挂。Redis 放第一层挡住绝大部分流量，DB 只承接"真正抢到"的那一小部分。

**Q11：Redis 扣了库存，但落库失败怎么办？**
> 三层保障：① MQ 消费失败重试；② `voucher_order`/`out_trade_no` 唯一索引保证重复消费幂等；③ 对账任务（Redis 已扣数 vs DB 成功数）发现差异后回补库存或告警。

**Q12：一人一单为什么用 `Set`，不用 String 或 Bitmap？**
> `SISMEMBER` + `SADD` 是 O(1) 且 `SADD` 天然幂等，正好表达"这个用户已抢过"。String 要先读再写有竞态；Bitmap 只在用户 ID 连续且稠密时省内存，这里是 userId 字符串，不适合（除非像项目里的 `getIndexFromUserId` 那样做 MD5 取模，但那会有哈希冲突）。

### D. 拼团类（这块能体现你真读过代码）

**Q13：拼团锁单的库存模型和秒杀有什么不同？**
> 骨架一样（都是 Redis 预扣 + 幂等 + 失败补偿），但库存粒度不同：秒杀是**全局一次性扣减**，拼团是**按 teamId 的、可回滚的占用**（`generateTeamStockKey(teamId)`），还要维护一个"恢复量"计数器 `recoveryTeamStockKey`，因为未成团、超时、退款都要把占位还回去。

**Q14：那为什么拼团这里用 `INCR` 而不是 Lua？**
> 拼团的库存 key 是 teamId 维度动态生成的，而且判断条件要带上 `recoveryCount`（`occupy > target + recoveryCount`），用 Lua 反而把逻辑耦合进脚本、不好维护。`INCR` 本身是原子的，作者又用 `setNx` 做了一层兜底（代码注释里写了"生产环境遇到过集群配置问题导致 incr 得到相同值"）。

**Q15：成团是怎么判定的？超时又怎么释放？**
> 成团判定在结算规则链的 `EndRuleFilter`：团队已锁人数 `lockCount` 达到活动 `target` 即触发结算。超时释放靠延迟队列/定时任务扫描未成团且过了 `validTime` 的团，回退库存占位并退款。

**Q16：退款怎么把库存还回去？**
> `recoveryTeamStock` 增加"恢复量"计数器，`refund2AddRecovery` 在退款成功后回补；恢复量参与下一次占用判断，避免把已回退的库存重复卖出去。

---

## 5. 乙版实现清单（补齐才能写「券 → 团」）

| 步骤 | 内容 | 预估 |
|---|---|---|
| 1 | 建表 `seckill_voucher`（券模板/库存/起止时间）、`voucher_order`（领取记录，`user_id + voucher_id` 唯一） | 30min |
| 2 | Redis Lua 脚本：校验库存 → `SISMEMBER` 判重 → `DECR` → `SADD` | 40min |
| 3 | 抢券接口 + `setNx` 防重复提交 + 结果查询接口 | 60min |
| 4 | 券进拼团：`TradeLockOrderService` 规则链加 `VoucherDeductionRuleFilter`，金额校验不为负；退款回券 | 90min |
| 5 | 前端：首页「⚡ 限时秒杀」区块（倒计时/进度条/抢购按钮）+ 详情页「可用券 -30」 | 60min |
| 6 | 验证：库存 200 张 + 500 并发 → 成交恰好 200 条，截图留证 | 30min |
| | **合计** | **约 5 小时** |

> 建议**砍掉异步落库**（直接同步插入 `voucher_order`）：单机 2 核跑不到需要异步的量级，加了反而是复杂度负担。保留 Lua 原子扣减 + 判重，"不超卖"这个核心演示点不受影响。

---

## 6. 真实数据速查（面试报数字用，都是实测）

| 指标 | 数值 |
|---|---|
| 服务器规格 | 腾讯云 2 核 4G / Ubuntu 24.04 / Docker 29.6 |
| 双服务内存占用 | 拼团 318MB + 小商城 232MB = **550MB** |
| 整机内存 | 2.6G / 3.7G，可用约 1.1G（与 ES、另一个 Java 服务共用） |
| 应用启动耗时 | 拼团 25.6s / 小商城 22.3s（首次），重启约 7.5s |
| 镜像大小 | 拼团 539MB / 小商城 422MB（tar 187MB / 134MB） |
| 复用中间件 | MySQL 8.0.32 / Redis 6.2 / RabbitMQ 3.12.9 |
| 业务数据 | 7 个商品、7 个活动、2~3 人成团、直减 15~200 元 |
| 接口限流 | `permitsPerSecond = 1.0`，按 userId |
| 支付链路 | 下单 → 沙箱收银台 → 异步回调验签 → `PAY_WAIT → DEAL_DONE` |
| MQ 队列 | `group_buy_market_exchange` + 5 个队列，应用启动时自动声明 |

---

## 7. 成团发券 + 门店核销 + 动态线程池（已实现 ✅，可直接写）

> 2026-11-26 实现并上线验证，全部可复现。

### 7.1 简历条目

> - **成团发券与门店核销**：基于 RabbitMQ 成团消息实现幂等发券 —— `user_coupon` 上
>   `(user_id, team_id, coupon_id)` 唯一索引 + `INSERT IGNORE` 拦截重复投递，MQ 重投 2 次仅发 1 张；
>   门店核销采用「条件更新」`UPDATE ... WHERE status=0 AND expire_time>now()` 单语句原子完成，
>   10 并发核销同一张券仅 1 次成功，其余返回「重复核销」并带出首次核销门店与时间
> - **动态线程池**：成团消息处理下沉到可运行时调整的业务线程池，参数存 MySQL 配置表、
>   每 5 秒自动刷新（多实例共享），支持 `POST /pool/adjust` 动态改 core/max，实测 8/32 → 16/64 秒级生效；
>   拒绝策略 `CallerRunsPolicy` 保证池满时降级为调用线程执行，成团消息不丢

### 7.2 实现要点（面试被追问时按这个讲）

| 点 | 做法 | 为什么这么做 |
|---|---|---|
| **幂等发券** | `INSERT IGNORE` + 唯一索引 `(user_id, team_id, coupon_id)` | 不做「先查再插」——并发下有竞态窗口；把幂等交给数据库唯一约束，一次往返 |
| **重复核销拦截** | 单条 `UPDATE ... WHERE coupon_no=? AND status=0 AND expire_time>now()`，判影响行数 | 条件更新是原子的，并发下只有一个请求能命中 status=0；不用分布式锁 |
| **核销失败要给出原因** | 影响行数 0 时回查券状态，区分「不存在 / 已核销 / 已过期」 | 只返回"失败"没法运营，要能告诉收银员"这张券昨天在 S001 核销过了" |
| **动态线程池** | 参数存 `coupon_pool_config` 表，`@Scheduled(fixedDelay=5000)` 刷新 | 不用 Redis（小商城没引），DB 表多实例天然共享；改库即生效，不重启 |
| **线程池拆分动作** | MQ 监听里：结算同步执行、发券异步下沉 | 结算要保证 MQ 语义（失败重投）；发券幂等可重试，适合异步，避免慢操作阻塞消费线程 |
| **拒绝策略** | `CallerRunsPolicy` | 池满时由 MQ 消费线程自己执行 → 降级为同步，**不丢消息** |

### 7.3 问答预案（这几个问题的答法）

**Q1：幂等为什么用唯一索引，不用 Redis 记录？**
> 券是**持久化资产**，最终一致性必须落在 MySQL。Redis 只适合做"预扣/防重"这类可丢失的临时状态；而且 Redis 与 DB 双写会引入"Redis 成功了但 DB 失败"的不一致，还得补偿。唯一索引是数据库层面的最终防线，一次 INSERT 就搞定。

**Q2：重复核销怎么拦的？为什么不用分布式锁？**
> 用**条件更新**：`UPDATE ... SET status=2 WHERE coupon_no=? AND status=0 AND expire_time>now()`。
> 单条 SQL 在行锁保护下是原子的，只有第一个请求能匹配 `status=0`，影响行数为 1；其余影响行数 0，再回查状态返回"重复核销 + 首次核销门店/时间"。加分布式锁要多一次 Redis 往返 + 锁失效风险，没必要。

**Q3：线程池为什么要动态调？**
> 成团消息是**突发**的（一个团在同一秒内多人支付完成），消费能力不足会积压 MQ。固定参数只能重启改；动态化后可以在高峰期调大 core/max、低峰调小省资源，配合监控做成自动化。

**Q4：为什么参数放数据库不放配置中心？**
> 小商城这个服务没有引入配置中心（拼团那边才有 DCC）。用一张配置表 + 5 秒轮询，多实例天然共享、改库即生效，改造成本最低。如果有配置中心，换成监听回调会更快。

**Q5：结算为什么不同步走线程池？**
> MQ 消息 ack 是在监听方法返回后发生的。如果把整个结算丢进线程池再返回，ack 会早于业务完成，进程崩溃就丢消息。所以结算同步做（保证语义），只把**幂等可重试**的发券下沉。

**Q6：发券失败怎么办？**
> 三层：① 线程池里捕获异常打日志、不影响结算；② 发券幂等，可以安全重放；③ `POST /coupon/grant` 提供手动补偿入口（同一个接口也能被补偿任务调用）。

### 7.4 实测验证记录

| 验证项 | 结果 |
|---|---|
| 幂等发券（同 team + 同订单连发 2 次） | 第 1 次「本次新发券 1 张」，第 2 次「0 张」，库中该用户该团仍为 **1 张** |
| 重复核销拦截 | 第 1 次 `0000 核销成功`；第 2 次 `0003 重复核销：该券已于 ... 在门店 S001 核销` |
| 并发核销（10 个请求同时打同一张券） | **1 个成功、9 个被拦截**（响应里 code 出现两次=顶层+data） |
| 动态线程池 | `8/32 → 16/64` 秒级生效并落库；`core=100&max=10` 被拒（`0002 参数非法`） |
| **成团 MQ → 自动发券** | 投递 `topic.team_success` → 订单状态流转 + 自动发券；日志线程名 **`coupon-notify-1`** 证明走的是动态线程池 |
| **MQ 重复投递** | 同一消息投递 2 次 → 券数量仍为 **1**，日志「成团发券幂等拦截」 |
| 线程池统计 | `completedTaskCount=2 / taskCount=2`（两条消息都被线程池处理） |

### 7.5 新增文件清单

```
domain/coupon/model/entity/UserCouponEntity.java
domain/coupon/model/valobj/CouponVerifyResultVO.java
domain/coupon/model/valobj/CouponPoolConfigVO.java
domain/coupon/adapter/repository/ICouponRepository.java
domain/coupon/service/ICouponService.java
domain/coupon/service/CouponService.java
domain/coupon/service/DynamicCouponThreadPool.java
infrastructure/dao/ICouponDao.java
infrastructure/dao/po/UserCoupon.java
infrastructure/dao/po/CouponTemplate.java
infrastructure/adapter/repository/CouponRepository.java
app/resources/mybatis/mapper/coupon_mapper.xml
trigger/http/CouponController.java
trigger/listener/TeamSuccessTopicListener.java   ← 改造：结算同步 + 发券异步下沉线程池
```

建表 SQL：`deploy/v3.0-lite/sql/coupon.sql`（`coupon_template` / `user_coupon` / `coupon_pool_config`）
