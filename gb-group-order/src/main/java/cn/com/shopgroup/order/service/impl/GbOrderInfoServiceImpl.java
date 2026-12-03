package cn.com.shopgroup.order.service.impl;

import cn.com.shopgroup.common.utils.MoneyUtil;
import cn.com.shopgroup.common.utils.TimeUtils;
import cn.com.shopgroup.goods.model.GbGoodsSkuInfo;
import cn.com.shopgroup.goods.service.GbGoodsSkuInfoService;
import cn.com.shopgroup.order.constants.OrderStatusEnum;
import cn.com.shopgroup.order.http.request.LeaderBillListRequest;
import cn.com.shopgroup.order.http.response.GroupOrderRecordResponse;
import cn.com.shopgroup.order.http.response.LeaderBillItemResponse;
import cn.com.shopgroup.order.http.response.LeaderBillListResponse;
import cn.com.shopgroup.order.http.response.LeaderMemberDetailResponse;
import cn.com.shopgroup.order.http.response.LeaderMemberListResponse;
import cn.com.shopgroup.order.http.response.MemberDynamicGroup;
import cn.com.shopgroup.order.http.response.MemberDynamicItem;
import cn.com.shopgroup.order.http.response.RefundOrderGoodsResponse;
import cn.com.shopgroup.order.http.response.RefundOrderInfoResponse;
import cn.com.shopgroup.order.mapper.GbOrderGoodsInfoMapper;
import cn.com.shopgroup.order.mapper.GbOrderInfoMapper;
import cn.com.shopgroup.order.model.GbGroupViewLog;
import cn.com.shopgroup.order.model.GbOrderGoodsInfo;
import cn.com.shopgroup.order.model.GbOrderInfo;
import cn.com.shopgroup.order.service.GbGroupViewLogService;
import cn.com.shopgroup.order.service.GbOrderBusinessInfoService;
import cn.com.shopgroup.order.service.GbOrderInfoService;
import cn.com.shopgroup.user.service.GbOrgMessageInfoService;
import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.StringUtils;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.ObjectUtils;

import javax.annotation.Resource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@Slf4j
public class GbOrderInfoServiceImpl implements GbOrderInfoService {

    // 微信发货商品描述(item_desc)中多个商品名称的分隔符
    private static final String GOODS_NAME_SEPARATOR = "与";

    @Resource
    private GbOrderInfoMapper mapper;

    @Resource
    private GbOrderGoodsInfoMapper goodsMapper;

    @Resource
    private GbGroupViewLogService viewLogService;

    @Resource
    private TransactionTemplate transactionTemplate;
    @Resource
    private GbOrgMessageInfoService orgMessageInfoService;
    @Resource
    private GbGoodsSkuInfoService goodsSkuInfoService;

    @Resource
    private GbOrderBusinessInfoService orderBusinessService;


    @Override
    public List<GbOrderInfo> getAdminOrderList(int page, int pageSize) {

        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.orderByDesc(GbOrderInfo::getId);
        queryWrapper.last("limit " + (page - 1) * pageSize + "," + pageSize);
        List<GbOrderInfo> result = mapper.selectList(queryWrapper);
        return result == null ? new ArrayList<>() : result;
    }


    @Override
    public long getAdminOrderCount() {

        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        return mapper.selectCount(queryWrapper);
    }


    @Override
    public GbOrderInfo getOrderInfo(Long id) {

        return mapper.selectById(id);
    }


    @Override
    public List<GbOrderGoodsInfo> getOrderGoodsList(String orderNo) {

        LambdaQueryWrapper<GbOrderGoodsInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderGoodsInfo::getOrderNo, orderNo);
        queryWrapper.orderByAsc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> results = goodsMapper.selectList(queryWrapper);
        return results == null ? new ArrayList<>() : results;
    }


    @Override
    public String getOrderGoodsNames(String orderNo, String fallbackName) {
        String goodsNames = joinGoodsNames(getOrderGoodsList(orderNo));
        if (!goodsNames.isEmpty()) {
            return goodsNames;
        }
        return fallbackName == null ? "" : fallbackName;
    }


    @Override
    public Map<String, String> getOrderGoodsNamesMap(List<String> orderNos) {
        Map<String, String> result = new HashMap<>();
        if (CollectionUtils.isEmpty(orderNos)) {
            return result;
        }
        LambdaQueryWrapper<GbOrderGoodsInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.in(GbOrderGoodsInfo::getOrderNo, orderNos);
        queryWrapper.orderByAsc(GbOrderGoodsInfo::getOrderNo, GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(queryWrapper);
        if (CollectionUtils.isEmpty(goodsList)) {
            return result;
        }
        // 按订单号归集商品名称(保持商品行顺序, 同一商品名称去重)
        Map<String, LinkedHashSet<String>> nameMap = new LinkedHashMap<>();
        for (GbOrderGoodsInfo goods : goodsList) {
            if (goods == null || StringUtils.isEmpty(goods.getOrderNo())) {
                continue;
            }
            String goodsName = goods.getGoodsName() == null ? "" : goods.getGoodsName().trim();
            if (goodsName.isEmpty()) {
                continue;
            }
            nameMap.computeIfAbsent(goods.getOrderNo(), k -> new LinkedHashSet<>()).add(goodsName);
        }
        for (Map.Entry<String, LinkedHashSet<String>> entry : nameMap.entrySet()) {
            result.put(entry.getKey(), String.join(GOODS_NAME_SEPARATOR, entry.getValue()));
        }
        return result;
    }


    // 把订单商品行的商品名称按商品行顺序去重后用逗号组装(空商品行返回空字符串)
    private String joinGoodsNames(List<GbOrderGoodsInfo> goodsList) {
        if (CollectionUtils.isEmpty(goodsList)) {
            return "";
        }
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (GbOrderGoodsInfo goods : goodsList) {
            if (goods == null) {
                continue;
            }
            String goodsName = goods.getGoodsName() == null ? "" : goods.getGoodsName().trim();
            if (goodsName.isEmpty()) {
                continue;
            }
            names.add(goodsName);
        }
        return String.join(GOODS_NAME_SEPARATOR, names);
    }


    @Override
    public Long getMiniOrderSalesCount(Long groupId) {

        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.select(GbOrderInfo::getOrderNo);
        queryWrapper.eq(GbOrderInfo::getGroupId, groupId);
        queryWrapper.gt(GbOrderInfo::getStatus, 0)
                .lt(GbOrderInfo::getStatus, 6);
        return mapper.selectCount(queryWrapper);
    }

    @Override
    public Integer countGroupMemberNum(Long groupId) {
        Integer count = mapper.countGroupMemberNum(groupId);
        return count == null ? 0 : count;
    }

    @Override
    public Long addMiniOrder(GbOrderInfo orderInfo, List<GbOrderGoodsInfo> goodsInfoList) {

        return transactionTemplate.execute(new TransactionCallback<Long>() {

            @Override
            public Long doInTransaction(TransactionStatus status) {

                try {


                    mapper.insert(orderInfo);
                    String orderNo = orderInfo.getOrderNo();


                    for (GbOrderGoodsInfo item : goodsInfoList) {
                        item.setOrderNo(orderNo);
                    }
                    goodsMapper.insert(goodsInfoList);


                    return orderInfo.getId();

                } catch (Exception e) {


                    status.setRollbackOnly();
                    e.printStackTrace();
                    log.error("写入订单报错：" + e.toString());
                    return 0L;
                }
            }
        });
    }


    @Override
    public List<GbOrderInfo> getMiniOrderList(Long memberId, Long leaderId, Integer page, Integer pageSize) {


        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderInfo::getMemberId, memberId);
        //if(pointId > 0) queryWrapper.eq(GbOrderInfo::getPointId, pointId);
        if (leaderId > 0) queryWrapper.eq(GbOrderInfo::getLeaderId, leaderId);
        queryWrapper.orderByDesc(GbOrderInfo::getId);
        queryWrapper.last("limit " + (page - 1) * pageSize + "," + pageSize);
        List<GbOrderInfo> orderList = mapper.selectList(queryWrapper);
        if (orderList == null || orderList.size() == 0) return new ArrayList<>();


        List<Long> orderIds = new ArrayList<>();
        if (orderList != null && orderList.size() > 0) {
            for (GbOrderInfo item : orderList) {
                orderIds.add(item.getId());
            }
        }


        LambdaQueryWrapper<GbOrderGoodsInfo> queryWrapper2 = Wrappers.lambdaQuery();
        queryWrapper2.in(GbOrderGoodsInfo::getId, orderIds);
        queryWrapper2.orderByAsc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(queryWrapper2);


        Map<Long, List<GbOrderGoodsInfo>> goodsMap = new HashMap<>();
        for (GbOrderGoodsInfo item : goodsList) {

            Long tempId = item.getId();
            if (goodsMap.containsKey(tempId)) {
                goodsMap.get(tempId).add(item);
            } else {
                List<GbOrderGoodsInfo> temp = new ArrayList<>();
                temp.add(item);
                goodsMap.put(tempId, temp);
            }
        }


        if (orderList != null && orderList.size() > 0) {
            for (GbOrderInfo item : orderList) {
                Long tempId = item.getId();
                if (goodsMap.containsKey(tempId)) {
                    item.setGoodsInfoList(goodsMap.get(tempId));
                } else {
                    item.setGoodsInfoList(new ArrayList<>());
                }
            }
        }


        return orderList;
    }


    @Override
    public Long getMiniOrderCount(Long memberId, Long leaderId) {

        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderInfo::getMemberId, memberId);
        //if(pointId > 0) queryWrapper.eq(GbOrderInfo::getPointId, pointId);
        if (leaderId > 0) queryWrapper.eq(GbOrderInfo::getLeaderId, leaderId);
        return mapper.selectCount(queryWrapper);
    }


    @Override
    public GbOrderInfo getMiniOrderInfo(Long memberId, String orderNo) {


        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        if (memberId != null && memberId.intValue() > 0) {
            queryWrapper.eq(GbOrderInfo::getMemberId, memberId);
        }
        queryWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        GbOrderInfo data = mapper.selectOne(queryWrapper);
        if (ObjectUtils.isEmpty(data)) {
            return null;
        }
        LambdaQueryWrapper<GbOrderGoodsInfo> queryWrapper2 = Wrappers.lambdaQuery();
        queryWrapper2.eq(GbOrderGoodsInfo::getOrderNo, orderNo);
        queryWrapper2.orderByAsc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(queryWrapper2);
        // 回填历史订单缺失的规格名称
        fillOrderGoodsSkuNames(goodsList);

        if (!CollectionUtils.isEmpty(goodsList)) {
            data.setGoodsInfoList(goodsList);
        }


        return data;
    }


    @Override
    public boolean miniBusinessOrder(String orderNo, Long busId, String merchantNo) {

        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        updateWrapper.set(GbOrderInfo::getBusId, busId);
        updateWrapper.set(GbOrderInfo::getMerchantNo, merchantNo);
        updateWrapper.set(GbOrderInfo::getUpdateTime, TimeUtils.getTimeStamp());
        int flag = mapper.update(updateWrapper);
        return flag > 0 ? true : false;
    }


    @Override
    public Boolean miniPayOrder(String orderNo, String payNo, Integer payFee) {

        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        updateWrapper.set(GbOrderInfo::getStatus, 1);//待收货-也就是支付成功
        updateWrapper.set(GbOrderInfo::getPayTime, TimeUtils.getTimeStamp());
        updateWrapper.set(GbOrderInfo::getPayNo, payNo);
        updateWrapper.set(GbOrderInfo::getPayFee, payFee);
        updateWrapper.set(GbOrderInfo::getUpdateTime, TimeUtils.getTimeStamp());
        int flag = mapper.update(updateWrapper);
        return flag > 0 ? true : false;
    }


    @Override
    public Boolean miniReceiptOrder(Long memberId, String orderNo, Long pointId, String pointName) {

        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        updateWrapper.eq(GbOrderInfo::getMemberId, memberId);
        updateWrapper.set(GbOrderInfo::getStatus, 2);
        updateWrapper.set(GbOrderInfo::getReceiptTime, TimeUtils.getTimeStamp());

        updateWrapper.set(GbOrderInfo::getPointId2, pointId);
        updateWrapper.set(GbOrderInfo::getPointName2, pointName);
        updateWrapper.set(GbOrderInfo::getUpdateTime, TimeUtils.getTimeStamp());
        int flag = mapper.update(updateWrapper);
        return flag > 0 ? true : false;
    }

    // 用户扫码核销(整单/部分): 核销后按售后情况与核销完整度决定订单状态(入参收货数量为含本次核销的内存累加值):
    // 1) 已有售后状态(存在待审核售后商品行, 订单通常处于售后5) => 核销完成后保持原订单状态(售后5, 不更新status, 不打断售后流程);
    // 2) 无售后 且 完全核销(所有商品行 剩余可核销数=购买数-已核销-已退待收货数<=0) => 订单置已收货(3)并记录收货时间;
    // 3) 无售后 且 未完全核销 => 订单置部分收货(2);
    // 均记录核销时间+实际领取自提点, 并按调用方内存累加后的收货数量同步商品行核销数量(整单核销=剩余全部, 部分核销=所选数量)
    @Override
    public Boolean miniVerifyOrder(Long memberId, String orderNo, Long pointId, String pointName,
                                   List<GbOrderGoodsInfo> goodsList) {

        // 判断是否完全核销 与 是否存在售后中的商品行: 商品行收货数量为调用方内存累加后的值(已含本次核销)
        boolean allVerified = true;
        boolean hasAfterSale = false;
        if (!CollectionUtils.isEmpty(goodsList)) {
            for (GbOrderGoodsInfo item : goodsList) {
                int goodsNum = item.getGoodsNum() == null ? 0 : item.getGoodsNum();
                int receiptNum = item.getReceiptNum() == null ? 0 : item.getReceiptNum();
                int refundNum = item.getRefundNum() == null ? 0 : item.getRefundNum();
                if (goodsNum - receiptNum - refundNum > 0) {
                    allVerified = false;
                }
                // 售后(待审核)中的商品行: 订单通常处于售后(5)状态
                if (item.getApplyRefund() != null && item.getApplyRefund() == 1) {
                    hasAfterSale = true;
                }
            }
        }

        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        updateWrapper.eq(GbOrderInfo::getMemberId, memberId);
        if (!hasAfterSale) {
            if (allVerified) {
                // 无售后且完全核销: 订单置已收货(3)并记录收货时间
                updateWrapper.set(GbOrderInfo::getStatus, OrderStatusEnum.RECEIVED.getCode());
                updateWrapper.set(GbOrderInfo::getReceiptTime, TimeUtils.getTimeStamp());
            } else {
                // 无售后且未完全核销: 订单置部分收货(2)
                updateWrapper.set(GbOrderInfo::getStatus, OrderStatusEnum.PART_RECEIVED.getCode());
            }
        }
        // 已有售后状态: 核销完成后保持原订单状态(售后5), 不更新status
        updateWrapper.set(GbOrderInfo::getVerifyTime, TimeUtils.getTimeStamp());
        updateWrapper.set(GbOrderInfo::getPointId2, pointId);
        updateWrapper.set(GbOrderInfo::getPointName2, pointName);
        updateWrapper.set(GbOrderInfo::getUpdateTime, TimeUtils.getTimeStamp());
        int flag = mapper.update(updateWrapper);
        if (flag <= 0) {
            return false;
        }
        // 同步商品行核销(收货)数量(入参为内存累加后的值)
        if (!CollectionUtils.isEmpty(goodsList)) {
            for (GbOrderGoodsInfo item : goodsList) {
                LambdaUpdateWrapper<GbOrderGoodsInfo> updateGoodsWrapper = Wrappers.lambdaUpdate();
                updateGoodsWrapper.eq(GbOrderGoodsInfo::getOrderNo, orderNo);
                updateGoodsWrapper.eq(GbOrderGoodsInfo::getId, item.getId());
                updateGoodsWrapper.set(GbOrderGoodsInfo::getReceiptNum, item.getReceiptNum());
                goodsMapper.update(updateGoodsWrapper);
            }
        }
        return true;
    }


    // 用户申请退款: 仅把订单置为售后(5)待团长审核并记录申请时间; 主表退费金额refund_fee在申请/审核阶段都不维护(占坑),
    // 待退款回调成功后才由 addMiniOrderRefundFee 按实际退款金额累加到订单主表; 拒绝/退款失败时金额无需回退即回到申请前
    @Override
    public Boolean miniRefundOrder(Long memberId, String orderNo) {

        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        updateWrapper.eq(GbOrderInfo::getMemberId, memberId);
        updateWrapper.set(GbOrderInfo::getStatus, OrderStatusEnum.APPLY_REFUND.getCode());
        updateWrapper.set(GbOrderInfo::getRefundTime, TimeUtils.getTimeStamp());
        int flag = mapper.update(updateWrapper);
        return flag > 0 ? true : false;
    }

    // 退款结果回调: 补全订单的退款流水号(来自退款接口)与退款时间;
    // 已记录相同退款流水号时不重复更新, 保证易宝重复通知时回调落库幂等
    @Override
    public Boolean updateOrderRefundInfo(String orderNo, String refundNo, Integer refundTime) {
        if (StringUtils.isEmpty(orderNo) || StringUtils.isEmpty(refundNo)) {
            return false;
        }
        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        // 幂等: 未记录退款流水号 或 与本次退款流水号不一致时才更新
        updateWrapper.and(wrapper -> wrapper.isNull(GbOrderInfo::getRefundNo)
                .or().ne(GbOrderInfo::getRefundNo, refundNo));
        updateWrapper.set(GbOrderInfo::getRefundNo, refundNo);
        updateWrapper.set(GbOrderInfo::getRefundTime, refundTime == null ? TimeUtils.getTimeStamp() : refundTime);
        updateWrapper.set(GbOrderInfo::getUpdateTime, TimeUtils.getTimeStamp());
        int flag = mapper.update(updateWrapper);
        return flag > 0;
    }


    // 退款回调成功后, 把本次实际退款金额(单位:分)累计维护到订单表refund_fee;
    // 申请与审核阶段都不调用, 只在退款资金最终成功时调用一次(幂等由调用方 OrderRefundNotifyController 保证)
    @Override
    public Boolean addMiniOrderRefundFee(String orderNo, Integer addRefundFee) {
        if (orderNo == null || addRefundFee == null || addRefundFee <= 0) {
            return false;
        }
        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        updateWrapper.set(GbOrderInfo::getUpdateTime, TimeUtils.getTimeStamp());
        updateWrapper.setSql("refund_fee = IFNULL(refund_fee, 0) + " + addRefundFee);
        int flag = mapper.update(updateWrapper);
        return flag > 0 ? true : false;
    }


    @Override
    public Long getMiniUnReceiptOrderCount(Long memberId) {

        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderInfo::getStatus, 1);
        queryWrapper.eq(GbOrderInfo::getMemberId, memberId);
        return mapper.selectCount(queryWrapper);
    }


    /**
     * 查询用户在某团购活动内某商品的已购买数量(数量×包装数), 用于下单前的限购校验;
     * 限购维度为「用户 + 团购活动 + 商品」, 即同一商品在其他团购活动中的购买记录不计入
     */
    @Override
    public Integer getGroupOrderGoodsNum(Long memberId, Long groupId, Long goodsId) {

        if (memberId == null || memberId <= 0 || groupId == null || groupId <= 0
                || goodsId == null || goodsId <= 0) {
            return 0;
        }
        Integer orderGoodsNum = mapper.getGroupOrderGoodsNum(memberId, groupId, goodsId);
        return orderGoodsNum == null ? 0 : orderGoodsNum;
    }


    @Override
    public List<GbOrderInfo> getMiniLeaderOrderList(Long leaderId, Long groupId, Long pointId, int page, int pageSize) {

        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderInfo::getLeaderId, leaderId);
        if (groupId > 0) queryWrapper.eq(GbOrderInfo::getGroupId, groupId);
        if (pointId > 0) queryWrapper.eq(GbOrderInfo::getPointId, pointId);


        queryWrapper.eq(GbOrderInfo::getVerifyTime, 0);

        queryWrapper.orderByDesc(GbOrderInfo::getId);
        queryWrapper.last("limit " + (page - 1) * pageSize + "," + pageSize);
        List<GbOrderInfo> result = mapper.selectList(queryWrapper);
        if (result == null || result.size() == 0) return new ArrayList<>();


        List<Long> orderIds = new ArrayList<>();
        for (GbOrderInfo item : result) {
            orderIds.add(item.getId());
        }

        LambdaQueryWrapper<GbOrderGoodsInfo> queryWrapper2 = Wrappers.lambdaQuery();
        queryWrapper2.in(GbOrderGoodsInfo::getId, orderIds);
        queryWrapper2.orderByDesc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(queryWrapper2);

        Map<Long, List<GbOrderGoodsInfo>> goodsMap = new HashMap<>();
        for (GbOrderGoodsInfo item : goodsList) {
            Long tempId = item.getId();
            if (goodsMap.containsKey(tempId)) {
                goodsMap.get(tempId).add(item);
            } else {
                List<GbOrderGoodsInfo> tempList = new ArrayList<>();
                tempList.add(item);
                goodsMap.put(tempId, tempList);
            }
        }

        for (GbOrderInfo item : result) {
            Long tempId = item.getId();
            if (goodsMap.containsKey(tempId)) {
                item.setGoodsInfoList(goodsMap.get(tempId));
            } else {
                item.setGoodsInfoList(new ArrayList<>());
            }
        }


        return result == null ? new ArrayList<>() : result;
    }


    @Override
    public Long getMiniLeaderOrderCount(Long leaderId, Long groupId, Long pointId, Integer status) {

        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderInfo::getLeaderId, leaderId);
        queryWrapper.eq(GbOrderInfo::getStatus, status);
        if (groupId > 0) queryWrapper.eq(GbOrderInfo::getGroupId, groupId);
        if (pointId > 0) queryWrapper.eq(GbOrderInfo::getPointId, pointId);

        queryWrapper.eq(GbOrderInfo::getVerifyTime, 0);

        return mapper.selectCount(queryWrapper);
    }

    /**
     * 退款订单数量统计(团长端 /leader/refund/count):
     * 只要订单中存在商品发生过退款(审核同意)即计入, 不要求整单全部退完:
     * 1) 整单已退款: status=4(含历史老数据商品行未标售后状态的全退单)
     * 2) 仅部分商品退款成功: 订单主状态已恢复流转(1/2/3), 但商品行售后状态 apply_refund=2 保留
     * 注: 不限制 verify_time=0, 已核销后退货退款成功的订单同样计入; 售后待审核(apply_refund=1)/被拒(apply_refund=3)未产生真实退款, 不计入
     */
    @Override
    public Long getMiniLeaderRefundOrderCount(Long leaderId, Long groupId, Long pointId) {

        QueryWrapper<GbOrderInfo> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("leader_id", leaderId);
        if (groupId > 0) queryWrapper.eq("group_id", groupId);
        if (pointId > 0) queryWrapper.eq("point_id", pointId);
        // status=4(整单全退) 或 存在商品行已同意退款(部分退成功)
        queryWrapper.and(w -> w.eq("status", OrderStatusEnum.REFUNDED.getCode())
                .or().inSql("order_no", "select order_no from gb_order_goods_info where apply_refund = 2"));
        return mapper.selectCount(queryWrapper);
    }


    @Override
    public Long getMiniLeaderOrderTotal(Long leaderId, Long groupId, Long pointId, int startTime, int endTime) {

        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderInfo::getLeaderId, leaderId);
        queryWrapper.eq(GbOrderInfo::getStatus, 1);
        if (groupId > 0) queryWrapper.eq(GbOrderInfo::getGroupId, groupId);
        if (pointId > 0) queryWrapper.eq(GbOrderInfo::getPointId, pointId);

        if (startTime > 0 && endTime > 0) {
            queryWrapper.between(GbOrderInfo::getAddTime, startTime, endTime);
        }
        return mapper.selectCount(queryWrapper);
    }


    @Override
    public Double getMiniLeaderOrderAmount(Long leaderId, Long groupId, Long pointId, int startTime, int endTime) {

        QueryWrapper<GbOrderInfo> wrapper = new QueryWrapper<>();
        wrapper.eq("leader_id", leaderId);
        wrapper.eq("is_pay", 1);
        wrapper.eq("is_refund", 0);
        if (groupId > 0) wrapper.eq("group_id", groupId);
        if (pointId > 0) wrapper.eq("point_id", pointId);

        if (startTime > 0 && endTime > 0) {
            wrapper.between("add_time", startTime, endTime);
        }
        wrapper.select("SUM(order_price) AS total");
        List<Map<String, Object>> list = mapper.selectMaps(wrapper);

        if (list == null || list.size() == 0 || list.get(0) == null) {
            return 0D;
        } else {
            return Double.parseDouble(list.get(0).get("total").toString());
        }
    }


    @Override
    public Map<String, Long> getMiniLeaderOrderStatusTotal(Long leaderId, Long groupId, Long pointId) {


        Map<String, Long> result = new HashMap<>();


        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderInfo::getLeaderId, leaderId);
        if (groupId > 0) queryWrapper.eq(GbOrderInfo::getGroupId, groupId);
        if (pointId > 0) queryWrapper.eq(GbOrderInfo::getPointId, pointId);

        result.put("all", 0l);

        result.put("unpay", 0l);


        queryWrapper.eq(GbOrderInfo::getStatus, 1);
        queryWrapper.eq(GbOrderInfo::getVerifyTime, 0);
        long unreceipt = mapper.selectCount(queryWrapper);
        result.put("unreceipt", unreceipt);

        result.put("completed", 0l);


        LambdaQueryWrapper<GbOrderInfo> queryWrapper2 = Wrappers.lambdaQuery();
        queryWrapper2.eq(GbOrderInfo::getLeaderId, leaderId);
        if (groupId > 0) queryWrapper2.eq(GbOrderInfo::getGroupId, groupId);
        if (pointId > 0) queryWrapper2.eq(GbOrderInfo::getPointId, pointId);

        queryWrapper2.eq(GbOrderInfo::getStatus, 1);
        queryWrapper2.eq(GbOrderInfo::getStatus, 1);
        long refunded = mapper.selectCount(queryWrapper2);
        result.put("refunded", refunded);


        return result;
    }


    @Override
    public GbOrderInfo getMiniLeaderOrderInfo(Long leaderId, String orderNo, String code) {


        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderInfo::getLeaderId, leaderId);
        if (!StringUtils.isEmpty(orderNo))
            queryWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        if (code != null && code.length() > 0)
            queryWrapper.eq(GbOrderInfo::getReceiptCode, code);
        queryWrapper.orderByDesc(GbOrderInfo::getId);
        queryWrapper.last("limit 0, 1");
        GbOrderInfo result = mapper.selectOne(queryWrapper);
        if (result == null || result.getId() == 0) return null;


        LambdaQueryWrapper<GbOrderGoodsInfo> queryWrapper2 = Wrappers.lambdaQuery();
        queryWrapper2.eq(GbOrderGoodsInfo::getOrderNo, result.getOrderNo());
        queryWrapper2.orderByAsc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(queryWrapper2);
        if (CollectionUtils.isEmpty(goodsList)) {
            result.setGoodsInfoList(new ArrayList<>());
        } else {
            result.setGoodsInfoList(goodsList);
        }


        return result;
    }


    @Override
    public Boolean receiptMiniLeaderOrder(Long leaderId, String orderNo, String receiptCode, Long staffId, String staffName, Long pointId, String pointName) {

        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.set(GbOrderInfo::getStatus, OrderStatusEnum.RECEIVED.getCode());
        updateWrapper.set(GbOrderInfo::getVerifyTime, TimeUtils.getTimeStamp());
        updateWrapper.set(GbOrderInfo::getStaffId, staffId);
        updateWrapper.set(GbOrderInfo::getStaffName, staffName);
        updateWrapper.set(GbOrderInfo::getPointId2, pointId);
        updateWrapper.set(GbOrderInfo::getPointName2, pointName);
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        updateWrapper.eq(GbOrderInfo::getLeaderId, leaderId);
        updateWrapper.set(GbOrderInfo::getUpdateTime, TimeUtils.getTimeStamp());
        int flag = mapper.update(updateWrapper);
        byte type = 2;
        String oper = "核销了";
        String content = staffName + " " + oper + "订单号:" + orderNo + " 的订单。";
        if (flag > 0) {
            orgMessageInfoService.addMiniLeaderMessageInfo(leaderId, staffId, type, content);
        }


        return flag > 0 ? true : false;
    }


    @Override
    public Boolean receiptMiniLeaderOrder(Long leaderId, String orderNo, String receiptCode, Long staffId, String staffName,
                                          Long pointId, String pointName, List<GbOrderGoodsInfo> goodsList) {

        // 部分核销时若订单当前已是售后状态(5), 不再覆盖状态, 保留售后标识;
        // 避免把"售后中"的订单被核销动作改成"部分收货"(覆盖后团长端看不到售后状态, 无法继续按售后流程审核剩余商品)
        Integer currentStatus = null;
        GbOrderInfo existOrder = mapper.selectOne(
                Wrappers.<GbOrderInfo>lambdaQuery()
                        .eq(GbOrderInfo::getOrderNo, orderNo)
                        .eq(GbOrderInfo::getLeaderId, leaderId)
                        .select(GbOrderInfo::getStatus));
        if (existOrder != null) {
            currentStatus = existOrder.getStatus();
        }

        // 核销完整度判定(与用户端扫码核销 miniVerifyOrder 同口径):
        // 商品行收货数量为调用方内存累加后的值(已含本次核销), 所有商品行 剩余可核销数(购买数-已核销-已退待收货数)<=0 即完全核销
        boolean allVerified = false;
        if (!CollectionUtils.isEmpty(goodsList)) {
            allVerified = true;
            for (GbOrderGoodsInfo item : goodsList) {
                int goodsNum = item.getGoodsNum() == null ? 0 : item.getGoodsNum();
                int receiptNum = item.getReceiptNum() == null ? 0 : item.getReceiptNum();
                int refundNum = item.getRefundNum() == null ? 0 : item.getRefundNum();
                if (goodsNum - receiptNum - refundNum > 0) {
                    allVerified = false;
                    break;
                }
            }
        }

        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();


        if (currentStatus == null || currentStatus != OrderStatusEnum.APPLY_REFUND.getCode()) {
            if (allVerified) {
                // 完全核销(含"部分核销2状态下继续核销直到全部核销完"): 订单置已提货(3)并记录收货时间, 与用户端扫码核销口径一致
                updateWrapper.set(GbOrderInfo::getStatus, OrderStatusEnum.RECEIVED.getCode());
                updateWrapper.set(GbOrderInfo::getReceiptTime, TimeUtils.getTimeStamp());
            } else {
                // 未完全核销: 只要核销过且订单中还有未核销商品, 订单保持/置为部分收货(2), 继续核销直到完全核销后转已提货(3)
                updateWrapper.set(GbOrderInfo::getStatus, OrderStatusEnum.PART_RECEIVED.getCode());
            }
        }


        updateWrapper.set(GbOrderInfo::getVerifyTime, TimeUtils.getTimeStamp());
        //updateWrapper.set(GbOrderInfo::getReceiptTime, TimeUtils.getTimeStamp());


        updateWrapper.set(GbOrderInfo::getStaffId, staffId);
        updateWrapper.set(GbOrderInfo::getStaffName, staffName);


        updateWrapper.set(GbOrderInfo::getPointId2, pointId);
        updateWrapper.set(GbOrderInfo::getPointName2, pointName);


        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        updateWrapper.eq(GbOrderInfo::getLeaderId, leaderId);
        updateWrapper.set(GbOrderInfo::getUpdateTime, TimeUtils.getTimeStamp());


        int flag = mapper.update(updateWrapper);


        for (GbOrderGoodsInfo item : goodsList) {
            LambdaUpdateWrapper<GbOrderGoodsInfo> updateGoodsWrapper = Wrappers.lambdaUpdate();
            updateGoodsWrapper.eq(GbOrderGoodsInfo::getOrderNo, orderNo);
            updateGoodsWrapper.eq(GbOrderGoodsInfo::getId, item.getId());
            updateGoodsWrapper.set(GbOrderGoodsInfo::getReceiptNum, item.getReceiptNum());
            goodsMapper.update(updateGoodsWrapper);
        }


        byte type = 2;
        String oper = "核销了";
        String content = staffName + " " + oper + "订单号:" + orderNo + " 的订单。";
        orgMessageInfoService.addMiniLeaderMessageInfo(leaderId, staffId, type, content);


        return flag > 0 ? true : false;
    }


    @Override
    public Boolean editMiniLeaderRefundOrder(String orderNo) {

        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        updateWrapper.set(GbOrderInfo::getStatus, 4); // 已退款
        updateWrapper.set(GbOrderInfo::getRefundTime, TimeUtils.getTimeStamp());
        int flag = mapper.update(updateWrapper);
        return flag > 0 ? true : false;
    }

    @Override
    public Boolean LeaderUpdateMiniLeaderRefundOrder(String orderNo) {

        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        updateWrapper.set(GbOrderInfo::getStatus, 4); // 已退款
        updateWrapper.set(GbOrderInfo::getRemark, "缺货,团长主动退货");
        updateWrapper.set(GbOrderInfo::getRefundReason, "缺货,团长主动退货");
        updateWrapper.set(GbOrderInfo::getRefundTime, TimeUtils.getTimeStamp());
        int flag = mapper.update(updateWrapper);
        return flag > 0 ? true : false;
    }


    @Override
    public Boolean editMiniLeaderRefundOrder(String orderNo, String staff, String reason) {

        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        //这里先不确定订单状态处理完再改
        //updateWrapper.set(GbOrderInfo::getStatus, 4);
        updateWrapper.set(GbOrderInfo::getRefundStaff, staff);
        updateWrapper.set(GbOrderInfo::getRefundReason, reason);
        int flag = mapper.update(updateWrapper);
        return flag > 0 ? true : false;
    }

    /**
     * 售后审核同意且退款成功后维护订单主状态:
     * 1) 订单商品全部退完 -> 已退款(4)
     * 2) 只要有商品尚未退完 -> 售后(5)(不再恢复为申请前状态, 剩余商品仍可继续申请售后)
     * 调用时机: 团长审核同意且退款接口同步返回成功, 或易宝退款回调最终成功
     *
     * @return true=本次已置为已退款(4), false=仍有未退完的商品, 订单保持售后(5)
     */
    @Override
    public boolean updateOrderStatusAfterRefundAgree(String orderNo) {
        if (StringUtils.isEmpty(orderNo)) {
            return false;
        }
        // 全部商品已退完 -> 已退款(4)
        if (getOrderGoodsStatus(orderNo) == 0) {
            editMiniLeaderRefundOrder(orderNo);
            // 同步原始订单表和商户订单表的退款状态
            orderBusinessService.editMiniLeaderOrderBusinessRefundStatus(orderNo);
            return true;
        }
        // 还有未退完的商品 -> 订单保持售后(5)
        keepOrderStatusApplyRefund(orderNo);
        return false;
    }

    /**
     * 订单仍有未退完的商品时, 保持(或置回)售后(5)状态;
     * 已退款(4)的订单不覆盖, 避免把已全退订单改回售后
     */
    @Override
    public boolean keepOrderStatusApplyRefund(String orderNo) {
        if (StringUtils.isEmpty(orderNo)) {
            return false;
        }
        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        // 已退款(4)的订单不覆盖
        updateWrapper.ne(GbOrderInfo::getStatus, OrderStatusEnum.REFUNDED.getCode());
        updateWrapper.set(GbOrderInfo::getStatus, OrderStatusEnum.APPLY_REFUND.getCode());
        updateWrapper.set(GbOrderInfo::getUpdateTime, TimeUtils.getTimeStamp());
        return mapper.update(updateWrapper) > 0;
    }

    /**
     * 售后审核结束(审核拒绝 / 退款失败)后, 把仍停留在售后(5)的订单恢复为正常流转状态:
     * 前提: 订单状态仍为售后(5) 且 该订单已无待审核售后(apply_refund=1)的商品行, 避免打断仍在途的其它售后申请
     * 规则: 按用户确认收货时间(receipt_time)与商品行核销/退款完整度推算申请前状态
     * 1) receipt_time=0(未确认过收货): 恢复待收货(1), 用户可继续核销/确认收货; 已分账核销满7天的由定时任务自动完成
     * 2) receipt_time>0(确认过收货): 每行 核销量(receipt_num)+已退未收货量(refund_num)+已退已收货量(refund_goods_num) >= 购买量
     * => 全部商品已处理完, 恢复已提货(3); 否则恢复部分收货(2), 剩余部分继续核销并由定时任务自动完成
     */
    @Override
    public void restoreOrderStatusAfterRefundReview(String orderNo) {
        if (orderNo == null) {
            return;
        }
        GbOrderInfo orderInfo = getOrderInfoByOrderNo(orderNo);
        if (orderInfo == null || orderInfo.getStatus() == null
                || orderInfo.getStatus().intValue() != OrderStatusEnum.APPLY_REFUND.getCode()) {
            return;
        }
        List<GbOrderGoodsInfo> goodsList = getOrderGoodsList(orderNo);
        if (CollectionUtils.isEmpty(goodsList)) {
            return;
        }
        // 该订单还有商品行售后待审核: 订单继续停留在售后, 待最后一笔审核结束再恢复
        for (GbOrderGoodsInfo goods : goodsList) {
            if (goods.getApplyRefund() != null && goods.getApplyRefund().intValue() == 1) {
                return;
            }
        }
        int targetStatus;
        int receiptTime = orderInfo.getReceiptTime() == null ? 0 : orderInfo.getReceiptTime();
        if (receiptTime > 0) {
            boolean allFinished = true;
            for (GbOrderGoodsInfo goods : goodsList) {
                int goodsNum = goods.getGoodsNum() == null ? 0 : goods.getGoodsNum();
                int receiptNum = goods.getReceiptNum() == null ? 0 : goods.getReceiptNum();
                int refundNum = goods.getRefundNum() == null ? 0 : goods.getRefundNum();
                int refundGoodsNum = goods.getRefundGoodsNum() == null ? 0 : goods.getRefundGoodsNum();
                if (receiptNum + refundNum + refundGoodsNum < goodsNum) {
                    allFinished = false;
                    break;
                }
            }
            targetStatus = allFinished ? OrderStatusEnum.RECEIVED.getCode() : OrderStatusEnum.PART_RECEIVED.getCode();
        } else {
            targetStatus = OrderStatusEnum.PREPAID.getCode();
        }
        // CAS 更新: 仅当订单仍处售后(5)时恢复, 避免覆盖已全退置退款(4)或并发审核已恢复过的订单
        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        updateWrapper.eq(GbOrderInfo::getStatus, OrderStatusEnum.APPLY_REFUND.getCode());
        updateWrapper.set(GbOrderInfo::getStatus, targetStatus);
        updateWrapper.set(GbOrderInfo::getUpdateTime, TimeUtils.getTimeStamp());
        mapper.update(updateWrapper);
    }


    /******************************************************************************************************************/


    @Override
    public List<Map<String, Object>> getSummaryOrderList(Long leaderId, Integer startTime, Integer endTime) {

        return mapper.getSummaryOrderList(leaderId, startTime, endTime);
    }


    @Override
    public List<Map<String, Object>> getSummaryOrderGoodsList(Long leaderId, Integer startTime, Integer endTime) {

        return mapper.getSummaryOrderGoodsList(leaderId, startTime, endTime);
    }


    @Override
    public List<Map<String, Object>> getSummaryOrderGoodsListByPoint(Long leaderId, Integer startTime, Integer endTime) {

        return mapper.getSummaryOrderGoodsListByPoint(leaderId, startTime, endTime);
    }


    @Override
    public List<Map<String, Object>> getSummaryOrderGoodsSkuList(Long leaderId, Long goodsId, Integer startTime, Integer endTime) {

        return mapper.getSummaryOrderGoodsSkuList(leaderId, goodsId, startTime, endTime);
    }


    @Override
    public List<Map<String, Object>> getSummaryOrderGoodsPackList(Long leaderId, Long goodsId, Integer startTime, Integer endTime) {

        return mapper.getSummaryOrderGoodsPackList(leaderId, goodsId, startTime, endTime);
    }


    @Override
    public List<Map<String, Object>> getSummaryOrderGoodsSkuListByPoint(Long leaderId, Long goodsId, Integer startTime, Integer endTime) {

        return mapper.getSummaryOrderGoodsSkuListByPoint(leaderId, goodsId, startTime, endTime);
    }


    @Override
    public List<Map<String, Object>> getSummaryOrderGoodsPackListByPoint(Long leaderId, Long goodsId, Integer startTime, Integer endTime) {

        return mapper.getSummaryOrderGoodsPackListByPoint(leaderId, goodsId, startTime, endTime);
    }

    @Override
    public List<Map<String, Object>> getSummaryPointOrderGoodsList(Long leaderId, Long pointId, Integer startTime, Integer endTime) {

        return mapper.getSummaryPointOrderGoodsList(leaderId, pointId, startTime, endTime);
    }


    // (团长端首页)商品统计汇总: 订单商品总件数 + 待核销总件数, groupId/pointId<=0 或 null 表示不过滤
    @Override
    public Map<String, Object> getSummaryGoodsTotal(Long leaderId, Long groupId, Long pointId, String keyword) {

        return mapper.getSummaryGoodsTotal(leaderId, groupId, pointId, keyword);
    }


    // (团长端首页)商品维度统计分页列表, groupId/pointId<=0 或 null 表示不过滤
    @Override
    public List<Map<String, Object>> getSummaryGoodsPageList(Long leaderId, Long groupId, Long pointId, String keyword, int offset, int limit) {

        return mapper.getSummaryPointGoodsPageList(leaderId, groupId, pointId, keyword, offset, limit);
    }


    @Override
    public List<Map<String, Object>> getSummaryPointOrderGoodsSkuList(Long leaderId, Long pointId, Long goodsId, Integer startTime, Integer endTime) {

        return mapper.getSummaryPointOrderGoodsSkuList(leaderId, pointId, goodsId, startTime, endTime);
    }


    @Override
    public List<Map<String, Object>> getSummaryPointOrderGoodsPackList(Long leaderId, Long pointId, Long goodsId, Integer startTime, Integer endTime) {

        return mapper.getSummaryPointOrderGoodsPackList(leaderId, pointId, goodsId, startTime, endTime);
    }


    @Override
    public GbOrderInfo getOrderInfoByOrderNo(String orderNo) {
        return mapper.getOrderInfoByOrderNo(orderNo);
    }

    @Override
    public Boolean existsByOrderNo(String orderNo) {
        int count = mapper.existsByOrderNo(orderNo);
        if (count > 0) {
            return true;
        }
        return false;
    }

    /**
     * 查询所有订单数
     *
     * @param leaderId
     * @return
     */
    @Override
    public List<GbOrderInfo> getAllByLeaderId(Long leaderId) {
        return mapper.getAllByLeaderId(leaderId);
    }

    @Override
    public List<GbOrderInfo> getPaidOrderInfoBy(Long memberId, Long shopId) {
        return mapper.getPaidOrderInfoBy(memberId, shopId);
    }

    // 用户端-查询还有商品未全部收货的订单列表(条件: 用户id, 团长id; 状态1待收货/2部分收货/5售后,
    // 存在未核销商品(收货数<购买数); 状态5时还须购买数>(已核销数+退款数), 并回填订单商品列表)
    @Override
    public List<GbOrderInfo> getNotAllReceiptOrderList(Long memberId, Long leaderId) {
        List<GbOrderInfo> orderList = mapper.getNotAllReceiptOrderList(memberId, leaderId);
        if (CollectionUtils.isEmpty(orderList)) {
            return orderList;
        }
        // 批量查询订单的商品信息, 按 orderNo 关联回填
        List<String> orderNos = orderList.stream()
                .map(GbOrderInfo::getOrderNo)
                .collect(Collectors.toList());
        LambdaQueryWrapper<GbOrderGoodsInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.in(GbOrderGoodsInfo::getOrderNo, orderNos);
        queryWrapper.orderByAsc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(queryWrapper);
        // 回填历史订单缺失的规格名称
        fillOrderGoodsSkuNames(goodsList);

        Map<String, List<GbOrderGoodsInfo>> goodsMap = new HashMap<>();
        if (!CollectionUtils.isEmpty(goodsList)) {
            for (GbOrderGoodsInfo item : goodsList) {
                goodsMap.computeIfAbsent(item.getOrderNo(), k -> new ArrayList<>()).add(item);
            }
        }
        for (GbOrderInfo item : orderList) {
            item.setGoodsInfoList(goodsMap.getOrDefault(item.getOrderNo(), new ArrayList<>()));
        }
        return orderList;
    }

    // 标记订单已调用微信发货(wx_shipment:0=未调用,1=已调用)
    @Override
    public Boolean updateWxShipment(String orderNo) {

        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        updateWrapper.set(GbOrderInfo::getWxShipment, 1);
        updateWrapper.set(GbOrderInfo::getUpdateTime, TimeUtils.getTimeStamp());
        int flag = mapper.update(updateWrapper);
        return flag > 0 ? true : false;
    }

    // 根据订单号修改确认收货操作标记(click_confirm_flag:0=未操作,1=已操作)
    @Override
    public Boolean updateClickConfirmFlag(String orderNo, Integer flag) {

        LambdaUpdateWrapper<GbOrderInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        updateWrapper.set(GbOrderInfo::getClickConfirmFlag, flag);
        updateWrapper.set(GbOrderInfo::getUpdateTime, TimeUtils.getTimeStamp());
        int result = mapper.update(updateWrapper);
        return result > 0 ? true : false;
    }

    @Override
    public int updateGoodsNum(List<GbOrderGoodsInfo> goodsList) {
        if (CollectionUtils.isEmpty(goodsList)) {
            return 0;
        }
        for (GbOrderGoodsInfo item : goodsList) {
            LambdaUpdateWrapper<GbOrderGoodsInfo> updateGoodsWrapper = Wrappers.lambdaUpdate();
            updateGoodsWrapper.eq(GbOrderGoodsInfo::getId, item.getId());
            updateGoodsWrapper.set(GbOrderGoodsInfo::getReceiptNum, item.getGoodsNum());
            goodsMapper.update(updateGoodsWrapper);
        }
        //后续需要逻辑再改成具体条数
        return 1;
    }

    /**
     * 用户申请退款/退货成功后维护商品行的退款占用:
     * 1) 售后状态置待审核(apply_refund=1)
     * 2) 按退款类型累加退款数量(refund_num, 退待收货部分)或退货退款数量(refund_goods_num, 退已收货部分)
     * 注意: 入参 goodsList 中的 refundNum/refundGoodsNum 存放的是"本次申请值", 由调用方在内存中赋值;
     * 商品维度退款金额不落库, 由 退款数量×商品单价 推算
     *
     * @param goodsList     本次申请的商品行(内存值携带本次申请数量)
     * @param isReturnGoods 1=退款(退待收货部分) 2=退货退款(退已收货部分)
     */
    @Override
    public int updateOrderGoodsRefundByOrderNo(List<GbOrderGoodsInfo> goodsList, int isReturnGoods) {
        if (CollectionUtils.isEmpty(goodsList) || (isReturnGoods != 1 && isReturnGoods != 2)) {
            return 0;
        }
        // 实际更新的商品行数
        int updated = 0;
        for (GbOrderGoodsInfo item : goodsList) {
            // 本次申请数量(调用方在内存中赋值), 取绝对值防御负数; 为空或<=0说明该行未真正申请, 跳过避免误置售后状态
            int applyNum = isReturnGoods == 1
                    ? (item.getRefundNum() == null ? 0 : Math.abs(item.getRefundNum()))
                    : (item.getRefundGoodsNum() == null ? 0 : Math.abs(item.getRefundGoodsNum()));
            if (applyNum <= 0 || item.getId() == null) {
                log.warn("申请退款维护商品行退款数量跳过: orderGoodsId={}, isReturnGoods={}, applyNum={}", item.getId(), isReturnGoods, applyNum);
                continue;
            }
            LambdaUpdateWrapper<GbOrderGoodsInfo> updateGoodsWrapper = Wrappers.lambdaUpdate();
            updateGoodsWrapper.eq(GbOrderGoodsInfo::getId, item.getId());
            // 售后状态置待审核, 退款数量按本次申请值累加(占坑: 审核同意保留, 审核拒绝时回退)
            updateGoodsWrapper.set(GbOrderGoodsInfo::getApplyRefund, 1);
            // 申请退中数量: 覆盖为本次申请数量(同一商品行同一时间只有一笔待审核申请, 审核处理后置0)
            updateGoodsWrapper.set(GbOrderGoodsInfo::getApplyRefundNum, applyNum);
            if (isReturnGoods == 1) {
                updateGoodsWrapper.setSql("refund_num = refund_num + {0}", applyNum);
            } else {
                updateGoodsWrapper.setSql("refund_goods_num = refund_goods_num + {0}", applyNum);
            }
            updated += goodsMapper.update(updateGoodsWrapper);
        }
        return updated;
    }

    // 审核(同意2/不同意3)处理完成后把商品行售后状态置为审核结果;
    // 同时把"申请退中数量"置0: 该行已不再处于"申请中", 避免团长端待审核列表/再次申请时数量残留
    @Override
    public void updateOrderGoodsApplyStatus(String orderNo, List<Long> orderGoodsIds, int status) {
        if (!CollectionUtils.isEmpty(orderGoodsIds)) {
            for (Long id : orderGoodsIds) {
                LambdaUpdateWrapper<GbOrderGoodsInfo> updateGoodsWrapper = Wrappers.lambdaUpdate();
                updateGoodsWrapper.eq(GbOrderGoodsInfo::getId, id);
                updateGoodsWrapper.eq(GbOrderGoodsInfo::getOrderNo, orderNo);
                updateGoodsWrapper.set(GbOrderGoodsInfo::getApplyRefund, status);
                // 待审核(1)保持不变, 审核处理完成(同意/不同意)时清空申请退中数量
                if (status != 1) {
                    updateGoodsWrapper.set(GbOrderGoodsInfo::getApplyRefundNum, 0);
                }
                goodsMapper.update(updateGoodsWrapper);
            }
        }
    }

    /**
     * 审核拒绝时回退商品行本次申请累计的退款/退货退款数量
     * 申请时商品行数量占坑(主表refund_fee金额改为退款回调成功后才累加, 不在申请时占坑),
     * 拒绝则按本次申请量回退, 否则占坑导致无法再次申请/数量虚高
     *
     * @param refundNumMap  key=订单商品id, value=本次申请数量(审核拒绝时从请求回传)
     * @param isReturnGoods 1=退款(退待收货部分, 回退refund_num) 2=退货退款(退已收货部分, 回退refund_goods_num)
     */
    @Override
    public int deductOrderGoodsRefundByOrderNo(Map<Long, Integer> refundNumMap, int isReturnGoods) {
        if (refundNumMap == null || refundNumMap.isEmpty() || (isReturnGoods != 1 && isReturnGoods != 2)) {
            return 0;
        }
        int affected = 0;
        for (Map.Entry<Long, Integer> entry : refundNumMap.entrySet()) {
            // 强类型防御: Map<Long, Integer> 已保证 key/value 类型, 此处防御未来重构(如改为 Map<?, ?>)时类型被绕过
            if (!(entry.getKey() instanceof Long) || !(entry.getValue() instanceof Integer)) {
                continue;
            }
            Long orderGoodsId = entry.getKey();
            if (orderGoodsId == null || orderGoodsId <= 0L) {
                continue;
            }
            Integer rawValue = entry.getValue();
            // 边界保护:
            // 1) rawValue <= 0 直接丢弃, 不产生任何SQL, 防止"refund_num - 负数"反向回写
            // 2) Math.abs(Integer.MIN_VALUE) 仍为 Integer.MIN_VALUE, 需手动夹到 [0, Integer.MAX_VALUE/2],
            //    避免出现"refund_num = refund_num - 负数"反向加回去的越界回写
            // 3) 防御未来被反射/AOP绕过方法签名类型校验的输入
            int refundNum = (rawValue == null || rawValue <= 0) ? 0 : Math.min(rawValue, Integer.MAX_VALUE / 2);
            if (refundNum <= 0) {
                continue;
            }

            LambdaUpdateWrapper<GbOrderGoodsInfo> updateGoodsWrapper = Wrappers.lambdaUpdate();
            updateGoodsWrapper.eq(GbOrderGoodsInfo::getId, orderGoodsId);

            // SQL 安全性说明:
            // - 模板字符串 "refund_num = IF(refund_num >= {0}, refund_num - {0}, 0)" 中的 {0} 是 MyBatis Plus 的
            //   setSql(String, Object...) 内置参数化占位符, 编译期会被替换为 JDBC 的 ? 占位符, 并通过
            //   PreparedStatement.setObject(int, Object) 绑定真实参数(非字符串拼接).
            // - refundNum 在本方法内已被强转为 int(Java 基本类型), 不存在任何字符串注入路径, 攻击面为零.
            // - IF 表达式防止 refund_num 回退到负数.
            if (isReturnGoods == 1) {
                updateGoodsWrapper.setSql("refund_num = IF(refund_num >= {0}, refund_num - {0}, 0)", refundNum);
            } else {
                updateGoodsWrapper.setSql("refund_goods_num = IF(refund_goods_num >= {0}, refund_goods_num - {0}, 0)", refundNum);
            }
            // 审核拒绝: 本次申请被驳回, 申请退中数量清零(回退占坑后该行已无"申请中"数量, 可再次申请)
            updateGoodsWrapper.set(GbOrderGoodsInfo::getApplyRefundNum, 0);
            affected += goodsMapper.update(updateGoodsWrapper);
        }
        return affected > 0 ? 1 : 0;
    }

    /**
     * 批量退款(团长主动退款)时同步商品行退款/退货退款数量到订单商品表
     * 正常售后流程数量在用户申请时占坑累计; 批量退款无申请环节, 在审核同意且退款受理成功后一次性累计,
     * 保证商品行退款数据与实际退款一致(与 deductOrderGoodsRefundByOrderNo 拒绝回退互为逆操作)
     *
     * @param refundNumMap  key=订单商品id, value=本次退款数量(审核请求回传)
     * @param isReturnGoods 2=退货退款(累计refund_goods_num), 其他=退款(累计refund_num)
     */
    @Override
    public int addOrderGoodsRefundByOrderNo(Map<Long, Integer> refundNumMap, int isReturnGoods) {
        if (refundNumMap == null || refundNumMap.isEmpty()) {
            return 0;
        }
        int affected = 0;
        for (Map.Entry<Long, Integer> entry : refundNumMap.entrySet()) {
            Long orderGoodsId = entry.getKey();
            Integer rawValue = entry.getValue();
            if (orderGoodsId == null || orderGoodsId <= 0L) {
                continue;
            }
            // 边界保护: 非正数直接丢弃; 上限夹到 Integer.MAX_VALUE/2, 防御异常大数导致累计越界为负
            int refundNum = (rawValue == null || rawValue <= 0) ? 0 : Math.min(rawValue, Integer.MAX_VALUE / 2);
            if (refundNum <= 0) {
                continue;
            }
            LambdaUpdateWrapper<GbOrderGoodsInfo> updateGoodsWrapper = Wrappers.lambdaUpdate();
            updateGoodsWrapper.eq(GbOrderGoodsInfo::getId, orderGoodsId);
            // setSql 的 {0} 为 MyBatis Plus 参数化占位符(PreparedStatement 绑定, 非字符串拼接)
            // 数量上限语义(与统计口径 unverify = goods_num - receipt_num - refund_num 对齐):
            // - refund_num(退未核销部分): 累计上限 goods_num - receipt_num, 防止超过后统计减法出现负数语义;
            // - refund_goods_num(退已核销部分): 累计上限 receipt_num;
            // - GREATEST(原值, ...) 保证只增不减(不因上限而回退已有累计);
            // - CAST AS SIGNED: 列为 UNSIGNED, 减法下溢会直接报错, 转有符号运算保证安全
            if (isReturnGoods == 2) {
                updateGoodsWrapper.setSql(
                        "refund_goods_num = GREATEST(refund_goods_num, LEAST(refund_goods_num + {0}, CAST(IFNULL(receipt_num, 0) AS SIGNED)))",
                        refundNum);
            } else {
                updateGoodsWrapper.setSql(
                        "refund_num = GREATEST(refund_num, LEAST(refund_num + {0}, CAST(goods_num AS SIGNED) - CAST(IFNULL(receipt_num, 0) AS SIGNED)))",
                        refundNum);
            }
            affected += goodsMapper.update(updateGoodsWrapper);
        }
        return affected > 0 ? 1 : 0;
    }

    /**
     * 审核同意某批退款后判断订单商品是否全部退款完成:
     * 每个商品行必须已同意(apply_refund=2)且 退款数量(refund_num) + 退货退款数量(refund_goods_num) >= 购买数量
     * 0=全部退完, 1=还有未退完/未同意的商品
     */
    @Override
    public int getOrderGoodsStatus(String orderNo) {
        LambdaQueryWrapper<GbOrderGoodsInfo> queryWrapper2 = Wrappers.lambdaQuery();
        queryWrapper2.eq(GbOrderGoodsInfo::getOrderNo, orderNo);
        queryWrapper2.orderByAsc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(queryWrapper2);
        if (!CollectionUtils.isEmpty(goodsList)) {
            for (GbOrderGoodsInfo goods : goodsList) {
                int goodsNum = goods.getGoodsNum() == null ? 0 : goods.getGoodsNum();
                // 退款数量(退待收货部分, 申请累计)
                int refundNum = goods.getRefundNum() == null ? 0 : goods.getRefundNum();
                // 退货退款数量(退已收货部分, 申请累计)
                int refundGoodsNum = goods.getRefundGoodsNum() == null ? 0 : goods.getRefundGoodsNum();
                // 商品行未同意售后 或 申请数量未覆盖购买数量 -> 还有未退完的商品, 不改主订单状态
                if (goods.getApplyRefund() == null || goods.getApplyRefund() != 2 || refundNum + refundGoodsNum < goodsNum) {
                    return 1;
                }
            }
        }
        return 0;
    }

    // 回填订单商品规格名称(sku_names): 历史订单下单时前端未提交skunames导致落库为空,
    // 此处依据 sku_id 批量查询SKU表在内存中补齐(不回写数据库), 保证 OrderResponse.goods[].goodsInfo(规格名称)不为空
    private void fillOrderGoodsSkuNames(List<GbOrderGoodsInfo> goodsList) {
        if (CollectionUtils.isEmpty(goodsList)) {
            return;
        }
        // 仅处理: 普通商品(goodsType=1) + 选择了规格(skuId>0) + 规格名称为空 的商品行
        List<Long> skuIds = goodsList.stream()
                .filter(goods -> goods.getGoodsType() != null && goods.getGoodsType() == 1)
                .filter(goods -> goods.getSkuId() != null && goods.getSkuId() > 0)
                .filter(goods -> StringUtils.isEmpty(goods.getSkuNames()))
                .map(GbOrderGoodsInfo::getSkuId)
                .distinct()
                .collect(Collectors.toList());
        if (CollectionUtils.isEmpty(skuIds)) {
            return;
        }
        List<GbGoodsSkuInfo> skuList = goodsSkuInfoService.getGoodsSkuInfoList(skuIds);
        if (CollectionUtils.isEmpty(skuList)) {
            return;
        }
        Map<Long, String> skuNameMap = skuList.stream()
                .filter(sku -> sku.getSkuNames() != null && sku.getSkuNames().length() > 0)
                .collect(Collectors.toMap(GbGoodsSkuInfo::getSkuId, GbGoodsSkuInfo::getSkuNames, (a, b) -> a));
        if (skuNameMap.isEmpty()) {
            return;
        }
        for (GbOrderGoodsInfo goods : goodsList) {
            if (goods.getGoodsType() != null && goods.getGoodsType() == 1
                    && goods.getSkuId() != null && goods.getSkuId() > 0
                    && StringUtils.isEmpty(goods.getSkuNames())
                    && skuNameMap.containsKey(goods.getSkuId())) {
                goods.setSkuNames(skuNameMap.get(goods.getSkuId()));
            }
        }
    }

    //用户订单列表查询
    @Override
    public List<GbOrderInfo> getMemberOrderList(Long memberId, Integer status, String goodsName, int page, int pageSize) {
        List<GbOrderInfo> result;
        // 1. 查询符合条件的订单(分页)
        if (StringUtils.isEmpty(goodsName)) {
            LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
            queryWrapper.eq(GbOrderInfo::getMemberId, memberId);
            appendOrderStatusCondition(queryWrapper, status);
            queryWrapper.orderByDesc(GbOrderInfo::getId);
            queryWrapper.last("limit " + (page - 1) * pageSize + "," + pageSize);
            result = mapper.selectList(queryWrapper);
        } else {
            // 先按商品名称模糊查询订单商品, 拿到命中的订单号
            LambdaQueryWrapper<GbOrderGoodsInfo> goodsWrapper = Wrappers.lambdaQuery();
            goodsWrapper.like(GbOrderGoodsInfo::getGoodsName, goodsName);
            goodsWrapper.orderByDesc(GbOrderGoodsInfo::getId);
            List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(goodsWrapper);
            if (CollectionUtils.isEmpty(goodsList)) {
                return new ArrayList<>();
            }
            List<String> orderNoList = goodsList.stream()
                    .map(GbOrderGoodsInfo::getOrderNo)
                    .filter(Objects::nonNull)
                    .distinct()
                    .collect(Collectors.toList());
            if (CollectionUtils.isEmpty(orderNoList)) {
                return new ArrayList<>();
            }
            LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
            queryWrapper.eq(GbOrderInfo::getMemberId, memberId);
            queryWrapper.in(GbOrderInfo::getOrderNo, orderNoList);
            appendOrderStatusCondition(queryWrapper, status);
            queryWrapper.orderByDesc(GbOrderInfo::getId);
            queryWrapper.last("limit " + (page - 1) * pageSize + "," + pageSize);
            result = mapper.selectList(queryWrapper);
        }
        if (CollectionUtils.isEmpty(result)) {
            return new ArrayList<>();
        }

        // 2. 批量查询本页订单的商品信息, 按 orderNo 关联
        List<String> orderNos = result.stream()
                .map(GbOrderInfo::getOrderNo)
                .collect(Collectors.toList());
        LambdaQueryWrapper<GbOrderGoodsInfo> queryWrapper2 = Wrappers.lambdaQuery();
        queryWrapper2.in(GbOrderGoodsInfo::getOrderNo, orderNos);
        queryWrapper2.orderByDesc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(queryWrapper2);
        // 回填历史订单缺失的规格名称
        fillOrderGoodsSkuNames(goodsList);

        Map<String, List<GbOrderGoodsInfo>> goodsMap = new HashMap<>();
        if (!CollectionUtils.isEmpty(goodsList)) {
            for (GbOrderGoodsInfo item : goodsList) {
                String tempNo = item.getOrderNo();
                if (goodsMap.containsKey(tempNo)) {
                    goodsMap.get(tempNo).add(item);
                } else {
                    List<GbOrderGoodsInfo> tempList = new ArrayList<>();
                    tempList.add(item);
                    goodsMap.put(tempNo, tempList);
                }
            }
        }

        for (GbOrderInfo item : result) {
            item.setGoodsInfoList(goodsMap.getOrDefault(item.getOrderNo(), new ArrayList<>()));
        }

        return result;
    }

    // 用户售后订单列表: 支持按商品名称模糊过滤; 同一订单不同商品可能处于不同售后(审核)状态
    // (1 待审核 2 同意 3 不同意), 因此按(订单,审核状态)拆分返回, 每种状态一行(该行goods为该状态商品子集)
    @Override
    public List<GbOrderInfo> getMemberApplyRefundOrderList(Long memberId, Integer status, String goodsName, int page, int pageSize) {
        // 参数防御: 避免 limit 偏移量出现负数, pageSize 限制上限
        page = Math.max(page, 1);
        pageSize = Math.min(Math.max(pageSize, 1), 20);
        String trimGoodsName = StringUtils.isEmpty(goodsName) ? null : goodsName.trim();
        // 售后(审核)状态: 1 待审核 2 同意 3 不同意; 不传=查询该用户所有存在售后记录(1/2/3)的订单
        List<Integer> statusScope = (status != null && status >= 1 && status <= 3)
                ? Arrays.asList(status)
                : Arrays.asList(1, 2, 3);

        // 1. 先按商品名称/售后(审核)状态过滤订单商品行, 拿到命中的订单号集合(仅限当前用户的订单)
        LambdaQueryWrapper<GbOrderGoodsInfo> hitGoodsWrapper = Wrappers.lambdaQuery();
        hitGoodsWrapper.in(GbOrderGoodsInfo::getApplyRefund, statusScope);
        if (trimGoodsName != null) {
            hitGoodsWrapper.like(GbOrderGoodsInfo::getGoodsName, trimGoodsName);
        }
        hitGoodsWrapper.inSql(GbOrderGoodsInfo::getOrderNo,
                "select order_no from gb_order_info where member_id = " + memberId);
        List<GbOrderGoodsInfo> hitGoodsList = goodsMapper.selectList(hitGoodsWrapper);
        if (CollectionUtils.isEmpty(hitGoodsList)) {
            return new ArrayList<>();
        }
        List<String> hitOrderNos = hitGoodsList.stream()
                .map(GbOrderGoodsInfo::getOrderNo)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());

        // 2. 用命中的订单号分页查询订单(按订单id倒序)
        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderInfo::getMemberId, memberId);
        queryWrapper.in(GbOrderInfo::getOrderNo, hitOrderNos);
        queryWrapper.orderByDesc(GbOrderInfo::getId);
        queryWrapper.last("limit " + (page - 1) * pageSize + "," + pageSize);
        List<GbOrderInfo> orderList = mapper.selectList(queryWrapper);
        if (CollectionUtils.isEmpty(orderList)) {
            return new ArrayList<>();
        }

        // 3. 批量查询本页订单对应的售后商品行(过滤条件与步骤1保持一致), 按 orderNo 关联
        List<String> orderNos = orderList.stream()
                .map(GbOrderInfo::getOrderNo)
                .collect(Collectors.toList());
        LambdaQueryWrapper<GbOrderGoodsInfo> goodsWrapper = Wrappers.lambdaQuery();
        goodsWrapper.in(GbOrderGoodsInfo::getOrderNo, orderNos);
        goodsWrapper.in(GbOrderGoodsInfo::getApplyRefund, statusScope);
        if (trimGoodsName != null) {
            goodsWrapper.like(GbOrderGoodsInfo::getGoodsName, trimGoodsName);
        }
        goodsWrapper.orderByDesc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(goodsWrapper);
        if (CollectionUtils.isEmpty(goodsList)) {
            return new ArrayList<>();
        }
        // 回填历史订单缺失的规格名称
        fillOrderGoodsSkuNames(goodsList);
        Map<String, List<GbOrderGoodsInfo>> goodsMap = new HashMap<>();
        for (GbOrderGoodsInfo item : goodsList) {
            String orderNo = item.getOrderNo();
            if (goodsMap.containsKey(orderNo)) {
                goodsMap.get(orderNo).add(item);
            } else {
                List<GbOrderGoodsInfo> tempList = new ArrayList<>();
                tempList.add(item);
                goodsMap.put(orderNo, tempList);
            }
        }

        // 4. 组装: 同一订单的商品可能处于不同售后(审核)状态, 按状态拆分成多行返回
        //    例: 同一订单3个商品状态分别为 1待审核/2同意/3不同意 时, 该订单拆成3条数据展示
        List<GbOrderInfo> result = new ArrayList<>();
        for (GbOrderInfo item : orderList) {
            List<GbOrderGoodsInfo> orderGoodsList = goodsMap.get(item.getOrderNo());
            if (CollectionUtils.isEmpty(orderGoodsList)) {
                continue;
            }
            // 按审核状态分组(状态顺序固定 1->2->3, 保证同一订单多行展示顺序稳定)
            Map<Integer, List<GbOrderGoodsInfo>> statusGroupMap = new LinkedHashMap<>();
            for (GbOrderGoodsInfo goods : orderGoodsList) {
                Integer goodsStatus = goods.getApplyRefund() == null ? 0 : goods.getApplyRefund();
                List<GbOrderGoodsInfo> groupList = statusGroupMap.get(goodsStatus);
                if (groupList == null) {
                    groupList = new ArrayList<>();
                    statusGroupMap.put(goodsStatus, groupList);
                }
                groupList.add(goods);
            }
            for (Integer groupStatus : statusScope) {
                List<GbOrderGoodsInfo> groupGoods = statusGroupMap.get(groupStatus);
                if (CollectionUtils.isEmpty(groupGoods)) {
                    continue;
                }
                GbOrderInfo orderView = new GbOrderInfo();
                BeanUtils.copyProperties(item, orderView);
                orderView.setGoodsInfoList(groupGoods);
                result.add(orderView);
            }
        }
        return result;
    }

    @Override
    public List<GbOrderInfo> getLeaderOrderList(Long leaderId, Long groupId, Long pointId, String keyword,
                                                Integer status, int page, int pageSize) {
        // 参数防御: 避免 limit 偏移量出现负数, pageSize 限制上限
        page = Math.max(page, 1);
        pageSize = Math.min(Math.max(pageSize, 1), 20);

        String trimKeyword = StringUtils.isEmpty(keyword) ? null : keyword.trim();
        // keyword 为纯数字时视为手机号, 否则视为商品名称
        boolean isPhone = trimKeyword != null && trimKeyword.matches("\\d+");

        List<GbOrderInfo> result;
        // 1. 查询符合条件的订单(分页)
        if (trimKeyword == null || isPhone) {
            // keyword 为空: 查全部; keyword 为手机号: 按手机号模糊匹配
            LambdaQueryWrapper<GbOrderInfo> queryWrapper = buildLeaderOrderQueryWrapper(leaderId, groupId, status, null, pointId);
            if (isPhone) {
                queryWrapper.like(GbOrderInfo::getMobile, trimKeyword);
            }
            queryWrapper.orderByDesc(GbOrderInfo::getId);
            queryWrapper.last("limit " + (page - 1) * pageSize + "," + pageSize);
            result = mapper.selectList(queryWrapper);
        } else {
            // 先按商品名称模糊查询订单商品, 拿到命中的订单号
            LambdaQueryWrapper<GbOrderGoodsInfo> goodsWrapper = Wrappers.lambdaQuery();
            goodsWrapper.like(GbOrderGoodsInfo::getGoodsName, trimKeyword);
            goodsWrapper.orderByDesc(GbOrderGoodsInfo::getId);
            List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(goodsWrapper);
            List<String> orderNoList = goodsList.stream()
                    .map(GbOrderGoodsInfo::getOrderNo)
                    .filter(Objects::nonNull)
                    .distinct()
                    .collect(Collectors.toList());
            if (CollectionUtils.isEmpty(orderNoList)) {
                return new ArrayList<>();
            }
            LambdaQueryWrapper<GbOrderInfo> queryWrapper = buildLeaderOrderQueryWrapper(leaderId, groupId, status, orderNoList, pointId);
            queryWrapper.orderByDesc(GbOrderInfo::getId);
            queryWrapper.last("limit " + (page - 1) * pageSize + "," + pageSize);
            result = mapper.selectList(queryWrapper);
        }
        if (CollectionUtils.isEmpty(result)) {
            return new ArrayList<>();
        }

        // 2. 批量查询本页订单的商品信息, 按 orderNo 关联
        List<String> orderNos = result.stream()
                .map(GbOrderInfo::getOrderNo)
                .collect(Collectors.toList());
        LambdaQueryWrapper<GbOrderGoodsInfo> goodsWrapper = Wrappers.lambdaQuery();
        goodsWrapper.in(GbOrderGoodsInfo::getOrderNo, orderNos);
        goodsWrapper.orderByDesc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(goodsWrapper);

        Map<String, List<GbOrderGoodsInfo>> goodsMap = new HashMap<>();
        if (!CollectionUtils.isEmpty(goodsList)) {
            for (GbOrderGoodsInfo item : goodsList) {
                goodsMap.computeIfAbsent(item.getOrderNo(), k -> new ArrayList<>()).add(item);
            }
        }

        for (GbOrderInfo item : result) {
            item.setGoodsInfoList(goodsMap.getOrDefault(item.getOrderNo(), new ArrayList<>()));
        }

        return result;
    }

    // 构造团长订单查询条件(公共部分)
    private LambdaQueryWrapper<GbOrderInfo> buildLeaderOrderQueryWrapper(Long leaderId, Long groupId,
                                                                         Integer status, List<String> orderNos, Long pointId) {
        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderInfo::getLeaderId, leaderId);
        if (!CollectionUtils.isEmpty(orderNos)) {
            queryWrapper.in(GbOrderInfo::getOrderNo, orderNos);
        }
        if (groupId != null && groupId > 0) {
            queryWrapper.eq(GbOrderInfo::getGroupId, groupId);
        }
        if (pointId != null && pointId > 0) {
            queryWrapper.eq(GbOrderInfo::getPointId, pointId);
        }
        appendOrderStatusCondition(queryWrapper, status);
        return queryWrapper;
    }

    // 拼装订单状态查询条件: 查询参数 status=5(售后) 时, 数据库中 status=4(已退款)、5(售后) 的数据都要返回
    private void appendOrderStatusCondition(LambdaQueryWrapper<GbOrderInfo> queryWrapper, Integer status) {

        if (status == null) {
            // 不传 status(查全部)时过滤掉已取消(6)的订单; 前端需要单独查看已取消订单时显式传 status=6
            queryWrapper.ne(GbOrderInfo::getStatus, OrderStatusEnum.CANCELED.getCode());
            return;
        }
        if (status == OrderStatusEnum.APPLY_REFUND.getCode()) {
            queryWrapper.in(GbOrderInfo::getStatus,
                    OrderStatusEnum.REFUNDED.getCode(), OrderStatusEnum.APPLY_REFUND.getCode());
            return;
        }
        queryWrapper.eq(GbOrderInfo::getStatus, status);
    }

    @Override
    public List<GbOrderInfo> getLeaderApplyRefundOrderList(Long leaderId, Long groupId, Long pointId, String keyword,
                                                           Integer applyStatus, int startTime, int endTime, int page, int pageSize) {
        // 1. 查询售后订单(分页)
        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderInfo::getLeaderId, leaderId);
        queryWrapper.in(GbOrderInfo::getStatus,
                OrderStatusEnum.REFUNDED.getCode(), OrderStatusEnum.APPLY_REFUND.getCode());
        if (groupId != null && groupId > 0) {
            queryWrapper.eq(GbOrderInfo::getGroupId, groupId);
        }
        if (pointId != null && pointId > 0) {
            queryWrapper.eq(GbOrderInfo::getPointId, pointId);
        }
        // 下单时间范围过滤: 开始日期取当天00:00:00, 结束日期取当天23:59:59, <=0 表示不过滤
        if (startTime > 0) {
            queryWrapper.ge(GbOrderInfo::getAddTime, startTime);
        }
        if (endTime > 0) {
            queryWrapper.le(GbOrderInfo::getAddTime, endTime);
        }
        // keyword 为纯数字(手机号)时, 按手机号过滤订单
        if (!StringUtils.isEmpty(keyword) && isMobileKeyword(keyword)) {
            queryWrapper.like(GbOrderInfo::getMobile, keyword);
        }
        queryWrapper.orderByDesc(GbOrderInfo::getId);
        queryWrapper.last("limit " + (page - 1) * pageSize + "," + pageSize);
        List<GbOrderInfo> orderList = mapper.selectList(queryWrapper);
        log.info("售后-查询订单列表,orderList:{}", JSON.toJSONString(orderList));
        if (CollectionUtils.isEmpty(orderList)) {
            return new ArrayList<>();
        }

        // 2. 批量查询本页订单的商品信息, 按 orderNo 关联
        List<String> orderNos = orderList.stream()
                .map(GbOrderInfo::getOrderNo)
                .collect(Collectors.toList());
        LambdaQueryWrapper<GbOrderGoodsInfo> queryWrapper2 = Wrappers.lambdaQuery();
        queryWrapper2.in(GbOrderGoodsInfo::getOrderNo, orderNos);
        if (applyStatus != null) {
            queryWrapper2.eq(GbOrderGoodsInfo::getApplyRefund, applyStatus);
        }
        // keyword 手机号(商品名称)时, 按商品名称过滤
        if (!StringUtils.isEmpty(keyword) && !isMobileKeyword(keyword)) {
            queryWrapper2.like(GbOrderGoodsInfo::getGoodsName, keyword);
        }
        queryWrapper2.orderByDesc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(queryWrapper2);
        log.info("售后-查询订单列表,goodsList:{}", JSON.toJSONString(goodsList));
        if (CollectionUtils.isEmpty(goodsList)) {
            return new ArrayList<>();
        }

        Map<String, List<GbOrderGoodsInfo>> goodsMap = new HashMap<>();
        for (GbOrderGoodsInfo item : goodsList) {
            String tempNo = item.getOrderNo();
            if (goodsMap.containsKey(tempNo)) {
                goodsMap.get(tempNo).add(item);
            } else {
                List<GbOrderGoodsInfo> tempList = new ArrayList<>();
                tempList.add(item);
                goodsMap.put(tempNo, tempList);
            }
        }

        List<GbOrderInfo> result = new ArrayList<>();
        for (GbOrderInfo item : orderList) {
            String tempNo = item.getOrderNo();
            if (goodsMap.containsKey(tempNo)) {
                item.setGoodsInfoList(goodsMap.get(tempNo));
                result.add(item);
            }
        }
        return result;
    }

    // (团长端-退款申请列表)待审核申请订单总数: 口径与 getLeaderApplyRefundOrderPage 一致(订单状态5售后, 存在待审核(apply_refund=1)商品行)
    @Override
    public Long getLeaderApplyRefundOrderCount(Long leaderId, String keyword) {

        Long count = mapper.getLeaderApplyRefundOrderCount(leaderId, keyword);
        return count == null ? 0L : count;
    }

    // (团长端-退款申请列表)待审核申请订单分页列表: 先按与总数一致的口径分页取订单号, 再批量回填订单与整笔待审核商品行
    @Override
    public List<GbOrderInfo> getLeaderApplyRefundOrderPage(Long leaderId, String keyword, int page, int pageSize) {

        // 1. 按与总数统计完全一致的口径分页取订单号(SQL 内完成"存在待审核商品行"筛选, 保证每页条数与总数匹配)
        int offset = (page - 1) * pageSize;
        List<String> orderNos = mapper.getLeaderApplyRefundOrderNoList(leaderId, keyword, offset, pageSize);
        if (CollectionUtils.isEmpty(orderNos)) {
            return new ArrayList<>();
        }

        // 2. 批量查询本页订单
        LambdaQueryWrapper<GbOrderInfo> orderWrapper = Wrappers.lambdaQuery();
        orderWrapper.in(GbOrderInfo::getOrderNo, orderNos);
        List<GbOrderInfo> orderList = mapper.selectList(orderWrapper);
        if (CollectionUtils.isEmpty(orderList)) {
            return new ArrayList<>();
        }

        // 3. 批量查询待审核商品行(整笔申请的待审核行全部返回, 不按 keyword 过滤商品名, 避免团长审核时只处理部分商品行)
        LambdaQueryWrapper<GbOrderGoodsInfo> goodsWrapper = Wrappers.lambdaQuery();
        goodsWrapper.in(GbOrderGoodsInfo::getOrderNo, orderNos);
        goodsWrapper.eq(GbOrderGoodsInfo::getApplyRefund, 1);
        goodsWrapper.orderByDesc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(goodsWrapper);

        Map<String, List<GbOrderGoodsInfo>> goodsMap = new HashMap<>();
        if (!CollectionUtils.isEmpty(goodsList)) {
            for (GbOrderGoodsInfo item : goodsList) {
                goodsMap.computeIfAbsent(item.getOrderNo(), k -> new ArrayList<>()).add(item);
            }
        }

        // 4. 按分页顺序(order id desc)组装返回
        Map<String, GbOrderInfo> orderMap = new HashMap<>();
        for (GbOrderInfo item : orderList) {
            orderMap.put(item.getOrderNo(), item);
        }
        List<GbOrderInfo> result = new ArrayList<>();
        for (String orderNo : orderNos) {
            GbOrderInfo order = orderMap.get(orderNo);
            if (order == null) {
                continue;
            }
            order.setGoodsInfoList(goodsMap.getOrDefault(orderNo, new ArrayList<>()));
            result.add(order);
        }
        return result;
    }

    // (团长端-退款申请列表)待审核申请订单总数: 口径与 getLeaderApplyRefundOrderPage 一致(订单状态5售后, 存在待审核(apply_refund=1)商品行)
    @Override
    public Long getRefundApplyCount(Long leaderId) {
        Long count = mapper.getLeaderApplyRefundOrderCount(leaderId, null);
        return count == null ? 0L : count;
    }

    // (团长端-批量退款列表 /leader/approve/list)待审核退款申请订单分页列表:
    // 与 getLeaderApplyRefundOrderPage 同一口径(订单状态5售后 + 存在待审核(apply_refund=1)商品行), 额外支持团购/商品名称过滤
    @Override
    public List<GbOrderInfo> getApproveList(Long leaderId, Long groupId, String goodsName, int page, int pageSize) {
        // 参数防御: 避免 limit 偏移量出现负数, pageSize 限制上限
        page = Math.max(page, 1);
        pageSize = Math.min(Math.max(pageSize, 1), 20);
        String trimGoodsName = StringUtils.isEmpty(goodsName) ? null : goodsName.trim();

        // 1. 按统一口径分页取订单号(SQL 内完成"存在待审核商品行 + 团购/商品名称命中"筛选, 保证每页条数与口径匹配)
        int offset = (page - 1) * pageSize;
        List<String> orderNos = mapper.getApproveOrderNoList(leaderId, groupId, trimGoodsName, offset, pageSize);
        if (CollectionUtils.isEmpty(orderNos)) {
            return new ArrayList<>();
        }

        // 2. 批量查询本页订单
        LambdaQueryWrapper<GbOrderInfo> orderWrapper = Wrappers.lambdaQuery();
        orderWrapper.in(GbOrderInfo::getOrderNo, orderNos);
        List<GbOrderInfo> orderList = mapper.selectList(orderWrapper);
        if (CollectionUtils.isEmpty(orderList)) {
            return new ArrayList<>();
        }

        // 3. 批量查询待审核商品行(整笔申请的待审核行全部返回, 不按 goodsName 过滤商品名, 避免团长审核时遗漏商品行)
        LambdaQueryWrapper<GbOrderGoodsInfo> goodsWrapper = Wrappers.lambdaQuery();
        goodsWrapper.in(GbOrderGoodsInfo::getOrderNo, orderNos);
        goodsWrapper.orderByDesc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(goodsWrapper);

        Map<String, List<GbOrderGoodsInfo>> goodsMap = new HashMap<>();
        if (!CollectionUtils.isEmpty(goodsList)) {
            for (GbOrderGoodsInfo item : goodsList) {
                goodsMap.computeIfAbsent(item.getOrderNo(), k -> new ArrayList<>()).add(item);
            }
        }

        // 4. 按分页顺序(order id desc)组装返回, 丢弃无待审核商品行的订单(避免返回空行订单)
        Map<String, GbOrderInfo> orderMap = new HashMap<>();
        for (GbOrderInfo item : orderList) {
            orderMap.put(item.getOrderNo(), item);
        }
        List<GbOrderInfo> result = new ArrayList<>();
        for (String orderNo : orderNos) {
            GbOrderInfo order = orderMap.get(orderNo);
            if (order == null) {
                continue;
            }
            List<GbOrderGoodsInfo> orderGoods = goodsMap.get(orderNo);
            if (CollectionUtils.isEmpty(orderGoods)) {
                continue;
            }
            order.setGoodsInfoList(orderGoods);
            result.add(order);
        }
        return result;
    }

    // 判断 keyword 是否为手机号(纯数字)
    private Boolean isMobileKeyword(String keyword) {
        if (StringUtils.isEmpty(keyword)) {
            return false;
        }
        //return keyword.trim().matches("\\d+");
        return keyword.matches("^1[3-9]\\d{9}$");
    }

    @Override
    public Integer getSumOfGroupActivityOrder(Long groupId) {
        return mapper.getSumOfGroupActivityOrder(groupId);
    }

    /**
     * 查询团购活动的真实跟团记录
     *
     * @param groupId 团购活动id
     * @param limit   返回条数，默认20，最大50
     * @return 跟团记录列表
     */
    @Override
    public List<GroupOrderRecordResponse> getGroupOrderRecordList(Long groupId, Integer limit) {
        return getGroupOrderRecordList(groupId, null, limit);
    }

    /**
     * 查询团购活动的真实跟团记录(可按商品过滤)
     *
     * @param groupId 团购活动id
     * @param goodsId 商品id, 非空且>0时仅返回该商品的订单商品行
     * @param limit   返回条数，默认20，最大50
     * @return 跟团记录列表
     */
    @Override
    public List<GroupOrderRecordResponse> getGroupOrderRecordList(Long groupId, Long goodsId, Integer limit) {

        List<GroupOrderRecordResponse> result = new ArrayList<>();
        if (groupId == null || groupId <= 0) {
            return result;
        }
        if (limit == null || limit <= 0) {
            limit = 20;
        }
        limit = Math.min(limit, 50);

        boolean filterByGoods = goodsId != null && goodsId > 0;
        // 已支付/待收货/部分收货/已提货 视为有效订单
        LambdaQueryWrapper<GbOrderInfo> orderWrapper = Wrappers.lambdaQuery();
        orderWrapper.eq(GbOrderInfo::getGroupId, groupId);
        orderWrapper.in(GbOrderInfo::getStatus, Arrays.asList(1, 2, 3));
        orderWrapper.orderByDesc(GbOrderInfo::getId);
        // 商品维度过滤在订单商品行阶段进行, 先按倍数放大订单批次, 保证过滤后仍有足够记录
        int orderLimit = filterByGoods ? Math.min(limit * 5, 200) : limit;
        orderWrapper.last("limit 0," + orderLimit);
        List<GbOrderInfo> orderList = mapper.selectList(orderWrapper);
        if (CollectionUtils.isEmpty(orderList)) {
            return result;
        }

        List<String> orderNos = orderList.stream()
                .map(GbOrderInfo::getOrderNo)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        Map<String, GbOrderInfo> orderMap = orderList.stream()
                .collect(Collectors.toMap(GbOrderInfo::getOrderNo, v -> v, (v1, v2) -> v1));

        LambdaQueryWrapper<GbOrderGoodsInfo> goodsWrapper = Wrappers.lambdaQuery();
        goodsWrapper.in(GbOrderGoodsInfo::getOrderNo, orderNos);
        if (filterByGoods) {
            goodsWrapper.eq(GbOrderGoodsInfo::getGoodsId, goodsId);
        }
        goodsWrapper.orderByAsc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(goodsWrapper);
        if (CollectionUtils.isEmpty(goodsList)) {
            return result;
        }

        for (GbOrderGoodsInfo goods : goodsList) {
            GbOrderInfo order = orderMap.get(goods.getOrderNo());
            if (order == null) {
                continue;
            }
            Integer addTime = order.getAddTime();
            result.add(new GroupOrderRecordResponse(
                    order.getMemberId(),
                    hideMobile(order.getMobile()),
                    order.getAvatar(),
                    order.getNickname(),
                    TimeUtils.getRelativeTime(addTime == null ? 0 : addTime),
                    buildGroupRecordGoodsDesc(goods),
                    goods.getGoodsNum()
            ));
            if (result.size() >= limit) {
                break;
            }
        }
        return result;
    }

    /**
     * 手机号脱敏：只展示前2位和后4位，中间5位用*代替
     * 例如：13812345678 -> 13*****5678
     */
    private String hideMobile(String mobile) {
        if (StringUtils.isEmpty(mobile)) {
            return "";
        }
        mobile = mobile.trim();
        if (mobile.length() == 11) {
            return mobile.substring(0, 2) + "*****" + mobile.substring(7);
        }
        return mobile;
    }

    private String buildGroupRecordGoodsDesc(GbOrderGoodsInfo goods) {
        StringBuilder sb = new StringBuilder();
        if (!StringUtils.isEmpty(goods.getGoodsName())) {
            sb.append(goods.getGoodsName());
        }
        if (!StringUtils.isEmpty(goods.getSkuNames())) {
            if (sb.length() > 0) {
                sb.append("/");
            }
            sb.append(goods.getSkuNames());
        }
        return sb.toString();
    }

    // ======================= 团长端-我的团员相关接口 =======================

    /**
     * 团长端-我的团员列表
     */
    @Override
    public List<LeaderMemberListResponse> getLeaderMemberList(Long leaderId, String keyword, Integer page, Integer pageSize) {
        List<LeaderMemberListResponse> result = new ArrayList<>();
        if (leaderId == null || leaderId <= 0) {
            return result;
        }
        int currentPage = page == null || page <= 0 ? 1 : page;
        int size = pageSize == null || pageSize <= 0 ? 10 : Math.min(pageSize, 20);
        int offset = (currentPage - 1) * size;

        List<Map<String, Object>> summaryList = mapper.getLeaderMemberSummaryList(leaderId, keyword, offset, size);
        if (CollectionUtils.isEmpty(summaryList)) {
            return result;
        }
        // 当前页成员id集合(批量查询查看次数/最近查看)
        List<Long> memberIds = new ArrayList<>();
        for (Map<String, Object> item : summaryList) {
            memberIds.add(toLong(item.get("memberId")));
        }
        Map<Long, Integer> viewCountMap = viewLogService.getViewCountMap(leaderId, memberIds);
        Map<Long, Map<String, Object>> lastViewMap = viewLogService.getLastViewMap(leaderId, memberIds);

        for (Map<String, Object> item : summaryList) {
            Long memberId = toLong(item.get("memberId"));
            String mobile = toStr(item.get("mobile"));
            String nickname = toStr(item.get("nickname"));
            String avatar = toStr(item.get("avatar"));
            Integer orderCount = toInt(item.get("orderCount"));
            Integer totalPayFee = toInt(item.get("totalPayFee"));
            Integer lastOrderTime = toInt(item.get("lastTime"));
            String lastGroupName = toStr(item.get("lastGroupName"));
            Integer viewCount = viewCountMap.get(memberId) == null ? 0 : viewCountMap.get(memberId);

            // 最近一次动态: 对比最近一次"查看"与最近一次"跟团下单", 取时间更近的
            int lastViewTime = 0;
            Map<String, Object> lastViewRow = lastViewMap.get(memberId);
            if (lastViewRow != null) {
                lastViewTime = toInt(lastViewRow.get("viewTime"));
            }
            String lastActionDesc = "";
            int latestTime = lastOrderTime == null ? 0 : lastOrderTime;
            if (lastViewTime > latestTime) {
                String viewGroupName = toStr(lastViewRow.get("groupName"));
                lastActionDesc = StringUtils.isEmpty(viewGroupName) ? "查看了团购页面" : "查看了" + viewGroupName + "团";
                latestTime = lastViewTime;
            } else if (latestTime > 0) {
                lastActionDesc = StringUtils.isEmpty(lastGroupName) ? "跟团下单" : "跟团下单 " + lastGroupName;
            }

            result.add(new LeaderMemberListResponse(
                    memberId,
                    hideMobile(mobile),
                    nickname,
                    avatar,
                    TimeUtils.getRelativeTime(latestTime),
                    lastActionDesc,
                    MoneyUtil.centToYuan(totalPayFee),
                    orderCount == null ? 0 : orderCount,
                    viewCount
            ));
        }
        return result;
    }

    /**
     * 团长端-团员详情（含统计与动态）
     */
    @Override
    public LeaderMemberDetailResponse getLeaderMemberDetail(Long leaderId, Long memberId) {
        if (leaderId == null || leaderId <= 0 || memberId == null || memberId <= 0) {
            return new LeaderMemberDetailResponse();
        }
        List<GbOrderInfo> orders = mapper.getLeaderMemberOrderList(leaderId, memberId);
        // 查看记录(埋点)最近50条
        List<GbGroupViewLog> views = viewLogService.getRecentViewList(leaderId, memberId);
        if (CollectionUtils.isEmpty(orders) && CollectionUtils.isEmpty(views)) {
            return new LeaderMemberDetailResponse(memberId, "", "", "", 0.00, 0.00, 0, 0, new ArrayList<>());
        }

        int orderCount = CollectionUtils.isEmpty(orders) ? 0 : orders.size();
        int totalPayFee = CollectionUtils.isEmpty(orders) ? 0
                : orders.stream().mapToInt(o -> o.getPayFee() == null ? 0 : o.getPayFee()).sum();
        int totalRefundFee = CollectionUtils.isEmpty(orders) ? 0
                : orders.stream().mapToInt(o -> o.getRefundFee() == null ? 0 : o.getRefundFee()).sum();
        // 查看次数(不受动态截断影响, 全量统计)
        Integer viewCount = viewLogService.getViewCount(leaderId, memberId);

        // 生成动态: 跟团下单 + 查看团购, 按时间从新到旧合并
        List<DynamicEntry> entries = new ArrayList<>();
        if (!CollectionUtils.isEmpty(orders)) {
            for (GbOrderInfo order : orders) {
                Integer addTime = order.getAddTime();
                if (addTime == null || addTime <= 0) {
                    continue;
                }
                String groupName = StringUtils.isEmpty(order.getGroupName()) ? "" : order.getGroupName();
                entries.add(new DynamicEntry(addTime, "order", "跟团下单 " + groupName));
            }
        }
        if (!CollectionUtils.isEmpty(views)) {
            for (GbGroupViewLog view : views) {
                Integer viewTime = view.getViewTime();
                if (viewTime == null || viewTime <= 0) {
                    continue;
                }
                String groupName = StringUtils.isEmpty(view.getGroupName()) ? "" : view.getGroupName();
                String content = StringUtils.isEmpty(groupName) ? "查看了团购页面" : "查看了" + groupName + "团";
                entries.add(new DynamicEntry(viewTime, "view", content));
            }
        }
        if (entries.size() > DETAIL_DYNAMIC_LIMIT) {
            entries = new ArrayList<>(entries.subList(0, DETAIL_DYNAMIC_LIMIT));
        }
        List<MemberDynamicGroup> dynamicList = buildDynamicGroups(entries);

        // 用户信息: 优先最近一笔订单冗余, 其次最近一条查看记录冗余
        String mobile = "";
        String nickname = "";
        String avatar = "";
        if (!CollectionUtils.isEmpty(orders)) {
            GbOrderInfo latest = orders.get(0);
            mobile = latest.getMobile();
            nickname = latest.getNickname();
            avatar = latest.getAvatar();
        } else if (!CollectionUtils.isEmpty(views)) {
            GbGroupViewLog latestView = views.get(0);
            mobile = latestView.getMobile();
            nickname = latestView.getNickname();
            avatar = latestView.getAvatar();
        }
        return new LeaderMemberDetailResponse(
                memberId,
                hideMobile(mobile),
                nickname,
                avatar,
                MoneyUtil.centToYuan(totalPayFee),
                MoneyUtil.centToYuan(totalRefundFee),
                orderCount,
                viewCount,
                dynamicList
        );
    }

    // 详情动态最多展示条数
    private static final int DETAIL_DYNAMIC_LIMIT = 100;

    /**
     * 动态条目按时间倒序后按天分组
     */
    private List<MemberDynamicGroup> buildDynamicGroups(List<DynamicEntry> entries) {
        Map<String, MemberDynamicGroup> groupMap = new LinkedHashMap<>();
        SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm");
        entries.sort((a, b) -> Integer.compare(b.timestamp, a.timestamp));
        for (DynamicEntry entry : entries) {
            if (entry.timestamp <= 0) {
                continue;
            }
            String dateKey = formatDynamicDateKey(entry.timestamp);
            String dateLabel = formatDynamicDateLabel(entry.timestamp);
            MemberDynamicGroup group = groupMap.computeIfAbsent(dateKey, k -> new MemberDynamicGroup(dateLabel, new ArrayList<>()));
            String timeLabel = timeFormat.format(new Date(entry.timestamp * 1000L));
            group.getItems().add(new MemberDynamicItem(timeLabel, entry.action, entry.content));
        }
        return new ArrayList<>(groupMap.values());
    }

    @Override
    public List<GbOrderInfo> getAllByLeaderIdAndPointId(Long leaderId, Long groupId, Long pointId) {
        // 团长首页 head 订单统计: 查询该团长的有效订单(排除已取消),
        // pointId 有值时按提货点过滤
        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbOrderInfo::getLeaderId, leaderId);
        if (groupId != null && groupId > 0) {
            queryWrapper.eq(GbOrderInfo::getGroupId, groupId);
        }
        queryWrapper.ne(GbOrderInfo::getStatus, OrderStatusEnum.CANCELED.getCode());
        if (pointId != null && pointId > 0) {
            queryWrapper.eq(GbOrderInfo::getPointId, pointId);
        }
        queryWrapper.orderByDesc(GbOrderInfo::getId);
        List<GbOrderInfo> orderList = mapper.selectList(queryWrapper);
        return orderList == null ? new ArrayList<>() : orderList;
    }

    /**
     * 用户端-申请退款/退货前查询订单与可申请商品(快照)
     * 退款类型标识 refundFlag: 1=退款(仅退款, 商品未收货--仅退一次，数量待收货总数) 2=退货退款(商品已收货后退回)
     * - 退款(1): 只返回商品中"待收货"(购买数量-收货数量>0)的商品行
     * - 退货退款(2): 只返回商品中"已收货"(收货数量>0)的商品行
     * 订单不存在/不属于该用户/没有符合退款类型的商品时返回 null
     */
    @Override
    public RefundOrderInfoResponse getApplyRefundOrderInfo(Long memberId, String orderNo, Integer refundFlag) {
        if (memberId == null || memberId <= 0 || StringUtils.isEmpty(orderNo)) {
            return null;
        }
        // 1. 校验订单归属(用户id+订单号, 与申请退款接口同口径)
        GbOrderInfo orderInfo = getMiniOrderInfo(memberId, orderNo);
        if (ObjectUtils.isEmpty(orderInfo)) {
            return null;
        }
        // 2. 查询该订单的商品明细
        List<GbOrderGoodsInfo> goodsList = orderInfo.getGoodsInfoList();
        if (CollectionUtils.isEmpty(goodsList)) {
            return null;
        }
        // 3. 按退款类型过滤商品并计算每件商品的可退数量
        //    商品行口径: goods_num=购买数量, receipt_num=收货数量(已核销/确认收货),
        //    refund_num=退款数量(退待收货部分, 申请累计), refund_goods_num=退货退款数量(退已收货部分, 申请累计)
        //    退款(1): 可退"待收货(尚未收货)"部分 = 购买数量 - 收货数量 - 已申请退款数量
        //    退货退款(2): 可退"已收货"部分 = 收货数量 - 已申请退货退款数量
        int isReturnGoods = Optional.ofNullable(refundFlag).orElse(0).intValue();
        List<RefundOrderGoodsResponse> refundGoods = new ArrayList<>();
        for (GbOrderGoodsInfo goods : goodsList) {
            // 总购买数
            int goodsNum = goods.getGoodsNum() == null ? 0 : goods.getGoodsNum();
            //已收货数
            int receiptNum = goods.getReceiptNum() == null ? 0 : goods.getReceiptNum();
            //退货退款数（退已收货数）
            int refundedGoodNum = goods.getRefundGoodsNum() == null ? 0 : goods.getRefundGoodsNum().intValue();
            //退款数
            int refundedNum = goods.getRefundNum() == null ? 0 : goods.getRefundNum().intValue();
            int canRefundNum = 0;
            if (isReturnGoods == 2) {
                // 退货退款: 只查询"已经收货"的商品(收货数量>0), 已收货但未退部分可退
                if (receiptNum - refundedGoodNum > 0) {
                    canRefundNum = receiptNum - refundedGoodNum;
                }
            }
            if (isReturnGoods == 1) {
                // 退款: 只查询"待收货(尚未收货)"的商品(收货数量<购买数量), 待收货未退部分可退
                int m = goodsNum - receiptNum - refundedNum;
                if (m > 0) {
                    canRefundNum = m;
                }
            }
            // 该部分已退完(可退数量<=0)的商品不参与本次申请
            if (canRefundNum <= 0) {
                continue;
            }
            refundGoods.add(new RefundOrderGoodsResponse(goods, canRefundNum));
        }
        if (refundGoods.isEmpty()) {
            return null;
        }
        // 4. 组装响应: 订单信息 + 可退款商品列表(含各商品可退数量)
        RefundOrderInfoResponse data = new RefundOrderInfoResponse(orderInfo);
        data.setRefundGoods(refundGoods);
        return data;
    }

    @Override
    public GbOrderInfo getApplyRefunOrderInfo(String orderNo) {


        LambdaQueryWrapper<GbOrderInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.in(GbOrderInfo::getStatus, Arrays.asList(4, 5));
        queryWrapper.eq(GbOrderInfo::getOrderNo, orderNo);
        GbOrderInfo data = mapper.selectOne(queryWrapper);
        if (ObjectUtils.isEmpty(data)) {
            return null;
        }
        LambdaQueryWrapper<GbOrderGoodsInfo> queryWrapper2 = Wrappers.lambdaQuery();
        queryWrapper2.eq(GbOrderGoodsInfo::getOrderNo, orderNo);
        queryWrapper2.orderByAsc(GbOrderGoodsInfo::getId);
        List<GbOrderGoodsInfo> goodsList = goodsMapper.selectList(queryWrapper2);

        if (!CollectionUtils.isEmpty(goodsList)) {
            data.setGoodsInfoList(goodsList);
        }


        return data;
    }

    /**
     * 团员动态条目
     */
    private static class DynamicEntry {
        private final int timestamp;
        private final String action;
        private final String content;

        DynamicEntry(int timestamp, String action, String content) {
            this.timestamp = timestamp;
            this.action = action;
            this.content = content;
        }
    }

    // ======================= 团长端-对账单相关接口 =======================

    // 对账单统计维度: 1=按商品
    private static final int BILL_TYPE_GOODS = 1;
    // 对账单统计维度: 2=按订单
    private static final int BILL_TYPE_ORDER = 2;

    /**
     * 团长端-对账单: 按选择的时间范围统计"有效订单数/订单总金额/退款总金额",
     * 并按统计维度(1=按商品, 2=按订单)返回明细分页列表;
     * 口径: 有效订单=已支付(pay_time>0)且未取消(status<>6), 按下单时间(add_time)归集;
     * 未选择时间范围(开始/结束日期未成对传入)时不执行查询, 直接返回空账单
     */
    @Override
    public LeaderBillListResponse getLeaderBillList(Long leaderId, LeaderBillListRequest request) {

        // 统计维度: 默认按订单, 非法值兜底为按订单
        int type = request == null || request.getType() == null ? BILL_TYPE_ORDER : request.getType().intValue();
        if (type != BILL_TYPE_GOODS && type != BILL_TYPE_ORDER) {
            type = BILL_TYPE_ORDER;
        }
        // 分页参数矫正
        int page = request == null || request.getPage() == null || request.getPage() <= 0 ? 1 : request.getPage();
        int pageSize = request == null || request.getPageSize() == null || request.getPageSize() <= 0
                ? 10 : Math.min(request.getPageSize(), 20);

        // 返回结构, 统计值默认为0
        LeaderBillListResponse response = new LeaderBillListResponse();
        response.setType(type);
        response.setPage(page);
        response.setPageSize(pageSize);
        response.setOrderTotal(0);
        response.setAmountTotal(0.00);
        response.setRefundAmountTotal(0.00);
        response.setTotal(0);

        // 团长id非法时不查询
        if (leaderId == null || leaderId <= 0) {
            return response;
        }

        // 时间范围: 开始/结束日期需成对传入, 不输入时间则不查询
        String startDate = request == null ? null : request.getStartDate();
        String endDate = request == null ? null : request.getEndDate();
        if (StringUtils.isEmpty(startDate) || StringUtils.isEmpty(endDate)) {
            log.info("[团长端-对账单]未选择时间范围, 不执行查询, leaderId:{}", leaderId);
            return response;
        }
        // 日期转秒级时间戳: 开始日期取当天00:00:00, 结束日期取当天23:59:59
        int startTime = TimeUtils.toFormatTimeStamp(startDate + "00:00:00");
        int endTime = TimeUtils.toFormatTimeStamp(endDate + "23:59:59");
        if (startTime <= 0 || endTime <= 0 || startTime > endTime) {
            log.warn("[团长端-对账单]时间范围不合法, 不执行查询, leaderId:{}, startDate:{}, endDate:{}", leaderId, startDate, endDate);
            return response;
        }

        // 顶部统计: 有效订单数 / 订单总金额 / 退款总金额(金额单位: 分 -> 元)
        Map<String, Object> totalMap = mapper.getLeaderBillTotal(leaderId, startTime, endTime);
        if (totalMap != null && !totalMap.isEmpty()) {
            response.setOrderTotal(toInt(totalMap.get("orderTotal")));
            response.setAmountTotal(MoneyUtil.centToYuan(toInt(totalMap.get("amountTotal"))));
            response.setRefundAmountTotal(MoneyUtil.centToYuan(toInt(totalMap.get("refundAmountTotal"))));
        }

        // 明细分页列表: 按商品 或 按订单
        int offset = (page - 1) * pageSize;
        if (type == BILL_TYPE_GOODS) {
            response.setTotal(toInt(mapper.getLeaderBillGoodsCount(leaderId, startTime, endTime)));
            response.setList(this.getLeaderBillGoodsItemList(leaderId, startTime, endTime, offset, pageSize));
        } else {
            // 按订单: 明细总条数即有效订单数
            response.setTotal(response.getOrderTotal());
            response.setList(this.getLeaderBillOrderItemList(leaderId, startTime, endTime, offset, pageSize));
        }
        return response;
    }

    // 对账单-按商品维度明细分页列表(商品名称/订单金额/退款金额, 金额单位: 元)
    private List<LeaderBillItemResponse> getLeaderBillGoodsItemList(Long leaderId, int startTime, int endTime, int offset, int limit) {

        List<LeaderBillItemResponse> data = new ArrayList<>();
        List<Map<String, Object>> results = mapper.getLeaderBillGoodsPageList(leaderId, startTime, endTime, offset, limit);
        if (CollectionUtils.isEmpty(results)) {
            return data;
        }
        for (Map<String, Object> item : results) {
            LeaderBillItemResponse billItem = new LeaderBillItemResponse();
            billItem.setGoodsId(toLong(item.get("goodsId")));
            billItem.setGoodsName(toStr(item.get("goodsName")));
            billItem.setAmount(roundYuan(item.get("amountTotal")));
            billItem.setRefundAmount(roundYuan(item.get("refundAmountTotal")));
            data.add(billItem);
        }
        return data;
    }

    // 对账单-按订单维度明细分页列表(订单号/订单金额/退款金额, 金额单位: 分 -> 元)
    private List<LeaderBillItemResponse> getLeaderBillOrderItemList(Long leaderId, int startTime, int endTime, int offset, int limit) {

        List<LeaderBillItemResponse> data = new ArrayList<>();
        List<Map<String, Object>> results = mapper.getLeaderBillOrderPageList(leaderId, startTime, endTime, offset, limit);
        if (CollectionUtils.isEmpty(results)) {
            return data;
        }
        for (Map<String, Object> item : results) {
            LeaderBillItemResponse billItem = new LeaderBillItemResponse();
            billItem.setOrderNo(toStr(item.get("orderNo")));
            billItem.setAmount(MoneyUtil.centToYuan(toInt(item.get("amountTotal"))));
            billItem.setRefundAmount(MoneyUtil.centToYuan(toInt(item.get("refundAmountTotal"))));
            data.add(billItem);
        }
        return data;
    }

    // 元金额保留2位小数(四舍五入), 避免浮点误差
    private Double roundYuan(Object value) {
        if (ObjectUtils.isEmpty(value)) {
            return 0.00;
        }
        try {
            return new BigDecimal(value.toString()).setScale(2, RoundingMode.HALF_UP).doubleValue();
        } catch (NumberFormatException e) {
            return 0.00;
        }
    }

    private Long toLong(Object obj) {
        if (obj == null) {
            return 0L;
        }
        if (obj instanceof Number) {
            return ((Number) obj).longValue();
        }
        try {
            return Long.valueOf(obj.toString());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private Integer toInt(Object obj) {
        if (obj == null) {
            return 0;
        }
        if (obj instanceof Number) {
            return ((Number) obj).intValue();
        }
        try {
            return Integer.valueOf(obj.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private String toStr(Object obj) {
        return obj == null ? "" : obj.toString();
    }

    private String formatDynamicDateKey(int timestamp) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(timestamp * 1000L);
        return String.format("%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    private String formatDynamicDateLabel(int timestamp) {
        Calendar now = Calendar.getInstance();
        Calendar target = Calendar.getInstance();
        target.setTimeInMillis(timestamp * 1000L);

        if (isSameDay(now, target)) {
            return "今天";
        }
        now.add(Calendar.DAY_OF_YEAR, -1);
        if (isSameDay(now, target)) {
            return "昨天";
        }
        if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR)) {
            return String.format("%02d-%02d", target.get(Calendar.MONTH) + 1, target.get(Calendar.DAY_OF_MONTH));
        }
        return String.format("%04d-%02d-%02d", target.get(Calendar.YEAR), target.get(Calendar.MONTH) + 1, target.get(Calendar.DAY_OF_MONTH));
    }

    private boolean isSameDay(Calendar c1, Calendar c2) {
        return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR)
                && c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR);
    }
}
