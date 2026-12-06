package cn.bugstack.domain.coupon.adapter.repository;

import cn.bugstack.domain.coupon.model.entity.TeamMemberEntity;
import cn.bugstack.domain.coupon.model.entity.UserCouponEntity;

import java.util.List;
import java.util.Map;

/**
 * 优惠券仓储
 */
public interface ICouponRepository {

    /**
     * 查询成团成员（已支付）
     */
    List<TeamMemberEntity> queryTeamMembers(String teamId);

    /**
     * 查询「已支付但有人没领到券」的团队ID，用于补偿任务
     */
    List<String> queryTeamsMissingCoupon(int limit);

    /**
     * 查询活动的直减优惠金额（作为券面额）
     */
    java.math.BigDecimal queryActivityDiscountAmount(Long activityId);

    /**
     * 幂等写入用户券：依赖唯一键 (team_id, user_id)
     *
     * @return 1 = 新发放；0 = 已存在（幂等命中）
     */
    int insertIgnore(UserCouponEntity userCoupon);

    /**
     * 按券码查询（唯一索引）
     */
    UserCouponEntity queryByCouponNo(String couponNo);

    /**
     * 原子核销：update ... where coupon_no = ? and status = 0 and expire_time > now()
     *
     * @return 1 = 核销成功；0 = 未更新（已核销/已过期/不存在）
     */
    int redeem(String couponNo, String storeId, String operator);

    /**
     * 写核销流水（含重复核销审计）
     */
    int insertRedeemLog(String couponNo, String storeId, String operator, Integer result);

    /**
     * 门店核销统计
     */
    List<Map<String, Object>> queryStoreStats(String storeId);

}
