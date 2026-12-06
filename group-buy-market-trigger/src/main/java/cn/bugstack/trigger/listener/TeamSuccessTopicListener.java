package cn.bugstack.trigger.listener;

import cn.bugstack.domain.coupon.service.ICouponService;
import cn.bugstack.domain.notify.service.INotifyTaskExecutor;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.amqp.core.ExchangeTypes;
import org.springframework.amqp.rabbit.annotation.Exchange;
import org.springframework.amqp.rabbit.annotation.Queue;
import org.springframework.amqp.rabbit.annotation.QueueBinding;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.concurrent.RejectedExecutionException;

/**
 * 结算完成（成团）消息监听
 *
 * 之前这里只打一行日志，成团消息没有业务处理。
 * 现在改成：解析 teamId → 投递到「可动态调整的通知线程池」→ 异步幂等发券。
 *
 * 保障手段（三道）：
 *   1. 线程池拒绝时抛异常 → RabbitMQ 重投消息（不静默丢任务）
 *   2. 发券用唯一键 (team_id, user_id) 幂等，重投/重放不会重复发
 *   3. CouponGrantCompensationJob 定时补偿：已支付但没券的团队会被重新发放
 */
@Slf4j
@Component
public class TeamSuccessTopicListener {

    @Resource
    private INotifyTaskExecutor notifyTaskExecutor;

    @Resource
    private ICouponService couponService;

    @RabbitListener(
            bindings = @QueueBinding(
                    value = @Queue(value = "${spring.rabbitmq.config.producer.topic_team_success.queue}"),
                    exchange = @Exchange(value = "${spring.rabbitmq.config.producer.exchange}", type = ExchangeTypes.TOPIC),
                    key = "${spring.rabbitmq.config.producer.topic_team_success.routing_key}"
            )
    )
    public void listener(String message) {
        log.info("接收消息（组队成功）:{}", message);

        String teamId = parseTeamId(message);
        if (StringUtils.isBlank(teamId)) {
            log.warn("组队成功消息缺少 teamId，直接丢弃 message:{}", message);
            return;
        }

        try {
            notifyTaskExecutor.execute(() -> {
                try {
                    int granted = couponService.grantByTeam(teamId);
                    log.info("成团消息处理完成 teamId:{} 新发放券:{}", teamId, granted);
                } catch (Exception e) {
                    // 抛出让线程池统计异常；券未发出时由补偿任务兜底
                    log.error("成团消息处理失败 teamId:{}", teamId, e);
                    throw e;
                }
            });
        } catch (RejectedExecutionException e) {
            // 池满：抛出让 MQ 重新投递，保证消息不丢
            throw new RuntimeException("通知线程池已满，组队成功消息重新投递 teamId:" + teamId, e);
        }
    }

    private String parseTeamId(String message) {
        try {
            JSONObject json = JSON.parseObject(message);
            return json == null ? null : json.getString("teamId");
        } catch (Exception e) {
            log.warn("解析组队成功消息失败 message:{}", message, e);
            return null;
        }
    }

}
