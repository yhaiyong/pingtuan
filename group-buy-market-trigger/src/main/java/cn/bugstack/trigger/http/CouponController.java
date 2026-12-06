package cn.bugstack.trigger.http;

import cn.bugstack.api.dto.CouponGrantRequestDTO;
import cn.bugstack.api.dto.CouponQueryResponseDTO;
import cn.bugstack.api.dto.CouponRedeemRequestDTO;
import cn.bugstack.api.dto.CouponRedeemResponseDTO;
import cn.bugstack.api.response.Response;
import cn.bugstack.domain.coupon.model.entity.CouponRedeemResultEntity;
import cn.bugstack.domain.coupon.model.entity.UserCouponEntity;
import cn.bugstack.domain.coupon.model.valobj.RedeemResultEnum;
import cn.bugstack.domain.coupon.service.ICouponService;
import cn.bugstack.types.enums.ResponseCode;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import java.util.List;
import java.util.Map;

/**
 * 优惠券：查询 / 门店核销 / 补发 / 核销统计
 *
 * 接口设计要点：
 *  1. 查询走 GET + 唯一索引 coupon_no，是最轻的读接口（压测基准接口）
 *  2. 核销是幂等的状态机：同一张券并发核销只会成功一次，其余返回 E0201
 *  3. 所有核销尝试（含失败）都落 coupon_redeem_log，便于门店对账与重复核销审计
 */
@Slf4j
@RestController()
@CrossOrigin("*")
@RequestMapping("/api/v1/gbm/coupon/")
public class CouponController {

    @Resource
    private ICouponService couponService;

    /**
     * 按券码查询（唯一索引，单表一次查询）
     */
    @GetMapping("query")
    public Response<CouponQueryResponseDTO> query(@RequestParam("couponNo") String couponNo) {
        try {
            UserCouponEntity coupon = couponService.query(couponNo);
            if (coupon == null) {
                return Response.<CouponQueryResponseDTO>builder()
                        .code(ResponseCode.E0202.getCode())
                        .info(ResponseCode.E0202.getInfo())
                        .build();
            }
            return Response.<CouponQueryResponseDTO>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(CouponQueryResponseDTO.builder()
                            .couponNo(coupon.getCouponNo())
                            .userId(coupon.getUserId())
                            .activityId(coupon.getActivityId())
                            .teamId(coupon.getTeamId())
                            .couponName(coupon.getCouponName())
                            .discountAmount(coupon.getDiscountAmount())
                            .status(coupon.getStatus() == null ? null : coupon.getStatus().getCode())
                            .statusInfo(coupon.getStatus() == null ? null : coupon.getStatus().getInfo())
                            .storeId(coupon.getStoreId())
                            .redeemTime(coupon.getRedeemTime())
                            .redeemOperator(coupon.getRedeemOperator())
                            .expireTime(coupon.getExpireTime())
                            .build())
                    .build();
        } catch (Exception e) {
            log.error("查询优惠券失败 couponNo:{}", couponNo, e);
            return Response.<CouponQueryResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    /**
     * 门店核销（重复核销拦截）
     */
    @PostMapping("redeem")
    public Response<CouponRedeemResponseDTO> redeem(@RequestBody CouponRedeemRequestDTO requestDTO) {
        try {
            if (StringUtils.isBlank(requestDTO.getCouponNo()) || StringUtils.isBlank(requestDTO.getStoreId())) {
                return Response.<CouponRedeemResponseDTO>builder()
                        .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                        .info(ResponseCode.ILLEGAL_PARAMETER.getInfo())
                        .build();
            }

            CouponRedeemResultEntity result = couponService.redeem(
                    requestDTO.getCouponNo(), requestDTO.getStoreId(), requestDTO.getOperator());

            CouponRedeemResponseDTO data = CouponRedeemResponseDTO.builder()
                    .couponNo(result.getCouponNo())
                    .resultCode(result.getResult().getCode())
                    .resultInfo(result.getResult().getInfo())
                    .couponStatus(result.getCouponStatus())
                    .storeId(result.getStoreId())
                    .redeemTime(result.getRedeemTime())
                    .discountAmount(result.getDiscountAmount())
                    .build();

            ResponseCode code;
            switch (result.getResult()) {
                case SUCCESS:
                    code = ResponseCode.SUCCESS;
                    break;
                case DUPLICATE:
                    code = ResponseCode.E0201;
                    break;
                case EXPIRED:
                    code = ResponseCode.E0203;
                    break;
                default:
                    code = ResponseCode.E0202;
                    break;
            }

            return Response.<CouponRedeemResponseDTO>builder()
                    .code(code.getCode())
                    .info(code.getInfo())
                    .data(data)
                    .build();
        } catch (Exception e) {
            log.error("门店核销失败 couponNo:{}", requestDTO.getCouponNo(), e);
            return Response.<CouponRedeemResponseDTO>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    /**
     * 手动补发（幂等，与 MQ 消费走同一段逻辑）
     */
    @PostMapping("grant")
    public Response<Integer> grant(@RequestBody CouponGrantRequestDTO requestDTO) {
        try {
            if (StringUtils.isBlank(requestDTO.getTeamId())) {
                return Response.<Integer>builder()
                        .code(ResponseCode.ILLEGAL_PARAMETER.getCode())
                        .info(ResponseCode.ILLEGAL_PARAMETER.getInfo())
                        .build();
            }
            int granted = couponService.grantByTeam(requestDTO.getTeamId());
            return Response.<Integer>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(granted)
                    .build();
        } catch (Exception e) {
            log.error("补发优惠券失败 teamId:{}", requestDTO.getTeamId(), e);
            return Response.<Integer>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

    /**
     * 门店核销统计（含重复核销次数）
     */
    @GetMapping("stats")
    public Response<List<Map<String, Object>>> stats(@RequestParam(value = "storeId", required = false) String storeId) {
        try {
            return Response.<List<Map<String, Object>>>builder()
                    .code(ResponseCode.SUCCESS.getCode())
                    .info(ResponseCode.SUCCESS.getInfo())
                    .data(couponService.statsByStore(storeId))
                    .build();
        } catch (Exception e) {
            log.error("查询核销统计失败 storeId:{}", storeId, e);
            return Response.<List<Map<String, Object>>>builder()
                    .code(ResponseCode.UN_ERROR.getCode())
                    .info(ResponseCode.UN_ERROR.getInfo())
                    .build();
        }
    }

}
