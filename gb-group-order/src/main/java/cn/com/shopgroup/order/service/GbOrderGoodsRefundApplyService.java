package cn.com.shopgroup.order.service;

import cn.com.shopgroup.order.http.response.RefundApplyStatResponse;
import cn.com.shopgroup.order.model.GbOrderGoodsRefundApply;

import java.util.List;
import java.util.Map;

// 订单商品退款申请信息表(商品维度)服务
public interface GbOrderGoodsRefundApplyService {

    // 批量保存退款申请记录(用户提交售后申请时, 每个商品行一条, is_agree=0 待审核)
    int saveBatchApplyList(List<GbOrderGoodsRefundApply> applyList);

    // 团长审核更新申请状态: 把该订单所有待审核(is_agree=0)的申请记录置为目标状态;
    // isAgree=1(同意)时回填易宝退款单号(供对账与回调幂等); 返回受影响行数
    int updateApplyAgreeByOrderNo(String orderNo, Integer isAgree, String refundNo);

    // 批量统计订单的退款申请情况(仅退款/退货退款的商品数量合计与类型说明),
    // key=订单号; 无申请记录的订单不出现在结果中
    Map<String, RefundApplyStatResponse> getApplyStatMap(List<String> orderNos);

    // 统计该订单待审核(is_agree=0)申请记录的退款金额合计(单位:分), 供审核同意时兜底本次退款金额
    int getPendingApplyRefundCent(String orderNo);

    // 取该订单待审核(is_agree=0)申请记录的退款类型(1=仅退款 2=退货退款; 无待审核记录返回0)
    int getPendingApplyRefundFlag(String orderNo);
}
