package cn.bugstack.domain.coupon.model.entity;

import cn.bugstack.domain.coupon.model.valobj.CouponStatusEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 用户优惠券实例
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserCouponEntity {

    /** 券码（核销凭据） */
    private String couponNo;
    /** 用户ID */
    private String userId;
    /** 拼团活动ID */
    private Long activityId;
    /** 来源组队ID */
    private String teamId;
    /** 券名称 */
    private String couponName;
    /** 优惠面额 */
    private BigDecimal discountAmount;
    /** 状态 */
    private CouponStatusEnum status;
    /** 核销门店 */
    private String storeId;
    /** 核销时间 */
    private Date redeemTime;
    /** 核销操作人 */
    private String redeemOperator;
    /** 过期时间 */
    private Date expireTime;
    /** 创建时间 */
    private Date createTime;

}
