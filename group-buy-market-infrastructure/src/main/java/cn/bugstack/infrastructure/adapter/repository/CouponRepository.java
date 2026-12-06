package cn.bugstack.infrastructure.adapter.repository;

import cn.bugstack.domain.coupon.adapter.repository.ICouponRepository;
import cn.bugstack.domain.coupon.model.entity.TeamMemberEntity;
import cn.bugstack.domain.coupon.model.entity.UserCouponEntity;
import cn.bugstack.domain.coupon.model.valobj.CouponStatusEnum;
import cn.bugstack.infrastructure.dao.ICouponRedeemLogDao;
import cn.bugstack.infrastructure.dao.IUserCouponDao;
import cn.bugstack.infrastructure.dao.po.CouponRedeemLog;
import cn.bugstack.infrastructure.dao.po.UserCoupon;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Repository;

import javax.annotation.Resource;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 优惠券仓储实现
 */
@Slf4j
@Repository
public class CouponRepository implements ICouponRepository {

    @Resource
    private IUserCouponDao userCouponDao;

    @Resource
    private ICouponRedeemLogDao couponRedeemLogDao;

    @Override
    public List<TeamMemberEntity> queryTeamMembers(String teamId) {
        List<Map<String, Object>> rows = userCouponDao.queryTeamMembers(teamId);
        List<TeamMemberEntity> members = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            members.add(TeamMemberEntity.builder()
                    .teamId(String.valueOf(row.get("teamId")))
                    .userId(String.valueOf(row.get("userId")))
                    .activityId(row.get("activityId") == null ? null : Long.valueOf(String.valueOf(row.get("activityId"))))
                    .orderId(row.get("orderId") == null ? null : String.valueOf(row.get("orderId")))
                    .build());
        }
        return members;
    }

    @Override
    public BigDecimal queryActivityDiscountAmount(Long activityId) {
        try {
            return userCouponDao.queryActivityDiscountAmount(activityId);
        } catch (Exception e) {
            log.warn("查询活动优惠金额失败 activityId:{}", activityId, e);
            return null;
        }
    }

    @Override
    public int insertIgnore(UserCouponEntity entity) {
        UserCoupon po = UserCoupon.builder()
                .couponNo(entity.getCouponNo())
                .userId(entity.getUserId())
                .activityId(entity.getActivityId())
                .teamId(entity.getTeamId())
                .couponName(entity.getCouponName())
                .discountAmount(entity.getDiscountAmount())
                .status(entity.getStatus() == null ? CouponStatusEnum.UNUSED.getCode() : entity.getStatus().getCode())
                .expireTime(entity.getExpireTime())
                .build();
        return userCouponDao.insertIgnore(po);
    }

    @Override
    public UserCouponEntity queryByCouponNo(String couponNo) {
        UserCoupon po = userCouponDao.queryByCouponNo(couponNo);
        if (po == null) return null;
        return UserCouponEntity.builder()
                .couponNo(po.getCouponNo())
                .userId(po.getUserId())
                .activityId(po.getActivityId())
                .teamId(po.getTeamId())
                .couponName(po.getCouponName())
                .discountAmount(po.getDiscountAmount())
                .status(CouponStatusEnum.valueOf(po.getStatus()))
                .storeId(po.getStoreId())
                .redeemTime(po.getRedeemTime())
                .redeemOperator(po.getRedeemOperator())
                .expireTime(po.getExpireTime())
                .createTime(po.getCreateTime())
                .build();
    }

    @Override
    public int redeem(String couponNo, String storeId, String operator) {
        return userCouponDao.redeem(couponNo, storeId, operator);
    }

    @Override
    public int insertRedeemLog(String couponNo, String storeId, String operator, Integer result) {
        return couponRedeemLogDao.insert(CouponRedeemLog.builder()
                .couponNo(couponNo)
                .storeId(storeId)
                .operator(operator)
                .result(result)
                .build());
    }

    @Override
    public List<Map<String, Object>> queryStoreStats(String storeId) {
        return userCouponDao.queryStoreStats(storeId);
    }

    @Override
    public List<String> queryTeamsMissingCoupon(int limit) {
        return userCouponDao.queryTeamsMissingCoupon(limit);
    }

}
