package cn.com.shopgroup.order.http.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 团长端退款审核(/order/refund/approve)逐笔处理结果:
 * 同意时 handleAgree 的失败原因不再被吞掉(旧逻辑统一返回"审核成功", 实际未退款前端无感知)
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RefundApproveResultResponse {

    // 订单号
    private String orderNo;

    // 处理结果: 1=成功(已受理/已拒绝) 0=失败(未发起退款)
    private Integer status;

    // 结果说明: 成功=退款已受理,等待到账 / 已拒绝退款申请; 失败=具体原因(防超退/重复审核/易宝拒绝等)
    private String reason;
}
