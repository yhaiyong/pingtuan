package cn.bugstack.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 门店核销响应
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class CouponRedeemResponseDTO {

    private String couponNo;
    /** 1成功 2重复核销 3券不存在 4已过期 */
    private Integer resultCode;
    private String resultInfo;
    /** 核销后的券状态 */
    private Integer couponStatus;
    private String storeId;
    private Date redeemTime;
    private BigDecimal discountAmount;

}
