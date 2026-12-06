package cn.bugstack.infrastructure.dao;

import cn.bugstack.infrastructure.dao.po.UserCoupon;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 用户优惠券
 */
@Mapper
public interface IUserCouponDao {

    /**
     * 幂等插入：依赖唯一键 (team_id, user_id)
     *
     * @return 1 新插入；0 已存在
     */
    int insertIgnore(UserCoupon userCoupon);

    UserCoupon queryByCouponNo(@Param("couponNo") String couponNo);

    /**
     * 原子核销：where coupon_no = ? and status = 0 and expire_time > now()
     */
    int redeem(@Param("couponNo") String couponNo,
               @Param("storeId") String storeId,
               @Param("operator") String operator);

    List<Map<String, Object>> queryStoreStats(@Param("storeId") String storeId);

    BigDecimal queryActivityDiscountAmount(@Param("activityId") Long activityId);

    List<Map<String, Object>> queryTeamMembers(@Param("teamId") String teamId);

    /**
     * 已支付但存在成员未领券的团队ID（补偿任务用）
     */
    List<String> queryTeamsMissingCoupon(@Param("limit") int limit);

    int batchExpire(@Param("limit") int limit);

}
