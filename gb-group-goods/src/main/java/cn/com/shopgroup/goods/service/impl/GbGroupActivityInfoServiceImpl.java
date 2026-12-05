package cn.com.shopgroup.goods.service.impl;

import cn.com.shopgroup.common.utils.TimeUtils;
import cn.com.shopgroup.goods.http.response.group.GroupActGoodsResponse;
import cn.com.shopgroup.goods.mapper.GbGroupActivityGoodsMapper;
import cn.com.shopgroup.goods.mapper.GbGroupActivityInfoMapper;
import cn.com.shopgroup.goods.model.GbGoodsInfo;
import cn.com.shopgroup.goods.model.GbGroupActivityGoods;
import cn.com.shopgroup.goods.model.GbGroupActivityInfo;
import cn.com.shopgroup.goods.model.GroupGoodsOrderNum;
import cn.com.shopgroup.goods.service.GbGoodsInfoService;
import cn.com.shopgroup.goods.service.GbGroupActivityInfoService;
import cn.com.shopgroup.user.model.GbOrgPointInfo;
import cn.com.shopgroup.user.service.GbOrgMessageInfoService;
import cn.com.shopgroup.user.service.GbOrgPointInfoService;
import com.alibaba.csp.sentinel.util.StringUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class GbGroupActivityInfoServiceImpl implements GbGroupActivityInfoService {

    @Resource
    private GbGroupActivityInfoMapper mapper;

    @Resource
    private GbGroupActivityGoodsMapper goodsMapper;

    @Resource
    private GbGoodsInfoService goodsInfoService;

    @Resource
    private GbOrgMessageInfoService messageService;

    @Resource
    private GbOrgPointInfoService pointService;


    public List<GbGroupActivityInfo> getAdminGroupList(int page, int pageSize) {

        LambdaQueryWrapper<GbGroupActivityInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.orderByDesc(GbGroupActivityInfo::getGroupId).orderByAsc(GbGroupActivityInfo::getIsClose);
        queryWrapper.last("limit " + (page - 1) * pageSize + "," + pageSize);
        List<GbGroupActivityInfo> result = mapper.selectList(queryWrapper);
        // 虚拟订单数统一改用商品级口径(活动下在线商品 virtual_order 之和)
        fillVirtualOrderFromGoods(result);
        return result == null ? new ArrayList<>() : result;
    }


    public Long getAdminGroupCount() {

        LambdaQueryWrapper<GbGroupActivityInfo> queryWrapper = Wrappers.lambdaQuery();
        return mapper.selectCount(queryWrapper);
    }


    public GbGroupActivityInfo getGroupInfo(Long groupId) {

        GbGroupActivityInfo info = mapper.selectById(groupId);
        // 海报/团长端活动详情里展示的虚拟订单数改用商品级口径
        fillVirtualOrderFromGoods(info);
        return info;
    }


    public List<GbGoodsInfo> getGroupGoodsList(Long groupId) {

        return goodsMapper.getGroupGoodsList(groupId);
    }


    public List<GbGroupActivityGoods> getGroupActivityGoodsList(Long groupId) {

        LambdaQueryWrapper<GbGroupActivityGoods> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbGroupActivityGoods::getGroupId, groupId);
        queryWrapper.orderByAsc(GbGroupActivityGoods::getGoodsId);
        List<GbGroupActivityGoods> results = goodsMapper.selectList(queryWrapper);
        return results == null ? new ArrayList<>() : results;
    }


    // 团购的在线商品列表(is_close=0): 已关闭商品不展示, 保留团购商品表冗余字段(团购价/市场价/商品名/主图)
    @Override
    public List<GbGroupActivityGoods> getGroupActivityOnlineGoodsList(Long groupId) {

        List<GbGroupActivityGoods> results = goodsMapper.getGroupActivityGoodsListOnline(groupId);
        return results == null ? new ArrayList<>() : results;
    }


    @Override
    public Map<Long, List<GroupActGoodsResponse>> getGroupGoodsResponseMap(List<Long> groupIds, boolean onlineGoodsOnly) {

        Map<Long, List<GroupActGoodsResponse>> result = new HashMap<>();
        if (groupIds == null || groupIds.isEmpty()) {
            return result;
        }
        // 1. 批量查询团购商品表(商品名称/主图/团购价/市场价均为冗余字段, 一次查完多个团购)
        LambdaQueryWrapper<GbGroupActivityGoods> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.in(GbGroupActivityGoods::getGroupId, groupIds);
        queryWrapper.orderByAsc(GbGroupActivityGoods::getGoodsId);
        List<GbGroupActivityGoods> activityGoodsList = goodsMapper.selectList(queryWrapper);
        if (activityGoodsList == null || activityGoodsList.isEmpty()) {
            return result;
        }
        // 2. 批量查询商品表, 补充库存/单位
        //    C端(onlineGoodsOnly=true)仅查在线商品; 团长端查全部状态商品(含已下线)
        Set<Long> goodsIdSet = new HashSet<>();
        for (GbGroupActivityGoods item : activityGoodsList) {
            if (item.getGoodsId() != null) {
                goodsIdSet.add(item.getGoodsId());
            }
        }
        Map<Long, GbGoodsInfo> goodsInfoMap = new HashMap<>();
        List<GbGoodsInfo> goodsInfoList = onlineGoodsOnly
                ? goodsInfoService.getGoodsInfoList(new ArrayList<>(goodsIdSet))
                : goodsInfoService.getGoodsInfoListWithAllStatus(new ArrayList<>(goodsIdSet));
        if (goodsInfoList != null) {
            for (GbGoodsInfo item : goodsInfoList) {
                goodsInfoMap.put(item.getGoodsId(), item);
            }
        }
        // 3. 按团购id分组组装返回
        //    C端(onlineGoodsOnly=true)时, 以下商品不展示:
        //    a) 团购内已下架(团购商品行 is_close=1); b) 已下线/已删除的商品(商品表查不到)
        for (GbGroupActivityGoods item : activityGoodsList) {
            // 团购活动内已下架: 团长在团购详情内下架的商品, C端不展示(重新上架后恢复展示)
            if (onlineGoodsOnly && item.getIsClose() != null && item.getIsClose().intValue() != 0) {
                continue;
            }
            GbGoodsInfo goodsInfo = goodsInfoMap.get(item.getGoodsId());
            if (onlineGoodsOnly && (goodsInfo == null || goodsInfo.getIsClose() == null
                    || goodsInfo.getIsClose().intValue() != 0)) {
                continue;
            }
            List<GroupActGoodsResponse> goodsList = result.get(item.getGroupId());
            if (goodsList == null) {
                goodsList = new ArrayList<>();
                result.put(item.getGroupId(), goodsList);
            }
            goodsList.add(new GroupActGoodsResponse(item, goodsInfo));
        }
        return result;
    }


    // 查询商品参与的所有团购活动id(不过滤活动/商品状态)
    @Override
    public List<Long> getGroupIdsByGoodsId(Long goodsId) {
        if (goodsId == null || goodsId <= 0) {
            return new ArrayList<>();
        }
        LambdaQueryWrapper<GbGroupActivityGoods> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.select(GbGroupActivityGoods::getGroupId);
        queryWrapper.eq(GbGroupActivityGoods::getGoodsId, goodsId);
        List<GbGroupActivityGoods> list = goodsMapper.selectList(queryWrapper);
        List<Long> groupIds = new ArrayList<>();
        if (list != null) {
            for (GbGroupActivityGoods item : list) {
                if (item.getGroupId() != null && !groupIds.contains(item.getGroupId())) {
                    groupIds.add(item.getGroupId());
                }
            }
        }
        return groupIds;
    }

    @Override
    public GbGroupActivityGoods getGroupActivityOnlineGoods(Long groupId, Long goodsId) {
        return goodsMapper.getGroupActivityOnlineGoods(groupId,goodsId);
    }

    @Override
    public GbGroupActivityGoods getGroupActivityGoods(Long groupId, Long goodsId) {
        if (groupId == null || goodsId == null) {
            return null;
        }
        return goodsMapper.getGroupActivityGoods(groupId, goodsId);
    }

    @Override
    public int closeLeaderActivityGoodsInfo(Long leaderId, Long groupId, Long goodsId, int status) {
        return goodsMapper.closeLeaderActivityGoodsInfo(leaderId,groupId,goodsId,status);
    }

    @Override
    public Map<Long, Integer> getGroupGoodsGroupNum(Long groupId) {
        Map<Long, Integer> result = new HashMap<>();
        if (groupId == null || groupId <= 0) {
            return result;
        }
        List<Long> groupIds = new ArrayList<>();
        groupIds.add(groupId);
        // 1. 在线商品虚拟订单数(同时作为结果全集: C 端商品列表只展示在线商品)
        //    商品级虚拟订单数已随商品表查出, 此处单独聚合避免依赖 30 天商品列表缓存
        List<GroupGoodsOrderNum> virtualList = goodsMapper.listGroupGoodsVirtualOrder(groupIds);
        if (virtualList != null) {
            for (GroupGoodsOrderNum item : virtualList) {
                if (item.getGoodsId() == null) {
                    continue;
                }
                result.put(item.getGoodsId(), numToInt(item.getVirtualOrder()));
            }
        }
        // 2. 真实订单数累加(按订单号去重, 有效订单口径见 Mapper 注释)
        //    历史订单里可能含活动内已下架的商品, 这些商品 C 端不展示, 不在结果全集内直接跳过
        List<GroupGoodsOrderNum> realList = goodsMapper.listGroupGoodsRealOrderNum(groupIds);
        if (realList != null) {
            for (GroupGoodsOrderNum item : realList) {
                if (item.getGoodsId() == null || !result.containsKey(item.getGoodsId())) {
                    continue;
                }
                result.merge(item.getGoodsId(), numToInt(item.getRealOrderNum()), Integer::sum);
            }
        }
        return result;
    }

    @Override
    public Map<Long, Integer> getGroupVirtualOrderMap(List<Long> groupIds) {
        Map<Long, Integer> result = new HashMap<>();
        if (groupIds == null || groupIds.isEmpty()) {
            return result;
        }
        // 无在线商品的活动也要有 0 值, 避免调用方拿到 null
        for (Long groupId : groupIds) {
            if (groupId != null) {
                result.put(groupId, 0);
            }
        }
        List<GroupGoodsOrderNum> list = goodsMapper.listGroupGoodsVirtualOrder(groupIds);
        if (list != null) {
            for (GroupGoodsOrderNum item : list) {
                if (item.getGroupId() == null) {
                    continue;
                }
                result.merge(item.getGroupId(), numToInt(item.getVirtualOrder()), Integer::sum);
            }
        }
        return result;
    }

    @Override
    public Integer getGroupVirtualOrder(Long groupId) {
        if (groupId == null || groupId <= 0) {
            return 0;
        }
        List<Long> groupIds = new ArrayList<>();
        groupIds.add(groupId);
        return getGroupVirtualOrderMap(groupIds).getOrDefault(groupId, 0);
    }

    // SQL 聚合值统一按 Number 取值, 兼容不同 JDBC 驱动返回的 Integer/Long/BigDecimal
    private int numToInt(Number value) {
        return value == null ? 0 : value.intValue();
    }

    /**
     * 把活动实体的虚拟订单数覆盖为"商品级"口径: 活动下在线商品 gb_goods_info.virtual_order 之和。
     *
     * <p>虚拟订单数原先配置在团购活动表(gb_group_activity_info.virtual_order), 现统一配置在商品表。
     * 活动表字段仅保留兼容, 不再作为数据源; 首页活动列表/详情/跟团人次/海报/团长端VO
     * 全部通过本方法拿到商品级汇总值, 无需逐个改造调用点。
     */
    private void fillVirtualOrderFromGoods(List<GbGroupActivityInfo> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        List<Long> groupIds = new ArrayList<>();
        for (GbGroupActivityInfo item : list) {
            if (item != null && item.getGroupId() != null) {
                groupIds.add(item.getGroupId());
            }
        }
        if (groupIds.isEmpty()) {
            return;
        }
        Map<Long, Integer> virtualMap = getGroupVirtualOrderMap(groupIds);
        for (GbGroupActivityInfo item : list) {
            if (item != null) {
                item.setVirtualOrder(virtualMap.getOrDefault(item.getGroupId(), 0));
            }
        }
    }

    private void fillVirtualOrderFromGoods(GbGroupActivityInfo item) {
        if (item != null) {
            item.setVirtualOrder(getGroupVirtualOrder(item.getGroupId()));
        }
    }


    public List<GbGroupActivityInfo> getMiniGroupActivityList(Long leaderId, Long catId, int page, int pageSize) {

        LambdaQueryWrapper<GbGroupActivityInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.select(
                GbGroupActivityInfo::getGroupId,
                GbGroupActivityInfo::getLeaderId,
                GbGroupActivityInfo::getGroupName,
                GbGroupActivityInfo::getGroupImg,
                GbGroupActivityInfo::getGroupImg2,
                GbGroupActivityInfo::getGroupImg3,
                GbGroupActivityInfo::getGroupPrice,
                GbGroupActivityInfo::getGroupPrice2,
                GbGroupActivityInfo::getMarketPrice,
                //GbGroupActivityInfo::getGoodsId,
                GbGroupActivityInfo::getOrderTotal,
                GbGroupActivityInfo::getVirtualOrder);
        if (leaderId > 0) queryWrapper.eq(GbGroupActivityInfo::getLeaderId, leaderId);
        if (catId > 0) queryWrapper.eq(GbGroupActivityInfo::getCatId, catId);
        queryWrapper.eq(GbGroupActivityInfo::getIsClose, 0); // 未关闭
        queryWrapper.eq(GbGroupActivityInfo::getIsCheck, 1); // 已审核
        queryWrapper.orderByDesc(GbGroupActivityInfo::getGroupId);
        queryWrapper.last("limit " + (page - 1) * pageSize + "," + pageSize);
        List<GbGroupActivityInfo> result = mapper.selectList(queryWrapper);
        // 虚拟订单数统一改用商品级口径(活动下在线商品 virtual_order 之和)
        fillVirtualOrderFromGoods(result);
        return result == null ? new ArrayList<>() : result;
    }


    public Long getMiniGroupActivityCount(Long leaderId, Long catId) {

        LambdaQueryWrapper<GbGroupActivityInfo> queryWrapper = Wrappers.lambdaQuery();
        if (leaderId > 0) queryWrapper.eq(GbGroupActivityInfo::getLeaderId, leaderId);
        if (catId > 0) queryWrapper.eq(GbGroupActivityInfo::getCatId, catId);
        queryWrapper.eq(GbGroupActivityInfo::getIsClose, 0);
        queryWrapper.eq(GbGroupActivityInfo::getIsCheck, 1);
        return mapper.selectCount(queryWrapper);
    }


    public GbGroupActivityInfo getMiniGroupActivityInfo(Long groupId) {

        LambdaQueryWrapper<GbGroupActivityInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.select(
                GbGroupActivityInfo::getGroupId,
                GbGroupActivityInfo::getLeaderId,
                GbGroupActivityInfo::getGroupName,
                GbGroupActivityInfo::getGroupImg,
                GbGroupActivityInfo::getGroupImg2,
                GbGroupActivityInfo::getGroupImg3,
                GbGroupActivityInfo::getGroupPrice,
                GbGroupActivityInfo::getGroupPrice2,
                GbGroupActivityInfo::getMarketPrice,
                GbGroupActivityInfo::getGroupInfo,
                //GbGroupActivityInfo::getGoodsId,
                //GbGroupActivityInfo::getGoodsType,
                GbGroupActivityInfo::getPickupStyle,
                GbGroupActivityInfo::getOrderTotal,
                GbGroupActivityInfo::getVirtualOrder,
                GbGroupActivityInfo::getIsClose);
        //queryWrapper.eq(GbGroupActivityInfo::getIsClose, 0);
        queryWrapper.eq(GbGroupActivityInfo::getIsCheck, 1);
        queryWrapper.eq(GbGroupActivityInfo::getGroupId, groupId);
        queryWrapper.last("limit 0,1");
        GbGroupActivityInfo info = mapper.selectOne(queryWrapper);
        // C端团购详情/跟团人次基数使用的虚拟订单数改用商品级口径
        fillVirtualOrderFromGoods(info);
        return info;
    }


    public Boolean addGroupOrderNumber(Long groupId) {

        LambdaUpdateWrapper<GbGroupActivityInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.setSql("order_total = order_total + {0}", 1);
        updateWrapper.eq(GbGroupActivityInfo::getGroupId, groupId);
        int flag = mapper.update(updateWrapper);
        return flag > 0 ? true : false;
    }


    @Override
    public Boolean decreaseGroupOrderNumber(Long groupId) {
        // 仅当 order_total > 0 时才回退, 避免出现负数(限领减上防写库逻辑错乱)
        LambdaUpdateWrapper<GbGroupActivityInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.setSql("order_total = order_total - {0}", 1);
        updateWrapper.gt(GbGroupActivityInfo::getOrderTotal, 0);
        updateWrapper.eq(GbGroupActivityInfo::getGroupId, groupId);
        int flag = mapper.update(updateWrapper);
        return flag > 0 ? true : false;
    }


    public List<GbGroupActivityInfo> getMiniLeaderGroupList(int flag, Long leaderId, Long catId, String activityName, int status, int page, int pageSize) {
        //(1、团长团查询 2 用户端查询)
        LambdaQueryWrapper<GbGroupActivityInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbGroupActivityInfo::getLeaderId, leaderId);
        Integer nowTime = TimeUtils.getTimeStamp();
        if (flag == 2) {
            queryWrapper.le(GbGroupActivityInfo::getStartTime, nowTime).ge(GbGroupActivityInfo::getEndTime, nowTime);
            queryWrapper.eq(GbGroupActivityInfo::getIsClose, (byte) 0);
        } else {
            //status 状态：0 全部  1 活动中 2 未开始 3 已结束 \\ 开团时间 start_time / end_time
            if (status == 1) {
                queryWrapper.le(GbGroupActivityInfo::getStartTime, nowTime).ge(GbGroupActivityInfo::getEndTime, nowTime);
                queryWrapper.eq(GbGroupActivityInfo::getIsClose, (byte) 0);
            }
            if (status == 2) {
                queryWrapper.ge(GbGroupActivityInfo::getStartTime, nowTime);
            }
            if (status == 3) {
                // 已结束: 结束时间已过 或 已被下线关闭; 用 nested 加括号,
                // 否则 OR 会脱离 leader_id 条件(AND 优先级高于 OR), 查出其他团长的数据
                queryWrapper.nested(w -> w.le(GbGroupActivityInfo::getEndTime, nowTime)
                        .or()
                        .eq(GbGroupActivityInfo::getIsClose, (byte) 1));
            }
        }
        if (StringUtil.isNotEmpty(activityName)) {
            // 团购名称模糊搜索
            queryWrapper.like(GbGroupActivityInfo::getGroupName, activityName);
        }
        int cid = Optional.ofNullable(catId).orElse(0L).intValue();
        if (cid != 0) {
            queryWrapper.eq(GbGroupActivityInfo::getCatId, catId);
        }
        queryWrapper.orderByAsc(GbGroupActivityInfo::getIsClose).orderByDesc(GbGroupActivityInfo::getGroupId);
        queryWrapper.last("limit " + (page - 1) * pageSize + "," + pageSize);
        List<GbGroupActivityInfo> result = mapper.selectList(queryWrapper);
        // 虚拟订单数统一改用商品级口径(活动下在线商品 virtual_order 之和)
        fillVirtualOrderFromGoods(result);
        return result == null ? new ArrayList<>() : result;
    }


    public Long getMiniLeaderGroupCount(Long leaderId, Long catId, String activityName, int status) {
        // 筛选条件与 getMiniLeaderGroupList 保持一致, 保证分页总页数正确
        LambdaQueryWrapper<GbGroupActivityInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbGroupActivityInfo::getLeaderId, leaderId);
        Integer nowTime = TimeUtils.getTimeStamp();
        if (status == 1) {
            queryWrapper.eq(GbGroupActivityInfo::getIsClose, (byte) 0);
            queryWrapper.le(GbGroupActivityInfo::getStartTime, nowTime).ge(GbGroupActivityInfo::getEndTime, nowTime);
        }
        if (status == 2) {
            queryWrapper.eq(GbGroupActivityInfo::getIsClose, (byte) 0);
            queryWrapper.ge(GbGroupActivityInfo::getStartTime, nowTime);
        }
        if (status == 3) {
            // 与 getMiniLeaderGroupList 的 status==3 条件保持一致(已结束 或 已下线), nested 加括号避免 OR 脱离 leader_id 条件
            queryWrapper.nested(w -> w.le(GbGroupActivityInfo::getEndTime, nowTime)
                    .or()
                    .eq(GbGroupActivityInfo::getIsClose, (byte) 1));
        }
        if (StringUtil.isNotEmpty(activityName)) {
            queryWrapper.like(GbGroupActivityInfo::getGroupName, activityName);
        }
        int cid = Optional.ofNullable(catId).orElse(0L).intValue();
        if (cid != 0) {
            queryWrapper.eq(GbGroupActivityInfo::getCatId, catId);
        }
        return mapper.selectCount(queryWrapper);
    }


    public Long addMiniLeaderGroupInfo(Long leaderId, GbGroupActivityInfo info) {

        GbGroupActivityInfo data = new GbGroupActivityInfo();
        data.setCatId(info.getCatId());
        data.setLeaderId(leaderId);
        data.setIsolationId(0);
        data.setPickupStyle(info.getPickupStyle());
        data.setGroupName(info.getGroupName());
        data.setGroupImg(info.getGroupImg());
        data.setGroupImg2(info.getGroupImg2());
        data.setGroupImg3(info.getGroupImg3());
        data.setGroupPrice(info.getGroupPrice());
        data.setGroupPrice2(info.getGroupPrice2());
        data.setMarketPrice(info.getMarketPrice());
        // 开团/结束时间以提交为准, 未传时默认 0
        data.setStartTime(Optional.ofNullable(info.getStartTime()).orElse(0));
        data.setEndTime(Optional.ofNullable(info.getEndTime()).orElse(0));
        data.setGroupInfo(info.getGroupInfo());
        data.setOrderTotal(0);
        // 活动表 virtual_order 仅保留兼容(历史字段), 虚拟订单数已改为商品级 gb_goods_info.virtual_order,
        // 新活动统一写0, 展示时按活动下商品 virtual_order 之和实时聚合
        data.setVirtualOrder(0);
        data.setIsClose(info.getIsClose());
        data.setSortOrder(65535);
        data.setStaffId(info.getStaffId());
        data.setStaffName(info.getStaffName());
        data.setIsCheck((byte) 1);
        data.setCheckRemark("");
        // 团购标签
        data.setTagId(info.getTagId() == null ? 0L : info.getTagId());
        data.setTagName(info.getTagName() == null ? "" : info.getTagName());
        // 自提点id,0未选择
        data.setPointId(info.getPointId() == null ? 0L : info.getPointId());
        data.setAddTime(TimeUtils.getTimeStamp());
        mapper.insert(data);
        Long groupId = data.getGroupId();
        if (info.getLists().size() > 0) {
            // 防御: 商品行按goods_id去重(重复保留最后一条=最新值), 避免团购商品表落重复行导致C端商品重复展示
            info.setLists(dedupActivityGoods(info.getLists()));
            for (GbGroupActivityGoods item : info.getLists()) {
                item.setGroupId(groupId);
            }
            if (info.getLists().size() > 0) {
                goodsMapper.insert(info.getLists());
            }
        }
        byte type = 2;
        String oper = "添加了";
        String content = info.getStaffName() + " " + oper + " " + info.getGroupName() + " 的团购活动。";
        if (data.getGroupId() > 0) messageService.addMiniLeaderMessageInfo(leaderId, info.getStaffId(), type, content);
        return data.getGroupId();
    }


    public Boolean editMiniLeaderGroupInfo(Long leaderId, GbGroupActivityInfo info) {
        LambdaUpdateWrapper<GbGroupActivityInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.set(GbGroupActivityInfo::getCatId, info.getCatId());
        updateWrapper.set(GbGroupActivityInfo::getGroupName, info.getGroupName());
        updateWrapper.set(GbGroupActivityInfo::getGroupImg, info.getGroupImg());
        updateWrapper.set(GbGroupActivityInfo::getGroupImg2, info.getGroupImg2());
        updateWrapper.set(GbGroupActivityInfo::getGroupImg3, info.getGroupImg3());
        updateWrapper.set(GbGroupActivityInfo::getGroupPrice, info.getGroupPrice());
        updateWrapper.set(GbGroupActivityInfo::getGroupPrice2, info.getGroupPrice2());
        updateWrapper.set(GbGroupActivityInfo::getMarketPrice, info.getMarketPrice());
        updateWrapper.set(GbGroupActivityInfo::getGroupInfo, info.getGroupInfo());
        // 活动表 virtual_order 仅保留兼容(历史字段), 不再由团长配置;
        // 虚拟订单数统一取商品表 gb_goods_info.virtual_order, 编辑活动时清0避免旧值干扰
        updateWrapper.set(GbGroupActivityInfo::getVirtualOrder, 0);
        // 提货方式/开团结束时间同步更新
        updateWrapper.set(GbGroupActivityInfo::getPickupStyle, info.getPickupStyle());
        updateWrapper.set(GbGroupActivityInfo::getStartTime, info.getStartTime());
        updateWrapper.set(GbGroupActivityInfo::getEndTime, info.getEndTime());
        updateWrapper.set(GbGroupActivityInfo::getStaffName, info.getStaffName());
        // 团购标签
        updateWrapper.set(GbGroupActivityInfo::getTagId, info.getTagId() == null ? 0L : info.getTagId());
        updateWrapper.set(GbGroupActivityInfo::getTagName, info.getTagName() == null ? "" : info.getTagName());
        // 自提点id,0未选择
        updateWrapper.set(GbGroupActivityInfo::getPointId, info.getPointId() == null ? 0L : info.getPointId());
        updateWrapper.eq(GbGroupActivityInfo::getGroupId, info.getGroupId());
        updateWrapper.eq(GbGroupActivityInfo::getLeaderId, leaderId);
        int flag = mapper.update(updateWrapper);
        Long groupId = info.getGroupId();
        goodsMapper.deleteGroupGoodsList(groupId);
        // 防御: 商品行按goods_id去重(重复保留最后一条=最新值), 全删重建后不落重复行
        List<GbGroupActivityGoods> dedupLists = dedupActivityGoods(info.getLists());
        if (dedupLists.size() > 0) {
            goodsMapper.insert(dedupLists);
        }
        Byte type = 2;
        String oper = "修改了";
        String content = info.getStaffName() + " " + oper + " " + info.getGroupName() + " 的团购活动。";
        if (flag > 0) messageService.addMiniLeaderMessageInfo(leaderId, info.getStaffId(), type, content);
        return flag > 0 ? true : false;
    }


    // 团购商品行按goods_id去重: 同一商品多行时保留最后一条(最新值), 防止团购商品表落重复行导致C端/团长端商品重复展示
    private List<GbGroupActivityGoods> dedupActivityGoods(List<GbGroupActivityGoods> lists) {
        if (lists == null || lists.isEmpty()) {
            return lists;
        }
        Map<Long, GbGroupActivityGoods> dedupMap = new LinkedHashMap<>();
        for (GbGroupActivityGoods item : lists) {
            if (item == null || item.getGoodsId() == null) {
                continue;
            }
            dedupMap.put(item.getGoodsId(), item);
        }
        return new ArrayList<>(dedupMap.values());
    }


    public Boolean closeMiniLeaderGroupInfo(Long leaderId, Long groupId, Integer status, Long staffId, String staffName, String groupName) {
        LambdaUpdateWrapper<GbGroupActivityInfo> updateWrapper = Wrappers.lambdaUpdate();
        updateWrapper.set(GbGroupActivityInfo::getIsClose, status);
        updateWrapper.eq(GbGroupActivityInfo::getGroupId, groupId);
        updateWrapper.eq(GbGroupActivityInfo::getLeaderId, leaderId);
        int flag = mapper.update(updateWrapper);
        Byte type = 2;
        String oper = "修改了";
        if (status == 1) {
            oper = "关闭了";
        } else {
            oper = "打开了";
        }
        String content = staffName + " " + oper + " " + groupName + " 的团购活动。";
        if (flag > 0) {
            messageService.addMiniLeaderMessageInfo(leaderId, staffId, type, content);
        }

        return flag > 0 ? true : false;
    }

    public Boolean isGoodsGrouping(Long leaderId, Long goodsId) {

        GbGroupActivityGoods result = goodsMapper.isGroupGoodsOnline(leaderId, goodsId);
        return result != null && result.getGroupId() > 0 ? true : false;
    }


    @Override
    public List<GbGroupActivityInfo> listAllByLeaderId(Long leaderId) {
        // 入参校验: 团长 id 缺失时不查库, 直接返回空集合, 避免被 where 1=1 之类的查询穿透
        if (leaderId == null || leaderId <= 0) {
            return new ArrayList<>();
        }
        // 仅按团长 id 过滤, 不附加 is_close / 时间区间等业务状态, 用于团长端活动下拉/选择场景
        List<GbGroupActivityInfo> result = mapper.selectList(Wrappers.<GbGroupActivityInfo>lambdaQuery()
                .eq(GbGroupActivityInfo::getLeaderId, leaderId)
                .orderByDesc(GbGroupActivityInfo::getAddTime, GbGroupActivityInfo::getGroupId));
        // 虚拟订单数统一改用商品级口径
        fillVirtualOrderFromGoods(result);
        return result == null ? new ArrayList<>() : result;
    }

    @Override
    public List<GbGroupActivityInfo> getMemberGroupActivityList(Long leaderId, Double longitude, Double latitude,
                                                                Long catId, int page, int pageSize) {

        // 请求参数归一
        if (page < 1) page = 1;
        if (pageSize < 1) pageSize = 10;

        // 1. 已绑定团长(leaderId > 0): 直接查询该团长的在线团购活动, SQL 分页
        //    置顶活动优先(sort_order 升序), 置顶级别相同时新活动在前(按活动id倒序)
        if (leaderId != null && leaderId > 0) {
            LambdaQueryWrapper<GbGroupActivityInfo> queryWrapper = onlineWrapper();
            queryWrapper.eq(GbGroupActivityInfo::getLeaderId, leaderId);
            // 团购分类过滤(catId); 商品名 goodsName 过滤由调用方在结果中内存完成
            applyCatFilter(queryWrapper, catId);
            queryWrapper.orderByAsc(GbGroupActivityInfo::getSortOrder);
            queryWrapper.orderByDesc(GbGroupActivityInfo::getGroupId);
            List<GbGroupActivityInfo> result = mapper.selectList(queryWrapper.last("limit " + (page - 1) * pageSize + "," + pageSize));
            // 虚拟订单数统一改用商品级口径(活动下在线商品 virtual_order 之和)
            fillVirtualOrderFromGoods(result);
            return result == null ? new ArrayList<>() : result;
        }

        // 2. 未绑定团长(新用户, leaderId=0): 按定位经纬度过滤出团长自提点在自提范围内的在线活动
        //    距离计算需要经纬度, 缺失时无法定位, 直接返回空列表
        if (longitude == null || latitude == null) {
            return new ArrayList<>();
        }
        // 2.1 第一阶段: 窄表扫描仅取 groupId/leaderId 两列, 距离过滤与分页定位在此进行,
        //     避免把全量在线活动的大字段(图片/详情等)加载进内存
        LambdaQueryWrapper<GbGroupActivityInfo> lightWrapper = onlineWrapper();
        lightWrapper.select(GbGroupActivityInfo::getGroupId, GbGroupActivityInfo::getLeaderId);
        // 分类过滤下推到 SQL, 先缩小候选活动集再做距离过滤, 避免全量在线活动都参与球面距离计算
        applyCatFilter(lightWrapper, catId);
        lightWrapper.orderByDesc(GbGroupActivityInfo::getGroupId).orderByAsc(GbGroupActivityInfo::getIsClose);
        List<GbGroupActivityInfo> lightList = mapper.selectList(lightWrapper);
        if (lightList == null || lightList.isEmpty()) {
            return new ArrayList<>();
        }
        // 收集候选活动涉及的团长id, 批量查询各团长的全部未禁用自提点
        Set<Long> leaderIdSet = new HashSet<>();
        for (GbGroupActivityInfo item : lightList) {
            if (item.getLeaderId() != null && item.getLeaderId() > 0) {
                leaderIdSet.add(item.getLeaderId());
            }
        }
        List<GbOrgPointInfo> pointList = pointService.getPointListByLeaderIds(leaderIdSet);
        Map<Long, List<GbOrgPointInfo>> leaderPointMap = new HashMap<>();
        if (pointList != null) {
            for (GbOrgPointInfo point : pointList) {
                List<GbOrgPointInfo> tempList = leaderPointMap.computeIfAbsent(point.getLeaderId(), k -> new ArrayList<>());
                tempList.add(point);
            }
        }
        // 过滤出团长可见的活动id: 团长任一自提点到用户的距离小于等于该自提点设置的自提范围, 即视为可见,
        // 该团长下的所有团购活动均展示(lightList 按活动id倒序, 遍历顺序即最终展示顺序)
        List<Long> nearIds = new ArrayList<>();
        // 团长可见性缓存(同一团长多活动只计算一次)
        Map<Long, Boolean> leaderVisibleMap = new HashMap<>();
        for (GbGroupActivityInfo item : lightList) {
            Long itemLeaderId = item.getLeaderId();
            if (itemLeaderId == null || itemLeaderId <= 0) {
                continue;
            }
            Boolean visible = leaderVisibleMap.get(itemLeaderId);
            if (visible == null) {
                visible = isLeaderVisible(longitude, latitude, leaderPointMap.get(itemLeaderId));
                leaderVisibleMap.put(itemLeaderId, visible);
            }
            if (visible) {
                nearIds.add(item.getGroupId());
            }
        }
        if (nearIds.isEmpty()) {
            return new ArrayList<>();
        }
        // 2.2 距离过滤需全量数据, 分页只能在过滤后进行; 内存定位当页id, 再按 id 集合查完整数据
        int fromIndex = Math.min((page - 1) * pageSize, nearIds.size());
        int toIndex = Math.min(fromIndex + pageSize, nearIds.size());
        List<Long> pageIds = nearIds.subList(fromIndex, toIndex);
        LambdaQueryWrapper<GbGroupActivityInfo> fullWrapper = Wrappers.lambdaQuery();
        fullWrapper.in(GbGroupActivityInfo::getGroupId, pageIds);
        fullWrapper.orderByDesc(GbGroupActivityInfo::getGroupId);
        List<GbGroupActivityInfo> result = mapper.selectList(fullWrapper);
        // 虚拟订单数统一改用商品级口径(活动下在线商品 virtual_order 之和)
        fillVirtualOrderFromGoods(result);
        return result == null ? new ArrayList<>() : result;
    }

    /**
     * 团长对新用户是否可见: 遍历团长的全部自提点,
     * 只要有任意一个自提点到用户的距离小于等于该自提点设置的自提范围(point_scope), 即可见
     */
    private boolean isLeaderVisible(Double longitude, Double latitude, List<GbOrgPointInfo> pointList) {
        if (pointList == null || pointList.isEmpty()) {
            return false;
        }
        for (GbOrgPointInfo point : pointList) {
            if (point.getLongitude() == null || point.getLatitude() == null) {
                continue;
            }
            // 自提点设置的自提范围,单位：公里(未设置时视为0, 即不以该点展示)
            double allowScope = point.getPointScope() == null ? 0D : point.getPointScope();
            double distance = distanceKm(longitude, latitude, point.getLongitude(), point.getLatitude());
            if (distance <= allowScope) {
                return true;
            }
        }
        return false;
    }

    // 团购分类过滤: catId 非空且大于0时按分类精确匹配
    // (商品名 goodsName 的模糊匹配已改为调用方在查询结果+商品回填后于内存中过滤, 不再下推 SQL)
    private void applyCatFilter(LambdaQueryWrapper<GbGroupActivityInfo> queryWrapper, Long catId) {

        if (catId != null && catId > 0) {
            queryWrapper.eq(GbGroupActivityInfo::getCatId, catId);
        }
    }

    // 在线团购活动条件: 未下线且当前时间处于开团时间窗内(已开团未结束); 排序由调用方按业务指定
    private LambdaQueryWrapper<GbGroupActivityInfo> onlineWrapper() {

        LambdaQueryWrapper<GbGroupActivityInfo> queryWrapper = Wrappers.lambdaQuery();
        queryWrapper.eq(GbGroupActivityInfo::getIsClose, (byte) 0);
        Integer nowTime = TimeUtils.getTimeStamp();
        queryWrapper.le(GbGroupActivityInfo::getStartTime, nowTime);
        queryWrapper.ge(GbGroupActivityInfo::getEndTime, nowTime);
        return queryWrapper;
    }

    // 球面距离计算(haversine), 单位: 公里
    private double distanceKm(double lon1, double lat1, double lon2, double lat2) {
        final double R = 6371.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double radLat1 = Math.toRadians(lat1);
        double radLat2 = Math.toRadians(lat2);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(radLat1) * Math.cos(radLat2) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }


}
