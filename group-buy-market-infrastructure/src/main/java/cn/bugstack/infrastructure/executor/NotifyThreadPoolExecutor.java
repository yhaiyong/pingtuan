package cn.bugstack.infrastructure.executor;

import cn.bugstack.domain.notify.model.NotifyPoolSnapshot;
import cn.bugstack.domain.notify.service.INotifyTaskExecutor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.annotation.PreDestroy;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/**
 * 成团通知任务线程池（可运行时调整）
 *
 * 为什么用组合而不是继承 ThreadPoolExecutor：
 *   项目里已有 ThreadPoolConfig 通过 @ConditionalOnMissingBean(ThreadPoolExecutor.class)
 *   暴露一个通用线程池，若本类也是 ThreadPoolExecutor 类型，会把这个 Bean 顶掉，
 *   导致别处的 @Async / 注入失效。组合方式完全隔离。
 *
 * 动态调整能力：
 *   - corePoolSize / maximumPoolSize：ThreadPoolExecutor 原生支持
 *   - 队列容量：ResizableCapacityLinkedBlockingQueue 通过反射改 capacity
 *
 * 保障机制：
 *   - 自定义线程名前缀，便于 jstack / 监控定位
 *   - 记录提交数、完成数、拒绝数、异常数、平均耗时
 *   - 拒绝时抛 RejectedExecutionException，由 MQ 监听器决定是否重投消息（不静默丢任务）
 */
@Slf4j
@Component
public class NotifyThreadPoolExecutor implements INotifyTaskExecutor {

    private static final java.util.concurrent.atomic.AtomicInteger THREAD_SEQ =
            new java.util.concurrent.atomic.AtomicInteger(0);

    private final ThreadPoolExecutor executor;
    private final ResizableCapacityLinkedBlockingQueue<Runnable> workQueue;
    private final AtomicBoolean resizing = new AtomicBoolean(false);

    private final LongAdder submitCount = new LongAdder();
    private final LongAdder completedCount = new LongAdder();
    private final LongAdder rejectCount = new LongAdder();
    private final LongAdder errorCount = new LongAdder();
    private final LongAdder totalCostMs = new LongAdder();

    public NotifyThreadPoolExecutor(
            @Value("${notify.pool.core-size:8}") int coreSize,
            @Value("${notify.pool.max-size:32}") int maxSize,
            @Value("${notify.pool.queue-capacity:2000}") int queueCapacity,
            @Value("${notify.pool.keep-alive-seconds:60}") long keepAliveSeconds,
            @Value("${notify.pool.policy:AbortPolicy}") String policy) {

        this.workQueue = new ResizableCapacityLinkedBlockingQueue<>(queueCapacity);

        ThreadPoolExecutor.AbortPolicy abortPolicy = new ThreadPoolExecutor.AbortPolicy();
        ThreadPoolExecutor.CallerRunsPolicy callerRunsPolicy = new ThreadPoolExecutor.CallerRunsPolicy();
        ThreadPoolExecutor.DiscardPolicy discardPolicy = new ThreadPoolExecutor.DiscardPolicy();

        java.util.concurrent.RejectedExecutionHandler handler;
        switch (policy) {
            case "CallerRunsPolicy":
                handler = callerRunsPolicy;
                break;
            case "DiscardPolicy":
                handler = discardPolicy;
                break;
            default:
                handler = abortPolicy;
                break;
        }

        this.executor = new ThreadPoolExecutor(
                coreSize, Math.max(maxSize, coreSize), keepAliveSeconds, TimeUnit.SECONDS,
                workQueue,
                r -> {
                    Thread t = new Thread(r, "gbm-notify-" + THREAD_SEQ.incrementAndGet());
                    t.setDaemon(false);
                    return t;
                },
                handler);

        log.info("通知线程池初始化 core:{} max:{} queue:{} keepAlive:{}s policy:{}",
                coreSize, this.executor.getMaximumPoolSize(), queueCapacity, keepAliveSeconds, policy);
    }

    @Override
    public void execute(Runnable task) {
        submitCount.increment();
        try {
            executor.execute(() -> {
                long start = System.nanoTime();
                try {
                    task.run();
                    completedCount.increment();
                } catch (Throwable e) {
                    errorCount.increment();
                    throw e;
                } finally {
                    totalCostMs.add((System.nanoTime() - start) / 1_000_000L);
                }
            });
        } catch (RejectedExecutionException e) {
            rejectCount.increment();
            log.error("通知线程池拒绝任务，当前活跃:{} 队列:{}", executor.getActiveCount(), workQueue.size());
            throw e;
        }
    }

    @Override
    public NotifyPoolSnapshot snapshot() {
        long completed = completedCount.sum();
        long cost = totalCostMs.sum();
        return NotifyPoolSnapshot.builder()
                .corePoolSize(executor.getCorePoolSize())
                .maxPoolSize(executor.getMaximumPoolSize())
                .poolSize(executor.getPoolSize())
                .activeCount(executor.getActiveCount())
                .queueSize(workQueue.size())
                .queueCapacity(workQueue.remainingCapacity() + workQueue.size())
                .queueRemaining(workQueue.remainingCapacity())
                .submitCount(submitCount.sum())
                .completedCount(completed)
                .rejectCount(rejectCount.sum())
                .errorCount(errorCount.sum())
                .avgCostMs(completed == 0 ? 0D : (double) cost / completed)
                .resizing(resizing.get())
                .build();
    }

    @Override
    public NotifyPoolSnapshot resize(int corePoolSize, int maxPoolSize, int queueCapacity) {
        if (corePoolSize <= 0 || maxPoolSize <= 0 || queueCapacity <= 0) {
            throw new IllegalArgumentException("线程池参数必须大于 0");
        }
        if (maxPoolSize < corePoolSize) {
            throw new IllegalArgumentException("maxPoolSize 不能小于 corePoolSize");
        }
        if (!resizing.compareAndSet(false, true)) {
            throw new IllegalStateException("已有一次扩容正在进行");
        }
        try {
            // 顺序很重要：先扩 max 再扩 core；缩容时先缩 core 再缩 max
            if (maxPoolSize >= executor.getMaximumPoolSize()) {
                executor.setMaximumPoolSize(maxPoolSize);
                executor.setCorePoolSize(corePoolSize);
            } else {
                executor.setCorePoolSize(corePoolSize);
                executor.setMaximumPoolSize(maxPoolSize);
            }
            boolean queueOk = workQueue.setCapacity(queueCapacity);
            log.info("通知线程池已调整 core:{} max:{} queue:{}(成功:{}) 当前活跃:{} 队列:{}",
                    executor.getCorePoolSize(), executor.getMaximumPoolSize(),
                    queueCapacity, queueOk, executor.getActiveCount(), workQueue.size());
        } finally {
            resizing.set(false);
        }
        return snapshot();
    }

    @PreDestroy
    public void destroy() {
        log.info("通知线程池关闭，等待剩余任务执行");
        executor.shutdown();
        try {
            if (!executor.awaitTermination(20, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }

}
