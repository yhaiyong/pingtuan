package cn.bugstack.domain.notify.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 通知线程池运行快照
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class NotifyPoolSnapshot {

    /** 核心线程数 */
    private int corePoolSize;
    /** 最大线程数 */
    private int maxPoolSize;
    /** 当前线程数 */
    private int poolSize;
    /** 活跃线程数 */
    private int activeCount;
    /** 队列元素数 */
    private int queueSize;
    /** 队列容量 */
    private int queueCapacity;
    /** 队列剩余容量 */
    private int queueRemaining;
    /** 累计提交任务数 */
    private long submitCount;
    /** 累计完成数 */
    private long completedCount;
    /** 累计拒绝数 */
    private long rejectCount;
    /** 累计执行异常数 */
    private long errorCount;
    /** 平均执行耗时（毫秒） */
    private double avgCostMs;
    /** 当前是否在扩容/缩容 */
    private boolean resizing;

}
