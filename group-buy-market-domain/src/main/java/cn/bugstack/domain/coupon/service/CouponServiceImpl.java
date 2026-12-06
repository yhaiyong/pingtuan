package cn.bugstack.domain.coupon.service;

import cn.bugstack.domain.coupon.adapter.repository.ICouponRepository;
import cn.bugstack.domain.coupon.model.entity.CouponRedeemResultEntity;
import cn.bugstack.domain.coupon.model.entity.TeamMemberEntity;
import cn.bugstack.domain.coupon.model.entity.UserCouponEntity;
import cn.bugstack.domain.coupon.model.valobj.CouponStatusEnum;
import cn.bugstack.domain.coupon.model.valobj.RedeemResultEnum;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.math.BigDecimal;
import java.util.*;

/**
 * 优惠券服务实现
 *
 * 幂等设计（发放）：
 *   1. coupon_no 由 teamId + userId 做 md5 派生，同一团队同一用户恒定；
 *   2. user_coupon 上 (team_id, user_id) 唯一键，重复插入被数据库拦掉；
 *   3. insert 使用 INSERT ... ON DUPLICATE KEY UPDATE，返回 1 表示新发、0 表示幂等命中。
 *   因此 MQ 重复投递、消费者重启重放，都不会重复发券。
 *
 * 并发设计（核销）：
 *   update user_coupon set status = 1 where coupon_no = ? and status = 0 and expire_time > now()
 *   由 InnoDB 行锁保证同一张券只有一个事务能把它从 0 改成 1，
 *   受影响行数为 0 说明"已被核销 / 已过期 / 不存在"，据此返回不同结果码。
 */
@Slf4j
@Service
public class CouponServiceImpl implements ICouponService {

    @Resource
    private ICouponRepository couponRepository;

    /** 券有效期（天） */
    @Value("${coupon.valid-days:30}")
    private Integer validDays;

    /** 兜底面额（查不到活动优惠时使用） */
    @Value("${coupon.default-amount:20.00}")
    private BigDecimal defaultAmount;

    @Override
    public int grantByTeam(String teamId) {
        List<TeamMemberEntity> members = couponRepository.queryTeamMembers(teamId);
        if (members == null || members.isEmpty()) {
            log.warn("发券跳过，团队无已支付成员 teamId:{}", teamId);
            return 0;
        }

        // 同一活动只查一次面额
        BigDecimal amount = couponRepository.queryActivityDiscountAmount(members.get(0).getActivityId());
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            amount = defaultAmount;
        }

        int granted = 0;
        for (TeamMemberEntity member : members) {
            try {
                UserCouponEntity coupon = buildCoupon(member, amount);
                int rows = couponRepository.insertIgnore(coupon);
                if (rows > 0) {
                    granted++;
                } else {
                    log.info("发券幂等命中（已发过） teamId:{} userId:{} couponNo:{}",
                            teamId, member.getUserId(), coupon.getCouponNo());
                }
            } catch (Exception e) {
                // 单个用户失败不影响其他成员，消息可重投重试
                log.error("发券失败 teamId:{} userId:{}", teamId, member.getUserId(), e);
                throw e;
            }
        }
        log.info("成团发券完成 teamId:{} 成员数:{} 新发放:{} 面额:{}", teamId, members.size(), granted, amount);
        return granted;
    }

    private UserCouponEntity buildCoupon(TeamMemberEntity member, BigDecimal amount) {
        String couponNo = "CP" + DigestUtils.md5Hex(member.getTeamId() + "|" + member.getUserId())
                .substring(0, 16).toUpperCase();

        Calendar calendar = Calendar.getInstance();
        calendar.add(Calendar.DAY_OF_MONTH, validDays == null ? 30 : validDays);

        return UserCouponEntity.builder()
                .couponNo(couponNo)
                .userId(member.getUserId())
                .activityId(member.getActivityId())
                .teamId(member.getTeamId())
                .couponName("拼团成功奖励券")
                .discountAmount(amount)
                .status(CouponStatusEnum.UNUSED)
                .expireTime(calendar.getTime())
                .build();
    }

    @Override
    public UserCouponEntity query(String couponNo) {
        if (StringUtils.isBlank(couponNo)) return null;
        return couponRepository.queryByCouponNo(couponNo);
    }

    @Override
    public CouponRedeemResultEntity redeem(String couponNo, String storeId, String operator) {
        if (StringUtils.isBlank(couponNo) || StringUtils.isBlank(storeId)) {
            return CouponRedeemResultEntity.builder()
                    .couponNo(couponNo)
                    .result(RedeemResultEnum.NOT_FOUND)
                    .build();
        }

        // 1. 原子状态机：只有 status=0 且未过期才能被改成 1
        int rows = couponRepository.redeem(couponNo, storeId, operator);

        CouponRedeemResultEntity result;
        if (rows > 0) {
            UserCouponEntity coupon = couponRepository.queryByCouponNo(couponNo);
            result = CouponRedeemResultEntity.builder()
                    .couponNo(couponNo)
                    .result(RedeemResultEnum.SUCCESS)
                    .couponStatus(CouponStatusEnum.REDEEMED.getCode())
                    .storeId(storeId)
                    .redeemTime(new Date())
                    .discountAmount(coupon == null ? null : coupon.getDiscountAmount())
                    .build();
        } else {
            // 2. 未更新：区分「重复核销 / 已过期 / 不存在」
            UserCouponEntity coupon = couponRepository.queryByCouponNo(couponNo);
            RedeemResultEnum reason;
            if (coupon == null) {
                reason = RedeemResultEnum.NOT_FOUND;
            } else if (CouponStatusEnum.REDEEMED.getCode().equals(coupon.getStatus() == null ? null : coupon.getStatus().getCode())) {
                reason = RedeemResultEnum.DUPLICATE;
            } else if (coupon.getExpireTime() != null && coupon.getExpireTime().before(new Date())) {
                reason = RedeemResultEnum.EXPIRED;
            } else {
                reason = RedeemResultEnum.DUPLICATE;
            }
            result = CouponRedeemResultEntity.builder()
                    .couponNo(couponNo)
                    .result(reason)
                    .couponStatus(coupon == null ? null : coupon.getStatus().getCode())
                    .storeId(coupon == null ? null : coupon.getStoreId())
                    .redeemTime(coupon == null ? null : coupon.getRedeemTime())
                    .discountAmount(coupon == null ? null : coupon.getDiscountAmount())
                    .build();
        }

        // 3. 无论成功失败都落审计流水
        try {
            couponRepository.insertRedeemLog(couponNo, storeId, operator, result.getResult().getCode());
        } catch (Exception e) {
            log.error("写核销流水失败 couponNo:{} storeId:{}", couponNo, storeId, e);
        }

        log.info("门店核销 couponNo:{} storeId:{} operator:{} 结果:{}", couponNo, storeId, operator, result.getResult().getInfo());
        return result;
    }

    @Override
    public List<Map<String, Object>> statsByStore(String storeId) {
        return couponRepository.queryStoreStats(storeId);
    }

}
