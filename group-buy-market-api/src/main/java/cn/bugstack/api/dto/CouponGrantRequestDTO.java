package cn.bugstack.api.dto;

import lombok.Data;

/**
 * 手动补发券请求（运营/补偿场景）
 */
@Data
public class CouponGrantRequestDTO {

    /** 组队ID */
    private String teamId;

}
