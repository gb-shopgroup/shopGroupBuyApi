package cn.com.shopgroup.order.http.response;

import lombok.Data;

/**
 * 团长端售后订单的退款申请统计(来自 gb_order_goods_refund_apply, 按订单聚合)
 */
@Data
public class RefundApplyStatResponse {

    // 退款类型说明(按该订单最近一笔申请记录的refund_flag): 仅退款 / 退货退款
    private String refundFlagDesc;

    // 仅退款(退待收货部分, refund_flag=1)商品数量合计
    private Integer refundOnlyNum;

    // 退货退款(退已收货部分, refund_flag=2)商品数量合计
    private Integer refundReturnNum;

    public RefundApplyStatResponse() {

    }

    public RefundApplyStatResponse(String refundFlagDesc, int refundOnlyNum, int refundReturnNum) {
        this.refundFlagDesc = refundFlagDesc;
        this.refundOnlyNum = refundOnlyNum;
        this.refundReturnNum = refundReturnNum;
    }
}
