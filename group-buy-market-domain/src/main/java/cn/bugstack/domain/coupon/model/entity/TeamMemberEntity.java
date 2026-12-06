package cn.bugstack.domain.coupon.model.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 成团成员（发券对象）
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class TeamMemberEntity {

    private String teamId;
    private String userId;
    private Long activityId;
    /** 订单ID */
    private String orderId;

}
