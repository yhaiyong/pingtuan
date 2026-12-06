package cn.bugstack.domain.coupon.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 优惠券状态
 */
@Getter
@AllArgsConstructor
@NoArgsConstructor
public enum CouponStatusEnum {

    UNUSED(0, "未使用"),
    REDEEMED(1, "已核销"),
    EXPIRED(2, "已过期");

    private Integer code;
    private String info;

    public static CouponStatusEnum valueOf(Integer code) {
        for (CouponStatusEnum value : values()) {
            if (value.getCode().equals(code)) return value;
        }
        return UNUSED;
    }

}
