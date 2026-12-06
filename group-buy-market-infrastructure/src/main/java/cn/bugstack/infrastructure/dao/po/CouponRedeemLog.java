package cn.bugstack.infrastructure.dao.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Date;

/**
 * 优惠券核销流水
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class CouponRedeemLog {

    private Long id;
    private String couponNo;
    private String storeId;
    private String operator;
    /** 1成功 2重复核销 3券不存在 4已过期 */
    private Integer result;
    private Date createTime;

}
