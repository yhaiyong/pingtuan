package cn.bugstack.domain.coupon.service;

import cn.bugstack.domain.coupon.model.entity.CouponRedeemResultEntity;
import cn.bugstack.domain.coupon.model.entity.UserCouponEntity;

import java.util.List;
import java.util.Map;

/**
 * 优惠券服务
 */
public interface ICouponService {

    /**
     * 成团后按团队发放优惠券（幂等）
     *
     * @param teamId 组队ID
     * @return 本次实际新发放的券数量；重复消费时为 0
     */
    int grantByTeam(String teamId);

    /**
     * 查询券详情（走唯一索引 coupon_no）
     */
    UserCouponEntity query(String couponNo);

    /**
     * 门店核销（重复核销拦截）
     */
    CouponRedeemResultEntity redeem(String couponNo, String storeId, String operator);

    /**
     * 门店核销统计
     */
    List<Map<String, Object>> statsByStore(String storeId);

}
