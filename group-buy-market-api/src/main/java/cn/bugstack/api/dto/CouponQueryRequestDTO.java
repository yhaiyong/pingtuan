package cn.bugstack.api.dto;

import lombok.Data;

/**
 * 优惠券查询请求
 */
@Data
public class CouponQueryRequestDTO {

    /** 券码 */
    private String couponNo;

}
