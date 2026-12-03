package cn.com.shopgroup.order.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 订单商品退款申请信息表(商品维度)
 * 记录用户每次售后申请中的商品行: 一次申请中每个商品行一条记录;
 * 提交申请时写入(is_agree=0 待审核), 团长审核同意(1, 回填refund_no)/拒绝(2)时更新状态
 */
@Data
@TableName("gb_order_goods_refund_apply")
public class GbOrderGoodsRefundApply {

    @TableId(type = IdType.AUTO)
    private Integer id;

    // 订单号
    @TableField("order_no")
    private String orderNo;

    // 商品id
    @TableField("goods_id")
    private Long goodsId;

    // 规格id(无规格商品为0, 与订单商品行sku_id一致)
    @TableField("sku_id")
    private Long skuId;

    // 退商品数量
    @TableField("goods_num")
    private Integer goodsNum;

    // 退款类型:1=退款(退待收货部分) 2=退货退款(退已收货部分)
    @TableField("refund_flag")
    private Integer refundFlag;

    // 本次申请退款金额(单位:分)
    @TableField("refund_amount")
    private Integer refundAmount;

    // 易宝退款单号(uniqueRefundNo), 审核同意发起退款时记录, 用于对账与回调幂等
    @TableField("refund_no")
    private String refundNo;

    // 状态 0 待审核 1 同意 2 拒绝
    @TableField("is_agree")
    private Integer isAgree;

    // 申请时间(库默认CURRENT_TIMESTAMP, 插入时不设置)
    @TableField("add_time")
    private LocalDateTime addTime;

    // 修改时间(库ON UPDATE自动维护)
    @TableField("update_time")
    private LocalDateTime updateTime;
}
