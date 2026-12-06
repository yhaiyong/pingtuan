package cn.bugstack.domain.coupon.model.valobj;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 门店核销结果
 */
@Getter
@AllArgsConstructor
@NoArgsConstructor
public enum RedeemResultEnum {

    SUCCESS(1, "核销成功"),
    DUPLICATE(2, "重复核销"),
    NOT_FOUND(3, "券码不存在"),
    EXPIRED(4, "券码已过期");

    private Integer code;
    private String info;

}
