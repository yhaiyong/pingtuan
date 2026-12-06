package cn.bugstack.api.dto;

import lombok.Data;

/**
 * 通知线程池动态调整请求
 */
@Data
public class NotifyPoolRequestDTO {

    /** 核心线程数 */
    private Integer corePoolSize;
    /** 最大线程数 */
    private Integer maxPoolSize;
    /** 队列容量 */
    private Integer queueCapacity;

}
