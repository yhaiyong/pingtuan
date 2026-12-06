package cn.bugstack.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 用户优惠券
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserCoupon {

    private Long id;
    private String couponNo;
    private String userId;
    private Long activityId;
    private String teamId;
    private String couponName;
    private BigDecimal discountAmount;
    /** 0未使用 1已核销 2已过期 */
    private Integer status;
    private String storeId;
    private Date redeemTime;
    private String redeemOperator;
    private Date expireTime;
    private Date createTime;
    private Date updateTime;

}
