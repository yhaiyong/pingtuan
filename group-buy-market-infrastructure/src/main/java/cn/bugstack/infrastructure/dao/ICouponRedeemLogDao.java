package cn.bugstack.infrastructure.dao;

import cn.bugstack.infrastructure.dao.po.CouponRedeemLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 优惠券核销流水
 */
@Mapper
public interface ICouponRedeemLogDao {

    int insert(CouponRedeemLog log);

}
