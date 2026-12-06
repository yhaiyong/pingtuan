package cn.bugstack.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 通知线程池快照
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class NotifyPoolSnapshotDTO {

    private int corePoolSize;
    private int maxPoolSize;
    private int poolSize;
    private int activeCount;
    private int queueSize;
    private int queueCapacity;
    private int queueRemaining;
    private long submitCount;
    private long completedCount;
    private long rejectCount;
    private long errorCount;
    private double avgCostMs;

}
