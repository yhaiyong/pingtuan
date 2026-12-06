package cn.bugstack.trigger.job;

import cn.bugstack.domain.coupon.adapter.repository.ICouponRepository;
import cn.bugstack.domain.coupon.service.ICouponService;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 成团发券补偿任务
 *
 * 为什么需要它：
 *   MQ 消费是"派发到线程池后即刻 ack"，如果派发之后应用重启/线程池异常，
 *   消息已 ack 但券没发。这个任务每 5 分钟扫一次"已支付但没券"的团队并补发，
 *   发券本身幂等，所以补发重复执行也安全。
 */
@Slf4j
@Service
public class CouponGrantCompensationJob {

    @Resource
    private ICouponService couponService;

    @Resource
    private ICouponRepository couponRepository;

    @Resource
    private RedissonClient redissonClient;

    @Scheduled(cron = "0 */5 * * * ?")
    public void exec() {
        RLock lock = redissonClient.getLock("group_buy_market_coupon_grant_job");
        try {
            boolean isLocked = lock.tryLock(3, 0, TimeUnit.SECONDS);
            if (!isLocked) return;

            List<String> teamIds = couponRepository.queryTeamsMissingCoupon(200);
            if (teamIds == null || teamIds.isEmpty()) {
                return;
            }

            int total = 0;
            for (String teamId : teamIds) {
                try {
                    total += couponService.grantByTeam(teamId);
                } catch (Exception e) {
                    log.error("补偿发券失败 teamId:{}", teamId, e);
                }
            }
            log.info("成团发券补偿完成 团队数:{} 补发券数:{}", teamIds.size(), total);
        } catch (Exception e) {
            log.error("成团发券补偿任务异常", e);
        } finally {
            if (lock.isLocked() && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

}
