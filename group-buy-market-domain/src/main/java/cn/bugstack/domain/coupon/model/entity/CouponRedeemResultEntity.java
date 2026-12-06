package cn.bugstack.domain.coupon.model.entity;

import cn.bugstack.domain.coupon.model.valobj.RedeemResultEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 门店核销结果
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class CouponRedeemResultEntity {

    /** 券码 */
    private String couponNo;
    /** 核销结果 */
    private RedeemResultEnum result;
    /** 券状态（核销后） */
    private Integer couponStatus;
    /** 核销门店 */
    private String storeId;
    /** 核销时间 */
    private Date redeemTime;
    /** 券面额 */
    private java.math.BigDecimal discountAmount;

}
