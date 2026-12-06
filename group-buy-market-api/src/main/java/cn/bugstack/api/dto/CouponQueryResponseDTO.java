package cn.bugstack.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 优惠券查询响应
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class CouponQueryResponseDTO {

    private String couponNo;
    private String userId;
    private Long activityId;
    private String teamId;
    private String couponName;
    private BigDecimal discountAmount;
    /** 0未使用 1已核销 2已过期 */
    private Integer status;
    private String statusInfo;
    private String storeId;
    private Date redeemTime;
    private String redeemOperator;
    private Date expireTime;

}
