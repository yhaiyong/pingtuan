package cn.bugstack.api.dto;

import lombok.Data;

/**
 * 门店核销请求
 */
@Data
public class CouponRedeemRequestDTO {

    /** 券码 */
    private String couponNo;
    /** 门店ID */
    private String storeId;
    /** 操作人 */
    private String operator;

}
