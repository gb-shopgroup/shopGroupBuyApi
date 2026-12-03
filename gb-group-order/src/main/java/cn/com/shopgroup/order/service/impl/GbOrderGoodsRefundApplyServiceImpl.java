package cn.com.shopgroup.order.service.impl;

import cn.com.shopgroup.order.http.response.RefundApplyStatResponse;
import cn.com.shopgroup.order.mapper.GbOrderGoodsRefundApplyMapper;
import cn.com.shopgroup.order.model.GbOrderGoodsRefundApply;
import cn.com.shopgroup.order.service.GbOrderGoodsRefundApplyService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

import javax.annotation.Resource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class GbOrderGoodsRefundApplyServiceImpl implements GbOrderGoodsRefundApplyService {

    // 退款类型说明文案
    private static final String FLAG_DESC_ONLY_REFUND = "仅退款";
    private static final String FLAG_DESC_RETURN_REFUND = "退货退款";

    @Resource
    private GbOrderGoodsRefundApplyMapper mapper;

    @Override
    public int saveBatchApplyList(List<GbOrderGoodsRefundApply> applyList) {

        if (CollectionUtils.isEmpty(applyList)) {
            return 0;
        }
        // add_time/update_time 由库默认值维护, 插入时不设置
        int rows = 0;
        for (GbOrderGoodsRefundApply apply : applyList) {
            rows += mapper.insert(apply);
        }
        return rows;
    }

    @Override
    public int updateApplyAgreeByOrderNo(String orderNo, Integer isAgree, String refundNo) {

        if (orderNo == null || orderNo.length() == 0 || isAgree == null) {
            return 0;
        }
        LambdaUpdateWrapper<GbOrderGoodsRefundApply> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderGoodsRefundApply::getOrderNo, orderNo);
        // 仅更新待审核记录, 保留历史已审核结果
        updateWrapper.eq(GbOrderGoodsRefundApply::getIsAgree, 0);
        updateWrapper.set(GbOrderGoodsRefundApply::getIsAgree, isAgree);
        if (refundNo != null && refundNo.length() > 0) {
            updateWrapper.set(GbOrderGoodsRefundApply::getRefundNo, refundNo);
        }
        return mapper.update(null, updateWrapper);
    }

    @Override
    public Map<String, RefundApplyStatResponse> getApplyStatMap(List<String> orderNos) {

        Map<String, RefundApplyStatResponse> result = new HashMap<>();
        if (CollectionUtils.isEmpty(orderNos)) {
            return result;
        }
        LambdaQueryWrapper<GbOrderGoodsRefundApply> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.in(GbOrderGoodsRefundApply::getOrderNo, orderNos);
        queryWrapper.orderByAsc(GbOrderGoodsRefundApply::getId);
        List<GbOrderGoodsRefundApply> applyList = mapper.selectList(queryWrapper);
        if (CollectionUtils.isEmpty(applyList)) {
            return result;
        }

        for (GbOrderGoodsRefundApply apply : applyList) {
            if (apply == null || apply.getOrderNo() == null) {
                continue;
            }
            RefundApplyStatResponse stat = result.get(apply.getOrderNo());
            if (stat == null) {
                stat = new RefundApplyStatResponse("", 0, 0);
                result.put(apply.getOrderNo(), stat);
            }
            int num = apply.getGoodsNum() == null ? 0 : apply.getGoodsNum();
            Integer flag = apply.getRefundFlag();
            if (flag != null && flag == 1) {
                stat.setRefundOnlyNum(stat.getRefundOnlyNum() + num);
                // 类型说明取最近一条记录(id升序遍历, 后写覆盖)
                stat.setRefundFlagDesc(FLAG_DESC_ONLY_REFUND);
            } else if (flag != null && flag == 2) {
                stat.setRefundReturnNum(stat.getRefundReturnNum() + num);
                stat.setRefundFlagDesc(FLAG_DESC_RETURN_REFUND);
            }
        }
        return result;
    }

    @Override
    public int getPendingApplyRefundCent(String orderNo) {

        if (orderNo == null || orderNo.length() == 0) {
            return 0;
        }
        QueryWrapper<GbOrderGoodsRefundApply> queryWrapper = new QueryWrapper<>();
        queryWrapper.select("IFNULL(SUM(refund_amount), 0) AS total");
        queryWrapper.eq("order_no", orderNo);
        queryWrapper.eq("is_agree", 0);
        List<Object> objs = mapper.selectObjs(queryWrapper);
        if (objs == null || objs.isEmpty() || objs.get(0) == null) {
            return 0;
        }
        // SUM 返回类型依驱动版本可能为 BigDecimal/Long/Integer
        return Integer.parseInt(String.valueOf(objs.get(0)));
    }

    @Override
    public int getPendingApplyRefundFlag(String orderNo) {

        if (orderNo == null || orderNo.length() == 0) {
            return 0;
        }
        LambdaQueryWrapper<GbOrderGoodsRefundApply> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderGoodsRefundApply::getOrderNo, orderNo);
        queryWrapper.eq(GbOrderGoodsRefundApply::getIsAgree, 0);
        queryWrapper.orderByDesc(GbOrderGoodsRefundApply::getId);
        queryWrapper.last("limit 1");
        GbOrderGoodsRefundApply apply = mapper.selectOne(queryWrapper);
        return apply == null || apply.getRefundFlag() == null ? 0 : apply.getRefundFlag();
    }
}
