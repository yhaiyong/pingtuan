package cn.bugstack.domain.notify.service;

import cn.bugstack.domain.notify.model.NotifyPoolSnapshot;

/**
 * 通知任务执行器（成团消息等异步处理）
 * <p>
 * 抽象成接口放在 domain，实现放在 infrastructure，
 * 这样 trigger 层的监听器只依赖领域接口，换实现（本地线程池 / MQ / 协程）不需要改业务代码。
 */
public interface INotifyTaskExecutor {

    /**
     * 提交任务；被拒绝时抛出异常，由调用方决定是否重投消息
     */
    void execute(Runnable task);

    /**
     * 运行快照
     */
    NotifyPoolSnapshot snapshot();

    /**
     * 运行时调整：核心线程数、最大线程数、队列容量
     */
    NotifyPoolSnapshot resize(int corePoolSize, int maxPoolSize, int queueCapacity);

}
