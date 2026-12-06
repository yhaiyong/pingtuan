package cn.bugstack.trigger.http;

import cn.bugstack.api.dto.NotifyPoolRequestDTO;
import cn.bugstack.api.dto.NotifyPoolSnapshotDTO;
import cn.bugstack.api.response.Response;
import cn.bugstack.domain.notify.model.NotifyPoolSnapshot;
import cn.bugstack.domain.notify.service.INotifyTaskExecutor;
import cn.bugstack.types.enums.ResponseCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;

/**
 * 成团通知线程池：查看与动态调整
 *
 * 典型运维场景：
 *   活动开场前预估流量上涨 → POST 扩容；活动结束后 → POST 缩容，释放资源。
 *   调整即时生效，无需重启应用。
 */
@Slf4j
@RestController()
@CrossOrigin("*")
@RequestMapping("/api/v1/gbm/notify/")
public class NotifyPoolController {

    @Resource
    private INotifyTaskExecutor notifyTaskExecutor;

    /**
     * 查看线程池实时状态
     */
    @GetMapping("pool")
    public Response<NotifyPoolSnapshotDTO> pool() {
        return Response.<NotifyPoolSnapshotDTO>builder()
                .code(ResponseCode.SUCCESS.getCode())
                .info(ResponseCode.SUCCESS.getInfo())
                .data(convert(notifyTaskExecutor.snapshot()))
                .build();
    }

    /**
     * 动态调整线程池（core / max / queue 可只传其一）
     */
    @PostMapping("pool")
    public Response<NotifyPoolSnapshotDTO> resize(@RequestBody NotifyPoolRequestDTO requestDTO) {
        try {
            NotifyPoolSnapshot current = notifyTaskExecutor.snapshot();

            int core = requestDTO.getCorePoolSize() == null ? current.getCorePoolSize() : requestDTO.getCorePoolSize();
            int max = requestDTO.getMaxPoolSize() == null ? current.getMaxPoolSize() : requestDTO.getMaxPoolSize();
            int queue = requestDTO.getQueueCapacity() == null ? current.getQueueCapacity() : requestDTO.getQueueCapacity();

            log.info("动态调整通知线程池 请求 core:{} max:{} queue:{}", core, max, queue);

            NotifyPoolSnapshot after = notifyTaskExecutor.resize(core, max, queue);

            return Response.<NotifyPoolSnapshotDTO>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(convert(after))
                    .build();
        } catch (IllegalArgumentException | IllegalStateException e) {
            log.warn("动态调整通知线程池参数非法 {}", e.getMessage());
            return Response.<NotifyPoolSnapshotDTO>builder()
                    .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                    .info(e.getMessage())
                    .build();
        } catch (Exception e) {
            log.error("动态调整通知线程池失败", e);
            return Response.<NotifyPoolSnapshotDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    private NotifyPoolSnapshotDTO convert(NotifyPoolSnapshot s) {
        return NotifyPoolSnapshotDTO.builder()
                .corePoolSize(s.getCorePoolSize())
                .maxPoolSize(s.getMaxPoolSize())
                .poolSize(s.getPoolSize())
                .activeCount(s.getActiveCount())
                .queueSize(s.getQueueSize())
                .queueCapacity(s.getQueueCapacity())
                .queueRemaining(s.getQueueRemaining())
                .submitCount(s.getSubmitCount())
                .completedCount(s.getCompletedCount())
                .rejectCount(s.getRejectCount())
                .errorCount(s.getErrorCount())
                .avgCostMs(s.getAvgCostMs())
                .build();
    }

}
