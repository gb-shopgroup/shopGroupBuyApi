package cn.com.shopgroup.goods.controller;

import cn.com.shopgroup.common.cache.RedisConstant;
import cn.com.shopgroup.common.cache.RedisDbConstant;
import cn.com.shopgroup.common.cache.RedisHelper;
import cn.com.shopgroup.common.config.UploadConfig;
import cn.com.shopgroup.common.exception.BusinessException;
import cn.com.shopgroup.common.utils.HuaWeiOBS;
import cn.com.shopgroup.common.utils.JsonResult;
import cn.com.shopgroup.common.utils.PosterDTO;
import cn.com.shopgroup.common.utils.PosterGroupUtils;
import cn.com.shopgroup.common.utils.PosterParam;
import cn.com.shopgroup.common.utils.PosterUtils;
import cn.com.shopgroup.common.utils.TimeUtils;
import cn.com.shopgroup.common.wxmini.WxMiniAccessTokenHelper;
import cn.com.shopgroup.common.wxmini.WxMiniProgramHelper;
import cn.com.shopgroup.goods.exception.GoodsErrorCodeEnum;
import cn.com.shopgroup.goods.http.request.group.GroupActGoodsRequest;
import cn.com.shopgroup.goods.http.request.group.GroupActRequest;
import cn.com.shopgroup.goods.http.request.leader.LeaderGroupListRequest;
import cn.com.shopgroup.goods.http.response.group.GroupActGoodsResponse;
import cn.com.shopgroup.goods.http.response.group.GroupSpecResponse;
import cn.com.shopgroup.goods.http.response.leader.GroupActResponse;
import cn.com.shopgroup.goods.http.response.leader.GroupCatResponse;
import cn.com.shopgroup.goods.http.response.leader.LeaderGroupSummaryResponse;
import cn.com.shopgroup.goods.model.GbGoodsInfo;
import cn.com.shopgroup.goods.model.GbGoodsSpecInfo;
import cn.com.shopgroup.goods.model.GbGroupActivityGoods;
import cn.com.shopgroup.goods.model.GbGroupActivityInfo;
import cn.com.shopgroup.goods.model.GbGroupCategoryInfo;
import cn.com.shopgroup.goods.model.GbGroupTag;
import cn.com.shopgroup.goods.service.GbGoodsInfoService;
import cn.com.shopgroup.goods.service.GbGoodsSpecInfoService;
import cn.com.shopgroup.goods.service.GbGroupActivityInfoService;
import cn.com.shopgroup.goods.service.GbGroupCategoryInfoService;
import cn.com.shopgroup.goods.service.GbGroupTagService;
import cn.com.shopgroup.goods.service.LeaderGroupSummaryService;
import cn.com.shopgroup.user.model.GbOrgBusinessInfo;
import cn.com.shopgroup.user.model.GbOrgLeaderInfo;
import cn.com.shopgroup.user.model.GbOrgPointInfo;
import cn.com.shopgroup.user.model.GbOrgShopInfo;
import cn.com.shopgroup.user.model.GbOrgStaffInfo;
import cn.com.shopgroup.user.service.GbOrgBusinessInfoService;
import cn.com.shopgroup.user.service.GbOrgLeaderInfoService;
import cn.com.shopgroup.user.service.GbOrgPointInfoService;
import cn.com.shopgroup.user.service.GbOrgShopInfoService;
import cn.com.shopgroup.user.service.GbOrgStaffInfoService;
import cn.com.shopgroup.user.utils.RequestParamsUtils;
import com.alibaba.fastjson2.JSON;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.util.CollectionUtils;
import org.springframework.util.ObjectUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

//团长端-团购活动管理
@RestController
@Slf4j
@RequestMapping("/goods/Leader")
public class LeaderGroupManageController {

    @Autowired
    private GbGroupActivityInfoService activityInfoService;

    @Autowired
    private GbOrgStaffInfoService staffService;

    @Autowired
    private GbOrgShopInfoService shopService;

    @Autowired
    private GbGroupCategoryInfoService categoryService;

    @Autowired
    private GbGroupTagService tagService;

    @Autowired
    private GbGoodsInfoService goodsService;

    @Autowired
    private GbGoodsSpecInfoService specService;

    @Autowired
    private RedisHelper redisHelper;

    @Autowired
    private UploadConfig uploadConfig;

    @Autowired
    private ResourceLoader resourceLoader;

    @javax.annotation.Resource
    private GbOrgBusinessInfoService businessService;

    @javax.annotation.Resource
    private GbOrgPointInfoService pointInfoService;

    @javax.annotation.Resource
    private GbOrgLeaderInfoService leaderInfoService;

    @Autowired
    private WxMiniAccessTokenHelper helper;

    @Autowired
    private LeaderGroupSummaryService leaderGroupSummaryService;


    /**
     * 团长端-查询所有团购活动列表
     *
     * <p>返回每个团购活动的订单汇总数据 {@code groupSummaryResponse}（实际收入、退款金额、跟团人数）,
     * 由 LeaderGroupSummaryService 批量聚合 gb_order_info 得出; 已取消订单不计入。
     */
    @PostMapping("/get/groupActivity/list")
    public JsonResult getGroupActiveList(@Validated @RequestBody LeaderGroupListRequest request) {
        log.info("团长端-查询所有团购活动列表,request:{}", JSON.toJSONString(request));
        // 从请求头中获取团长id
        Long leaderId = RequestParamsUtils.getRequestHeaderLeaderId();
        if (leaderId == 0) {
            throw new BusinessException(GoodsErrorCodeEnum.LEADER_NOT_EXIST);
        }

        // 请求参数矫正
        int page = Optional.ofNullable(request.getPage()).orElse(1);
        int pageSize = Optional.ofNullable(request.getPageSize())
                .map(size -> Math.min(size, 20))
                .orElse(10);
        String activityName = request.getName();
        int status = Optional.ofNullable(request.getStatus().intValue()).orElse(0);

        // 查询列表(1、团长团查询 2 用户端查询)
        List<GbGroupActivityInfo> result = activityInfoService.getMiniLeaderGroupList(1, leaderId, request.getCatId(), activityName, status, page, pageSize);
        List<GroupActResponse> data = GroupActResponse.getGroupResponseList(result);
        // 填充每个团购活动的订单汇总数据(收入/退款/跟团人数), 一次批量查询避免 N+1
        fillGroupSummary(data);
        // 填充每个团购活动的商品列表(团购价取团购商品表冗余价, 库存/单位取自商品表)
        fillGroupGoodsList(data);
        // 填充每个团购活动中商品的规格(含规格值), 一次批量查询避免 N+1
        fillGoodsSpecList(extractAllGoods(data));
        log.info("团长端-查询所有团购活动列表返回data:{}", JSON.toJSONString(data));
        return JsonResult.success(data);
    }

    /**
     * 为团购活动列表填充订单汇总(groupSummaryResponse)
     * 团购无订单时, 设置为默认值(0元/0元/0人)
     */
    private void fillGroupSummary(List<GroupActResponse> data) {

        if (CollectionUtils.isEmpty(data)) {
            return;
        }
        // 收集 groupId
        List<Long> groupIds = new ArrayList<>(data.size());
        for (GroupActResponse item : data) {
            if (item.getId() != null) {
                groupIds.add(item.getId());
            }
        }
        if (groupIds.isEmpty()) {
            return;
        }
        Map<Long, LeaderGroupSummaryResponse> summaryMap =
                leaderGroupSummaryService.getSummaryByGroupIds(groupIds);
        // 回填到响应对象
        for (GroupActResponse item : data) {
            LeaderGroupSummaryResponse summary = summaryMap.get(item.getId());
            if (summary == null) {
                // 无订单的团购, 用默认值填充, 避免前端 null 处理
                summary = new LeaderGroupSummaryResponse();
                summary.setTotalFee(0.00);
                summary.setRefundFee(0.00);
                summary.setOrderNum(0);
            }
            item.setGroupSummaryResponse(summary);
        }
    }

    /**
     * 为团购活动列表填充商品(goods)
     * 一次批量查询, 避免循环内 N+1; 无商品的团购返回空列表
     */
    private void fillGroupGoodsList(List<GroupActResponse> data) {

        if (CollectionUtils.isEmpty(data)) {
            return;
        }
        // 收集本页团购id
        List<Long> groupIds = new ArrayList<>();
        for (GroupActResponse item : data) {
            if (item.getId() != null) {
                groupIds.add(item.getId());
            }
        }
        if (groupIds.isEmpty()) {
            return;
        }
        // 批量查询商品并按团购id回填(团长端展示全部状态商品, 含团购内已下架/商品表已下线的商品,
        // 否则团长在团购活动内看不到已下架的商品, 无法重新上架)
        Map<Long, List<GroupActGoodsResponse>> goodsMap = activityInfoService.getGroupGoodsResponseMap(groupIds, false);
        for (GroupActResponse item : data) {
            List<GroupActGoodsResponse> goodsList = goodsMap.get(item.getId());
            item.setGoods(goodsList == null ? new ArrayList<>() : goodsList);
        }
    }

    /**
     * 提取团购活动列表里所有商品的扁平列表(用于后续批量填充规格)
     */
    private List<GroupActGoodsResponse> extractAllGoods(List<GroupActResponse> data) {

        List<GroupActGoodsResponse> all = new ArrayList<>();
        if (CollectionUtils.isEmpty(data)) {
            return all;
        }
        for (GroupActResponse item : data) {
            if (item.getGoods() != null) {
                all.addAll(item.getGoods());
            }
        }
        return all;
    }

    /**
     * 为商品列表填充规格(含规格值)
     * 一次批量查询多个商品id, 避免循环内 N+1
     */
    private void fillGoodsSpecList(List<GroupActGoodsResponse> goodsList) {

        if (CollectionUtils.isEmpty(goodsList)) {
            return;
        }
        // 1. 收集去重的商品id(保持插入顺序便于排查)
        Set<Long> goodsIdSet = new LinkedHashSet<>();
        for (GroupActGoodsResponse item : goodsList) {
            if (item.getGid() != null) {
                goodsIdSet.add(item.getGid());
            }
        }
        if (goodsIdSet.isEmpty()) {
            return;
        }
        // 2. 一次批量查询所有商品的规格(含规格值)
        Map<Long, List<GbGoodsSpecInfo>> specMap = specService.getGoodsSpecListByGoodsIds(new ArrayList<>(goodsIdSet));
        // 3. 回填到每个商品对象
        for (GroupActGoodsResponse item : goodsList) {
            List<GbGoodsSpecInfo> specs = specMap.get(item.getGid());
            if (specs != null) {
                item.setSpecList(GroupSpecResponse.getSpecResponseList(specs));
            }
        }
    }

    // 查询所有团购活动总数(筛选条件与列表接口一致, 保证分页总页数正确)
    @GetMapping("/get/groupActivity/count")
    public JsonResult groupActivityCount(@RequestParam(value = "cat", required = false) Long catId,
                                         @RequestParam(value = "name", required = false) String name,
                                         @RequestParam(value = "status", required = false, defaultValue = "0") Integer status) {
        log.info("团长端-查询团购活动总数,cat:{},name:{},status:{}", catId, name, status);
        // 从请求头中获取团长id
        Long leaderId = RequestParamsUtils.getRequestHeaderLeaderId();
        if (leaderId == 0) {
            throw new BusinessException(GoodsErrorCodeEnum.LEADER_NOT_EXIST);
        }
        // 查询总数
        long total = activityInfoService.getMiniLeaderGroupCount(leaderId, catId, name, Optional.ofNullable(status).orElse(0));
        log.info("团长端-查询团购活动总数返回,leaderId:{},total:{}", leaderId, total);
        return JsonResult.success(total);
    }

    // 团购标签下拉列表(添加/编辑团购活动时选择标签)
    @GetMapping("/groupActivity/tag/list")
    public JsonResult getGroupTagList() {
        log.info("团长端-团购标签下拉列表,开始");
        return JsonResult.success(tagService.getEnabledTagList());
    }

    // 设置团购活动标签: 根据标签id补全标签名称(冗余), 便于列表/详情直接展示
    private void fillGroupTagData(GbGroupActivityInfo data, Long tagId) {
        Long fixTagId = tagId == null ? 0L : tagId;
        data.setTagId(fixTagId);
        String tagName = "";
        if (fixTagId > 0) {
            GbGroupTag tag = tagService.getTagById(fixTagId);
            if (tag != null) {
                tagName = tag.getTagName();
            }
        }
        data.setTagName(tagName);
    }

    /**
     * 团购商品在线校验: 提交的团购商品必须为在线(is_close=0)商品, 已下架/已删除的商品不能加入团购
     *
     * @param goods         提交的团购商品列表
     * @param existGoodsIds 允许保留的原团购商品id集合(编辑场景原商品即使已下线也允许保留); 添加场景传null(全部校验)
     */
    private void validateGroupGoodsOnline(List<GroupActGoodsRequest> goods, Set<Long> existGoodsIds) {
        if (CollectionUtils.isEmpty(goods)) {
            return;
        }
        // 待校验的商品id(去重, 排除编辑场景原团购已有的商品)
        Set<Long> checkGoodsIds = new LinkedHashSet<>();
        for (GroupActGoodsRequest item : goods) {
            if (item.getGid() != null && item.getGid() > 0
                    && (existGoodsIds == null || !existGoodsIds.contains(item.getGid()))) {
                checkGoodsIds.add(item.getGid());
            }
        }
        if (checkGoodsIds.isEmpty()) {
            return;
        }
        // 批量查询在线商品(getGoodsInfoList 仅返回 is_close=0 的商品), 查不到的即已下架/已删除
        List<GbGoodsInfo> onlineGoodsList = goodsService.getGoodsInfoList(new ArrayList<>(checkGoodsIds));
        Set<Long> onlineGoodsIds = new HashSet<>();
        for (GbGoodsInfo item : onlineGoodsList) {
            onlineGoodsIds.add(item.getGoodsId());
        }
        // 收集不在线的商品名称(未传名称时展示商品id)
        List<String> offlineNames = new ArrayList<>();
        for (GroupActGoodsRequest item : goods) {
            if (checkGoodsIds.contains(item.getGid()) && !onlineGoodsIds.contains(item.getGid())) {
                String name = (item.getGname() == null || item.getGname().length() == 0)
                        ? "商品id=" + item.getGid() : item.getGname();
                offlineNames.add(name);
            }
        }
        if (!offlineNames.isEmpty()) {
            throw new BusinessException(GoodsErrorCodeEnum.GROUP_GOODS_OFFLINE.getCode(),
                    GoodsErrorCodeEnum.GROUP_GOODS_OFFLINE.getMessage() + ": " + String.join("、", offlineNames));
        }
    }

    // 团购商品按商品id去重: 同一商品被重复选择时只保留最后一次选择的值(最新的价格/图片/类型等),
    // 避免团购商品表(gb_group_activity_goods)落重复行, 导致C端/团长端商品列表重复展示;
    // 过滤gid为空的非法项, 全部非法时抛错(@NotEmpty只保证列表非空, 不保证元素有效)
    private List<GroupActGoodsRequest> dedupGroupGoods(List<GroupActGoodsRequest> goods) {
        if (CollectionUtils.isEmpty(goods)) {
            return goods;
        }
        Map<Long, GroupActGoodsRequest> dedupMap = new LinkedHashMap<>();
        for (GroupActGoodsRequest item : goods) {
            if (item == null || item.getGid() == null || item.getGid() <= 0) {
                continue;
            }
            // 重复商品id: 覆盖为最新值(位置保持首次出现顺序)
            dedupMap.put(item.getGid(), item);
        }
        if (dedupMap.isEmpty()) {
            throw new BusinessException(GoodsErrorCodeEnum.GROUP_GOODS_NOT_EXIST);
        }
        return new ArrayList<>(dedupMap.values());
    }

    // 添加团购活动
    @PostMapping("/groupActivity/add")
    public JsonResult addGroup(@Validated @RequestBody GroupActRequest request) {
        log.info("[添加团购活动]参数:{}", JSON.toJSONString(request));
        // 团购商品去重(重复选择同一商品时保留最新值), 后续主图/价格极值/商品行构建均基于去重后的列表
        request.setGoods(dedupGroupGoods(request.getGoods()));
        // 1. 校验时间
        if (request.getEndTime() < (request.getStartTime())) {
            throw new BusinessException(GoodsErrorCodeEnum.TIME_RANGE_INVALID);
        }
        // 从请求头中获取团长id
        Long leaderId = RequestParamsUtils.getRequestHeaderLeaderId();
        log.info("添加团购活动时，团长id:{}", leaderId);
        if (leaderId == 0) {
            throw new BusinessException(GoodsErrorCodeEnum.LEADER_NOT_EXIST);
        }
        GbOrgLeaderInfo leaderInfo = leaderInfoService.getLeaderInfo(leaderId);
        if (ObjectUtils.isEmpty(leaderInfo)) {
            throw new BusinessException(GoodsErrorCodeEnum.LEADER_NOT_EXIST);
        }
        List<GbOrgBusinessInfo> businessList = businessService.getMiniBusinessList(leaderId);
        if (CollectionUtils.isEmpty(businessList)) {
            throw new BusinessException(GoodsErrorCodeEnum.ADD_GROUP_BUSINESS_NOT_EXIST);
        }
        //添加团购活动前必须先添加团长自提点信息
        List<GbOrgPointInfo> pointList = pointInfoService.getMiniPointList(leaderId);
        if (CollectionUtils.isEmpty(pointList)) {
            throw new BusinessException(GoodsErrorCodeEnum.PICKUP_POINT_REQUIRED);
        }
        // 从请求头中获取员工id
        Long staffId = RequestParamsUtils.getRequestHeaderStaffId();
        log.info("添加团购活动时，员工id:{}", staffId);
        GbOrgStaffInfo staffInfo = new GbOrgStaffInfo();
        // 重构数据
        GbGroupActivityInfo data = new GbGroupActivityInfo();
        Long opId = leaderId;
        String opName = Optional.ofNullable(leaderInfo.getLeaderName()).orElse("团长");
        if (staffId != 0) {
            staffInfo = staffService.getStaffInfo(staffId);
            log.info("添加团购活动时，stfInfo:{}", JSON.toJSONString(staffInfo));
            if (ObjectUtils.isEmpty(staffInfo)) {
                throw new BusinessException(GoodsErrorCodeEnum.STAFF_NOT_EXIST);
            }
            opId = staffId;
            opName = staffInfo.getStaffName();
        }
        // 添加人员id
        data.setStaffId(opId);
        // 添加人员姓名
        data.setStaffName(opName);
//        Long pointId = Optional.ofNullable(request.getPointId()).orElse(0L);
//        if (pointId.intValue() == 0) {
//            throw new BusinessException(GoodsErrorCodeEnum.PICKUP_POINT_REQUIRED);
//        }
        // 团购商品在线校验: 添加团购选择的商品必须为在线(is_close=0)商品
        validateGroupGoodsOnline(request.getGoods(), null);
        // 团购商品信息兜底: 价格/名称/图片/类型未传时, 取商品表数据(一次批量查询, 避免循环内 N+1)
        fillGroupActGoodsInfo(request.getGoods());
        // 团购id,主键自增
        //data.setGroupId(0);
        // 团购分类id
        data.setCatId(request.getCat());
        // 团长id
        data.setLeaderId(leaderId);
        // 数据隔离id
        data.setIsolationId(0);
        // 商品提货方式,1自提2邮递
        data.setPickupStyle(request.getPickup());
//        // 自提点id,0未选择
//        data.setPointId(request.getPointId());
        // 团购名称
        data.setGroupName(request.getName());

        // 单个商品
        if (request.getGoods().size() == 1) {

            // 查询商品图片(不足3张时补空串, 避免越界)
            Long tempId = request.getGoods().get(0).getGid();
            List<String> tempList = goodsService.getMiniGoodsImgList(tempId, 3);
            // 团购主图
            data.setGroupImg(CollectionUtils.isEmpty(tempList) ? "" : tempList.get(0));
            // 团购主图2
            data.setGroupImg2(tempList.size() > 1 ? tempList.get(1) : "");
            // 团购主图3
            data.setGroupImg3(tempList.size() > 2 ? tempList.get(2) : "");
            // 团购价格/最小价格
            data.setGroupPrice(request.getGoods().get(0).getPrice());
            // 团购价格/最大价格(单商品时最大=最小)
            data.setGroupPrice2(request.getGoods().get(0).getPrice());
            // 市场价格/划线价格
            data.setMarketPrice(request.getGoods().get(0).getPrice2());

        } else {

            // 考虑两个商品的情况
            data.setGroupImg(request.getGoods().get(0).getImg());
            if (request.getGoods().size() == 2) {
                data.setGroupImg2(request.getGoods().get(1).getImg());
                data.setGroupImg3(request.getGoods().get(1).getImg()); // 空图片
            } else {
                data.setGroupImg2(request.getGoods().get(1).getImg());
                data.setGroupImg3(request.getGoods().get(2).getImg());
            }
            // 寻找最低价格和最高价格
            double max = 0.0;
            double min = 9999.0;
            for (GroupActGoodsRequest item : request.getGoods()) {
                if (item.getPrice() >= max) {
                    max = item.getPrice();
                }
                if (item.getPrice() <= min) {
                    min = item.getPrice();
                }
            }
            // 团购价格/最小价格
            data.setGroupPrice(min);
            // 团购价格/最大价格
            data.setGroupPrice2(max);
            // 市场价格/划线价格(取第一个商品的划线价)
            data.setMarketPrice(request.getGoods().get(0).getPrice2());
        }

        // 团购介绍
        data.setGroupInfo(request.getInfo());
        // 虚拟订单数量已改为商品级(gb_goods_info.virtual_order), 团长在新增/编辑商品时配置;
        // 活动表 virtual_order 仅保留兼容(历史字段), 新活动统一写0, 展示时按活动下商品虚拟订单数之和聚合
        Integer virOrder = 0;
        data.setVirtualOrder(virOrder);
        data.setStartTime(request.getStartTime());
        data.setEndTime(request.getEndTime());
        // 是否禁用,0上线1下线
        data.setIsClose((byte) 0);
        // 团购标签
        fillGroupTagData(data, request.getTagId());

        // 重新构建商品列表
        List<GbGroupActivityGoods> lists = new ArrayList<>();
        for (GroupActGoodsRequest item : request.getGoods()) {

            GbGroupActivityGoods goods = new GbGroupActivityGoods();
            // 团购id,外键
            goods.setGroupId(0L);
            // 商品id,外键
            goods.setGoodsId(item.getGid());
            // 商品名称,冗余
            goods.setGoodsName(item.getGname());
            // 商品类型,冗余
            goods.setGoodsType(item.getGtype());
            // 商品主图,冗余
            goods.setGroupImg(item.getImg());
            // 团购价格
            goods.setGroupPrice(item.getPrice());
            // 市场价格
            goods.setMarketPrice(item.getPrice2());
            lists.add(goods);
        }
        data.setLists(lists);

        // 写入数据库
        Long groupId = activityInfoService.addMiniLeaderGroupInfo(leaderId, data);
        log.info("团长端-添加团购活动完成,leaderId:{},groupId:{},goodsNum:{}", leaderId, groupId, lists.size());
        return JsonResult.success(groupId);
    }

    // 查询团购信息, 还要查询商品列表(价格以团购商品表冗余的团购价为准)
    // 返回跟团统计genTuanResponse(团员人数memberNum及其下单数orderNum, 已支付、未取消、未退款的有效订单口径)
    @GetMapping("/get/groupActivity/info")
    public JsonResult getGroupActivity(@RequestParam("groupId") Long groupId) {
        log.info("goods/get/groupActivity/info groupId:{}", groupId);
        if (groupId == null || groupId < 1) {
            throw new BusinessException(GoodsErrorCodeEnum.REQUEST_ID_THAN_ZERO);
        }
        GbGroupActivityInfo groupInfo = activityInfoService.getGroupInfo(groupId);
        if (ObjectUtils.isEmpty(groupInfo)) {
            throw new BusinessException(GoodsErrorCodeEnum.GROUP_NOT_EXIST);
        }
        List<GbGroupActivityGoods> activityGoodsList = activityInfoService.getGroupActivityGoodsList(groupId);
        if (CollectionUtils.isEmpty(activityGoodsList)) {
            throw new BusinessException(GoodsErrorCodeEnum.GROUP_GOODS_NOT_EXIST);
        }
        // 商品表数据(补充单位/库存), 一次批量查询(团长端查看全部状态商品: 商品表已下线的商品也要能查到,
        // 否则其库存/单位为空, 团长无法判断并重新上架)
        List<Long> goodsIds = new ArrayList<>();
        for (GbGroupActivityGoods item : activityGoodsList) {
            goodsIds.add(item.getGoodsId());
        }
        List<GbGoodsInfo> goodsList = goodsService.getGoodsInfoListWithAllStatus(goodsIds);
        Map<Long, GbGoodsInfo> goodsMap = new HashMap<>();
        for (GbGoodsInfo item : goodsList) {
            goodsMap.put(item.getGoodsId(), item);
        }

        GroupActResponse response = new GroupActResponse(groupInfo);
        List<GroupActGoodsResponse> goodsResponses = new ArrayList<>();
        for (GbGroupActivityGoods item : activityGoodsList) {
            // 防御: 商品表已查不到(已删除等)的行跳过, 不展示
            if (goodsMap.get(item.getGoodsId()) == null) {
                continue;
            }
            goodsResponses.add(new GroupActGoodsResponse(item, goodsMap.get(item.getGoodsId())));
        }
        response.setGoods(goodsResponses);
        // 商品规格(含规格值)
        fillGoodsSpecList(goodsResponses);
        // 跟团统计: 团员人数及其下单数
        response.setGenTuanResponse(leaderGroupSummaryService.getGenTuanByGroupId(groupId));
        // 跟团记录: 真实订单数据(手机号/姓名/头像/购买时间/购买商品/数量), 按购买时间倒序取最新50条
        response.setFollowRecords(leaderGroupSummaryService.getFollowRecordListByGroupId(groupId, 50));
        log.info("团长端-团购详情，groupId:{},data{}", groupId, JSON.toJSONString(response));
        return JsonResult.success(response);
    }

    // 修改团购活动, 团购进行中, 不允许修改
    @PostMapping("/groupActivity/edit")
    public JsonResult editGroup(@Validated @RequestBody GroupActRequest request) {
        log.info("编辑团购活动请求request:{}", JSON.toJSONString(request));
        // 团购商品去重: 商品重复选择时只保留最后一次选择的值(最新的商品), 保存时不会落重复行
        // (编辑为全删重建模式, 去重后的列表即最终保存结果)
        request.setGoods(dedupGroupGoods(request.getGoods()));
        // 从请求头中获取团长id
        Long leaderId = RequestParamsUtils.getRequestHeaderLeaderId();
        if (leaderId == 0) {
            throw new BusinessException(GoodsErrorCodeEnum.LEADER_NOT_EXIST);
        }

        GbOrgLeaderInfo leaderInfo = leaderInfoService.getLeaderInfo(leaderId);
        if (ObjectUtils.isEmpty(leaderInfo)) {
            throw new BusinessException(GoodsErrorCodeEnum.LEADER_NOT_EXIST);
        }
        // 从请求头中获取员工id
        Long staffId = RequestParamsUtils.getRequestHeaderStaffId();
        log.info("编辑团购活动时，员工id:{}", staffId);
        GbOrgStaffInfo staffInfo = new GbOrgStaffInfo();
        // 重构数据
        GbGroupActivityInfo data = new GbGroupActivityInfo();
        Long updateId = leaderId;
        String updateName = Optional.ofNullable(leaderInfo.getLeaderName()).orElse("团长");
        if (staffId != 0) {
            staffInfo = staffService.getStaffInfo(staffId);
            log.info("添加团购活动时，stfInfo:{}", JSON.toJSONString(staffInfo));
            if (ObjectUtils.isEmpty(staffInfo)) {
                throw new BusinessException(GoodsErrorCodeEnum.STAFF_NOT_EXIST);
            }
            updateId = staffId;
            updateName = staffInfo.getStaffName();
        }
        // 添加人员id
        data.setStaffId(updateId);
        // 添加人员姓名
        data.setStaffName(updateName);

        // 团购进行中, 不允许修改
        GbGroupActivityInfo groupInfo = activityInfoService.getGroupInfo(request.getId());
        if (ObjectUtils.isEmpty(groupInfo)) {
            throw new BusinessException(GoodsErrorCodeEnum.GROUP_NOT_EXIST);
        }
//        int nowTime = TimeUtils.getTimeStamp();
//        int startTime = groupInfo.getStartTime().intValue();
//        int endTime = groupInfo.getEndTime().intValue();
//        if (startTime < nowTime && nowTime < endTime) {
//            throw new BusinessException(GoodsErrorCodeEnum.GROUP_ONGOING);
//        }

        // 编辑校验: 原团购中的商品不允许删除, 提交的商品必须包含原有全部商品(只允许新增商品)
        List<GbGroupActivityGoods> originGoodsList = activityInfoService.getGroupActivityGoodsList(request.getId());
        Set<Long> submitGoodsIds = new HashSet<>();
        if (!CollectionUtils.isEmpty(request.getGoods())) {
            for (GroupActGoodsRequest item : request.getGoods()) {
                submitGoodsIds.add(item.getGid());
            }
        }
        /*List<String> missingGoodsNames = new ArrayList<>();
        for (GbGroupActivityGoods originGoods : originGoodsList) {
            if (!submitGoodsIds.contains(originGoods.getGoodsId())) {
                missingGoodsNames.add(originGoods.getGoodsName());
            }
        }
        if (!missingGoodsNames.isEmpty()) {
            throw new BusinessException(GoodsErrorCodeEnum.GROUP_GOODS_MISSING.getCode(),
                    GoodsErrorCodeEnum.GROUP_GOODS_MISSING.getMessage() + ": " + String.join("、", missingGoodsNames));
        }
*/
        // 团购商品在线校验: 编辑时新增的商品必须为在线(is_close=0)商品, 原团购已有的下线商品允许保留(不允许删除)
        Set<Long> originGoodsIds = new HashSet<>();
        for (GbGroupActivityGoods originGoods : originGoodsList) {
            originGoodsIds.add(originGoods.getGoodsId());
        }
        validateGroupGoodsOnline(request.getGoods(), originGoodsIds);

        // 团购商品信息兜底: 价格/名称/图片/类型未传时, 取商品表数据(一次批量查询, 避免循环内 N+1)
        fillGroupActGoodsInfo(request.getGoods());

        // 团购id
        data.setGroupId(request.getId());
        // 团购分类id
        data.setCatId(request.getCat());
        // 团购名称
        data.setGroupName(request.getName());
        // 商品提货方式,1自提2邮递
        data.setPickupStyle(request.getPickup());
        // 自提点id,0未选择
        data.setPointId(request.getPointId());

        // 单个商品
        if (request.getGoods().size() == 1) {

            // 查询商品图片(不足3张时补空串, 避免越界)
            Long tempId = request.getGoods().get(0).getGid();
            List<String> tempList = goodsService.getMiniGoodsImgList(tempId, 3);
            // 团购主图
            data.setGroupImg(CollectionUtils.isEmpty(tempList) ? "" : tempList.get(0));
            // 团购主图2
            data.setGroupImg2(tempList.size() > 1 ? tempList.get(1) : "");
            // 团购主图3
            data.setGroupImg3(tempList.size() > 2 ? tempList.get(2) : "");
            // 团购价格/最小价格
            data.setGroupPrice(request.getGoods().get(0).getPrice());
            // 团购价格/最大价格(单商品时最大=最小)
            data.setGroupPrice2(request.getGoods().get(0).getPrice());
            // 市场价格/划线价格
            data.setMarketPrice(request.getGoods().get(0).getPrice2());

        } else {

            // 团购主图
            data.setGroupImg(request.getGoods().get(0).getImg());
            // 团购主图2
            if (request.getGoods().size() >= 2) {
                data.setGroupImg2(request.getGoods().get(1).getImg());
            } else {
                data.setGroupImg2(request.getGoods().get(0).getImg());
            }
            // 团购主图3
            if (request.getGoods().size() >= 3) {
                data.setGroupImg3(request.getGoods().get(2).getImg());
            } else {
                data.setGroupImg3(request.getGoods().get(0).getImg());
            }
            // 寻找最低价格和最高价格
            double max = 0.0;
            double min = 9999.0;
            for (GroupActGoodsRequest item : request.getGoods()) {
                if (item.getPrice() >= max) {
                    max = item.getPrice();
                }
                if (item.getPrice() <= min) {
                    min = item.getPrice();
                }
            }
            // 团购价格/最小价格
            data.setGroupPrice(min);
            // 团购价格/最大价格
            data.setGroupPrice2(max);
            // 市场价格/划线价格(取第一个商品的划线价)
            data.setMarketPrice(request.getGoods().get(0).getPrice2());
        }

        // 团购介绍
        data.setGroupInfo(request.getInfo());
        data.setStartTime(request.getStartTime());
        data.setEndTime(request.getEndTime());
        // 团购标签
        fillGroupTagData(data, request.getTagId());

        // 重新构建商品列表
        // 原团购内商品的上下架状态(is_close, 0=上线1=下线): 编辑保存后保持原状态,
        // 已关闭(下线)的商品保存后仍为关闭, 不会被编辑操作重新上线; 新增商品默认上线
        Map<Long, Byte> originCloseMap = new HashMap<>();
        for (GbGroupActivityGoods originGoods : originGoodsList) {
            originCloseMap.put(originGoods.getGoodsId(), originGoods.getIsClose());
        }
        List<GbGroupActivityGoods> lists = new ArrayList<>();
        for (GroupActGoodsRequest item : request.getGoods()) {

            GbGroupActivityGoods goods = new GbGroupActivityGoods();
            // 团购id,外键
            goods.setGroupId(request.getId());
            // 商品id,外键
            goods.setGoodsId(item.getGid());
            // 商品名称,冗余
            goods.setGoodsName(item.getGname());
            // 商品类型,冗余
            goods.setGoodsType(item.getGtype());
            // 商品主图,冗余
            goods.setGroupImg(item.getImg());
            // 团购价格
            goods.setGroupPrice(item.getPrice());
            // 市场价格
            goods.setMarketPrice(item.getPrice2());
            // 团购内上下架状态: 原商品保持原状态(关闭的保存后仍关闭), 新增商品默认上线
            Byte originClose = originCloseMap.get(item.getGid());
            goods.setIsClose(originClose == null ? Byte.valueOf((byte) 0) : originClose);
            lists.add(goods);
        }
        data.setLists(lists);

        // 修改数据库
        boolean flag = activityInfoService.editMiniLeaderGroupInfo(leaderId, data);
        if (flag) {
            log.info("团长端-修改团购活动完成,leaderId:{},groupId:{},goodsNum:{}", leaderId, request.getId(), lists.size());

            // 编辑成功后清空团购相关缓存, 保证C端/团长端展示编辑后的数据(与closeGroup的跨库清理模式一致):
            // 1. 团购详情缓存(订单模块db4, 含活动名/图片/价格/虚拟数快照)
            redisHelper.deleteObjectInDb(RedisConstant.RedisGroupInfoKey + request.getId(), RedisDbConstant.DB_ORDER);
            // 2. 团购商品列表缓存(本商品模块)
            redisHelper.deleteObject(RedisConstant.RedisGroupGoodsListKey + request.getId());
            // 3. 滚动跟团记录缓存(订单模块db4, 固定部分与滚动部分均含活动名/商品名/价格/跟团数, 编辑后重新生成)
            redisHelper.deleteObjectInDb(RedisConstant.RedisGroupLogsKey + request.getId(), RedisDbConstant.DB_ORDER);
            redisHelper.deleteObjectInDb(RedisConstant.RedisGroupLogsKey2 + request.getId(), RedisDbConstant.DB_ORDER);

            return JsonResult.success("修改成功");
        } else {
            log.warn("团长端-修改团购活动失败,leaderId:{},groupId:{}", leaderId, request.getId());
            throw new BusinessException(GoodsErrorCodeEnum.UPDATE_FAILED);
        }
    }

    // 关闭团购活动, 平台审核未通过, 不允许打开上线
    // 打开上线的话, 需要清空Redis缓存, 任何修改团购和商品信息, 都必须是关闭状态
    // 这样就不需要修改的时候同步Redis缓存了, 只需要关闭修改完, 打开上线的时候更新一次即可
    @PostMapping("/groupActivity/close")
    public JsonResult closeGroup(@RequestParam("groupId") Long groupId) {
        log.info("goods/groupActivity/close groupId:{}", groupId);
        // 从请求头中获取团长id
        Long leaderId = RequestParamsUtils.getRequestHeaderLeaderId();
        if (leaderId == 0) {
            throw new BusinessException(GoodsErrorCodeEnum.LEADER_NOT_EXIST);
        }

        // 从请求头中获取员工id
        Long staffId = RequestParamsUtils.getRequestHeaderStaffId();
        GbOrgStaffInfo staffInfo = new GbOrgStaffInfo();
        Long updateId = 0L;
        String updateName = "";
        if (staffId != 0) {
            // 员工信息
            staffInfo = staffService.getStaffInfo(staffId);
            if (ObjectUtils.isEmpty(staffInfo)) {
                throw new BusinessException(GoodsErrorCodeEnum.STAFF_NOT_EXIST);
            }
            updateId = staffId;
            updateName = staffInfo.getStaffName();
        } else {
            updateId = leaderId;
            updateName = "团长自己";
        }

        // 查询旧状态
        GbGroupActivityInfo groupInfo = activityInfoService.getGroupInfo(groupId);
        if (ObjectUtils.isEmpty(groupInfo)) {
            throw new BusinessException(GoodsErrorCodeEnum.GROUP_NOT_EXIST);
        }
        if (groupInfo.getIsClose() == 0) {
            // 关闭
            activityInfoService.closeMiniLeaderGroupInfo(leaderId, groupId, 1, updateId, updateName, groupInfo.getGroupName());
        } else {
            // 平台审核未通过, 不允许打开上线
            if (groupInfo.getIsCheck() == 0) {
                throw new BusinessException(GoodsErrorCodeEnum.NOT_AUDITED);
            }
            // 打开
            activityInfoService.closeMiniLeaderGroupInfo(leaderId, groupId, 0, updateId, updateName, groupInfo.getGroupName());
        }

        // 清空团购缓存数据
        // 该详情缓存在订单模块库(order, db4)中, 各模块分库后需跨库删除, 保持缓存失效联动
        String key = RedisConstant.RedisGroupInfoKey + groupId;
        redisHelper.deleteObjectInDb(key, RedisDbConstant.DB_ORDER);

        // 清空团购商品缓存数据(本模块自己的缓存, 直接删除)
        String key2 = RedisConstant.RedisGroupGoodsListKey + groupId;
        redisHelper.deleteObject(key2);

        log.info("团长端-关闭/上线团购活动完成,leaderId:{},groupId:{},isClose:{}", leaderId, groupId, groupInfo.getIsClose() == 0 ? 1 : 0);

        // 清空团购商品库存缓存数据
        //List<GbGroupActivityGoods> goodsList = service.getGroupActivityGoodsList(groupId);
        //for(GbGroupActivityGoods item : goodsList){
        //    String tempKey = RedisConstant.RedisGoodsStockKey + item.getGoodsId();
        //    redisHelper.deleteObject(tempKey);
        //}

        // 返回
        return JsonResult.success();
    }

    // 团购分类列表
    @GetMapping("/get/groupActivity/cat")
    public JsonResult groupCat() {
        log.info("团长端-查询团购分类列表,开始");
        List<GbGroupCategoryInfo> result = categoryService.getMiniGroupCategoryList();
        List<GroupCatResponse> data = GroupCatResponse.getGroupCatResponseList(result);
        log.info("团长端-查询团购分类列表返回,size:{}", data == null ? 0 : data.size());
        return JsonResult.success(data);
    }

    // 分享团购海报生成1
    @PostMapping("/share/groupActivity/poster")
    public JsonResult shareGroup(@RequestParam("groupId") Long groupId) {
        log.info("分享团购海报生成 /share/groupActivity/poster groupId:{}", groupId);
        // 从请求头中获取团长id
        Long leaderId = RequestParamsUtils.getRequestHeaderLeaderId();
        if (leaderId == 0) throw new BusinessException(GoodsErrorCodeEnum.LEADER_NOT_EXIST);

        // 查询团购详情
        GbGroupActivityInfo groupInfo = activityInfoService.getGroupInfo(groupId);
        if (ObjectUtils.isEmpty(groupInfo)) {
            throw new BusinessException(GoodsErrorCodeEnum.GROUP_NOT_EXIST);
        }

        // 第一个团购商品(仅在线is_close=0商品, 已关闭商品不用于海报展示)
        List<GbGroupActivityGoods> goodsList = activityInfoService.getGroupActivityOnlineGoodsList(groupId);
        if (CollectionUtils.isEmpty(goodsList)) {
            throw new BusinessException(GoodsErrorCodeEnum.GROUP_GOODS_NOT_EXIST);
        }
        GbGroupActivityGoods goodsInfo = goodsList.get(0);

        // 构建分享海报信息
        PosterDTO dto = new PosterDTO();
        dto.setGoodsName(goodsInfo.getGoodsName()); // 团长名称还是商品名称
        // 已售 = 该商品的虚拟订单数 + 该商品在本次团购活动中的真实订单数(商品级口径, 与C端商品已团数一致)
        dto.setSaleText("已售" + this.goodsSaleCount(groupId, goodsInfo.getGoodsId()) + "单");
        dto.setPriceText("￥" + goodsInfo.getGroupPrice());
        dto.setBtnText("立即跟团");
        dto.setImgUrl(goodsInfo.getGroupImg());

        // 生成海报
        ByteArrayInputStream bis = null;
        try {
            bis = PosterUtils.generatePosterStream(dto);
        } catch (IOException e) {
            log.error("团长端-生成团购海报图片流失败,groupId:{},goodsName:{}", groupId, goodsInfo.getGoodsName(), e);
        }

        // 判断本地上传还是云存储上传: # 1=本地上传, 2=云端上传
        int type = uploadConfig.getType();
        String domain = uploadConfig.getDomain();
        String rootPath = uploadConfig.getPath();

        // 文件名称和访问路径
        String url = "";
        String obsKey = "poster/" + TimeUtils.getTodayStr() + "/" + UUID.randomUUID() + ".png";

        // 本地路径创建
        if (type == 1) {

            // 本地指定路径
            File fileFolder = new File(rootPath + File.separator + "poster" + File.separator + TimeUtils.getTodayStr());
            if (!fileFolder.exists()) fileFolder.mkdirs();

            // 保存到本地指定路径
            try {
                this.saveStreamToLocalFile(bis, rootPath + File.separator + obsKey);
            } catch (IOException e) {
                log.error("团长端-团购海报保存本地失败,groupId:{},path:{}", groupId, rootPath + File.separator + obsKey, e);
            }

            // 本地访问路径
            url = domain + "/" + obsKey;

        } else {

            // 上传到华为云OBS
            url = HuaWeiOBS.upload(obsKey, bis);
        }

        // 返回访问路径
        log.info("团长端-生成团购海报完成,leaderId:{},groupId:{},uploadType:{},url:{}", leaderId, groupId, type, url);
        return JsonResult.success("查询成功", url);
    }

    // 分享团购活动海报（带有logo的海报）
    @PostMapping("/share/groupActivity/make/poster")
    public JsonResult makeShareGroupPoster(@RequestParam("groupId") Long groupId) {
        log.info("分享团购活动海报 /share/groupActivity/make/poster groupId:{}", groupId);
        // 从请求头中获取团长id
        Long leaderId = RequestParamsUtils.getRequestHeaderLeaderId();
        if (leaderId == 0) throw new BusinessException(GoodsErrorCodeEnum.LEADER_NOT_EXIST);

        // 查询团购详情
        GbGroupActivityInfo groupInfo = activityInfoService.getGroupInfo(groupId);
        if (ObjectUtils.isEmpty(groupInfo)) {
            throw new BusinessException(GoodsErrorCodeEnum.GROUP_NOT_EXIST);
        }

        // 海报主图: 优先取团购活动图片的第一张(group_img → group_img2 → group_img3),
        // 团购活动没有图片时, 从团购商品中取第一个有图片的商品图
        String mainImgUrl = firstNotBlank(groupInfo.getGroupImg(), groupInfo.getGroupImg2(), groupInfo.getGroupImg3());
        GbGroupActivityGoods mainGoods = null;
        if (mainImgUrl.length() == 0) {
            // 仅在线is_close=0商品, 已关闭商品不用于海报展示
            List<GbGroupActivityGoods> goodsList = activityInfoService.getGroupActivityOnlineGoodsList(groupId);
            if (!CollectionUtils.isEmpty(goodsList)) {
                for (GbGroupActivityGoods goods : goodsList) {
                    if (goods.getGroupImg() != null && goods.getGroupImg().trim().length() > 0) {
                        mainGoods = goods;
                        break;
                    }
                }
            }
            if (mainGoods == null) {
                // 团购活动与团购商品都没有图片, 无法生成海报
                throw new BusinessException(GoodsErrorCodeEnum.GROUP_GOODS_NOT_EXIST);
            }
            mainImgUrl = mainGoods.getGroupImg().trim();
        }

        // 店铺logo(店铺信息缺失或字段为空时使用默认值)
        String shopName = "店小团";
        String shopLogo = "https://shopgroup.obs.cn-north-9.myhuaweicloud.com/logo.png";
        GbOrgShopInfo shopInfo = shopService.getMiniLeaderShop(leaderId);
        if (shopInfo != null) {
            if (shopInfo.getShopName() != null && shopInfo.getShopName().trim().length() > 0) {
                shopName = shopInfo.getShopName().trim();
            }
            if (shopInfo.getShopLogo() != null && shopInfo.getShopLogo().trim().length() > 0) {
                shopLogo = shopInfo.getShopLogo().trim();
            }
        }

        // 开始生成海报
        try {

            // 本地爆款推荐图片(资源缺失时该图片不绘制, 不影响海报生成)
            Resource resource = resourceLoader.getResource("classpath:static/poster.png");
            InputStream hotImgStream = resource.exists() ? resource.getInputStream() : null;

            // 获取二维码: 走带重试的封装, access_token失效(40001/42001)时自动强刷token后重试一次
            String page = "pages/group/index";
            String scene = "id=" + groupInfo.getGroupId() + "&lid=" + groupInfo.getLeaderId();
            int wh = 280; // 280像素大小, 跟海报生成的 二维码尺寸 保持一致哦
            byte[] qrBytes = helper.getWxaCodeUnlimitWithRetry(page, scene, wh);
            BufferedImage ercodeImage = null;
            if (qrBytes != null && qrBytes.length > 0) {
                try {
                    ercodeImage = ImageIO.read(new ByteArrayInputStream(qrBytes));
                } catch (IOException e) {
                    log.error("团长端-海报:解析小程序码图片失败,groupId:{},scene:{}", groupId, scene, e);
                }
            }
            if (ercodeImage == null) {
                // 小程序码获取失败直接提示生成失败, 避免后续绘制空指针
                throw new BusinessException(GoodsErrorCodeEnum.POSTER_GEN_FAILED);
            }
            log.info("团长端-海报二维码获取成功,groupId:{},scene:{}", groupId, scene);

            // 构架海报参数
            PosterParam param = new PosterParam();
            param.shopLogoUrl = shopLogo;
            param.shopName = shopName;
            param.showTime = TimeUtils.getNowTime();
            param.hotImgLocalPath = hotImgStream; //本地爆款推荐图片(可为空)
            param.goodsImgUrl = mainImgUrl; //海报主图: 团购活动图优先, 无活动图时取第一个商品图
            // 商品维度海报取商品名/商品价; 使用团购活动图时取团购活动名/团购价
            param.goodsName = (mainGoods != null && mainGoods.getGoodsName() != null
                    && mainGoods.getGoodsName().trim().length() > 0)
                    ? mainGoods.getGoodsName().trim() : groupInfo.getGroupName();
            Double posterPrice = (mainGoods != null && mainGoods.getGroupPrice() != null)
                    ? mainGoods.getGroupPrice() : groupInfo.getGroupPrice();
            param.price = "￥" + formatPosterPrice(posterPrice) + "元";
            // 已售: 有展示商品时取该商品级口径(虚拟+该商品真实订单数);
            // 无展示商品(使用活动名/活动价时)退化为活动级(活动虚拟数为商品级汇总, 与商品口径一致)
            param.sales = (mainGoods != null)
                    ? "已售" + this.goodsSaleCount(groupId, mainGoods.getGoodsId()) + "件"
                    : "已售" + ((groupInfo.getVirtualOrder() == null ? 0 : groupInfo.getVirtualOrder())
                            + (groupInfo.getOrderTotal() == null ? 0 : groupInfo.getOrderTotal())) + "件";
            param.ercodeImage = ercodeImage; //本地二维码图片
            param.tipText = "长按识别,跟团购买";

            // 生成海报
            ByteArrayInputStream poster = PosterGroupUtils.generatePoster(param);

            // 判断本地上传还是云存储上传: # 1=本地上传, 2=云端上传
            int type = uploadConfig.getType();
            String domain = uploadConfig.getDomain();
            String rootPath = uploadConfig.getPath();

            // 文件名称
            String obsKey = "ercode2/" + TimeUtils.getTodayStr() + "/" + UUID.randomUUID() + ".png";

            // 本地路径创建
            if (type == 1) {
                File fileFolder = new File(rootPath + File.separator + "ercode2" + File.separator + TimeUtils.getTodayStr());
                if (!fileFolder.exists()) fileFolder.mkdirs();
            }

            // 区分本地上传还是云端上传
            if (type == 1) {
                WxMiniProgramHelper.saveLocalFile(rootPath + "/" + obsKey, poster);
            } else {
                HuaWeiOBS.upload(obsKey, poster);
            }

            // 获取图片访问路径
            String url = domain + "/" + obsKey;
            log.info("团长端-生成带logo团购海报完成,leaderId:{},groupId:{},uploadType:{},url:{}", leaderId, groupId, type, url);
            return JsonResult.success("生成海报成功", url);

        } catch (BusinessException e) {
            // 业务异常(如二维码获取失败)直接抛出, 保留错误码
            throw e;
        } catch (Exception e) {
            log.error("团长端-生成带logo团购海报失败,leaderId:{},groupId:{}", leaderId, groupId, e);
        }

        // 海报生成失败
        throw new BusinessException(GoodsErrorCodeEnum.POSTER_GEN_FAILED);
    }


    /**
     * 团购商品信息兜底: 价格/名称/图片/类型未传时, 取商品表数据
     * 一次批量查询商品信息, 避免循环内 N+1 查询
     */
    private void fillGroupActGoodsInfo(List<GroupActGoodsRequest> goodsList) {
        if (CollectionUtils.isEmpty(goodsList)) {
            return;
        }
        // 收集商品id, 一次查询
        List<Long> goodsIds = new ArrayList<>();
        for (GroupActGoodsRequest item : goodsList) {
            goodsIds.add(item.getGid());
        }
        List<GbGoodsInfo> goodsInfoList = goodsService.getGoodsInfoList(goodsIds);
        Map<Long, GbGoodsInfo> goodsInfoMap = new HashMap<>();
        for (GbGoodsInfo goodsInfo : goodsInfoList) {
            goodsInfoMap.put(goodsInfo.getGoodsId(), goodsInfo);
        }
        // 逐项兜底
        for (GroupActGoodsRequest item : goodsList) {
            GbGoodsInfo goodsInfo = goodsInfoMap.get(item.getGid());
            if (goodsInfo == null) {
                continue;
            }
            // 团购价格兜底(取商品销售价)
            if (item.getPrice() == null || item.getPrice() <= 0) {
                if (goodsInfo.getSalesPrice() != null) {
                    item.setPrice(goodsInfo.getSalesPrice());
                }
            }
            // 市场价兜底(取商品市场价)
            if (item.getPrice2() == null || item.getPrice2() <= 0) {
                if (goodsInfo.getMarketPrice() != null) {
                    item.setPrice2(goodsInfo.getMarketPrice());
                }
            }
            // 冗余字段兜底: 名称/主图/类型
            if (item.getGname() == null || item.getGname().trim().length() == 0) {
                item.setGname(goodsInfo.getGoodsName());
            }
            if (item.getImg() == null || item.getImg().trim().length() == 0) {
                item.setImg(goodsInfo.getGoodsImg());
            }
            if (item.getGtype() == null) {
                item.setGtype(goodsInfo.getGoodsType());
            }
        }
    }

    // 输入流保存本地文件
    private void saveStreamToLocalFile(ByteArrayInputStream inputStream, String savePath) throws IOException {

        File targetFile = new File(savePath);

        if (!targetFile.getParentFile().exists()) {
            targetFile.getParentFile().mkdirs();
        }

        try (FileOutputStream fos = new FileOutputStream(targetFile)) {
            byte[] buffer = new byte[4096];
            int len;
            while ((len = inputStream.read(buffer)) != -1) {
                fos.write(buffer, 0, len);
            }
            fos.flush();
        }
    }


    // 团购端-分享团购-商品-海报生成
    @PostMapping("/share/groupActivity/goods/poster")
    public JsonResult shareGroup(@RequestParam("groupId") Long groupId, @RequestParam("goodsId") Long goodsId) {
        log.info("团购端-分享团购-商品-海报生成 /share/groupActivity/goods/poster groupId:{},goodsId:{}", groupId, goodsId);
        // 从请求头中获取团长id
        Long leaderId = RequestParamsUtils.getRequestHeaderLeaderId();
        if (leaderId == 0) {
            throw new BusinessException(GoodsErrorCodeEnum.LEADER_NOT_EXIST);
        }

        // 查询团购详情
        GbGroupActivityInfo groupInfo = activityInfoService.getGroupInfo(groupId);
        if (ObjectUtils.isEmpty(groupInfo)) {
            throw new BusinessException(GoodsErrorCodeEnum.GROUP_NOT_EXIST);
        }

        //仅在线is_close=0商品, 已关闭商品不用于海报展示
        GbGroupActivityGoods goodsInfo = activityInfoService.getGroupActivityOnlineGoods(groupId, goodsId);
        if (ObjectUtils.isEmpty(goodsInfo)) {
            throw new BusinessException(GoodsErrorCodeEnum.GROUP_GOODS_NOT_EXIST);
        }
        // 构建分享海报信息(新版竖版朋友圈海报样式)
        PosterDTO dto = new PosterDTO();
        dto.setGroupName(groupInfo.getGroupName()); // 团购活动名(商品名上方展示)
        dto.setGoodsName(goodsInfo.getGoodsName()); // 商品名称
        // 已售 = 该商品的虚拟订单数 + 该商品在本次团购活动中的真实订单数(商品级口径, 与C端商品已团数一致)
        dto.setSaleText("已售" + this.goodsSaleCount(groupId, goodsId) + "单");
        dto.setImgUrl(goodsInfo.getGroupImg());
        // 二维码: 落地页为该团购活动详情页(扫码直接进入该活动跟团), 合成到海报右侧(获取失败不阻断海报生成)
        dto.setQrCodeImage(getGroupDetailQrCodeImage(groupId, leaderId));

        // 顶部店铺条: 店铺logo/名称(未设置时使用默认值)
        GbOrgShopInfo shopInfo = shopService.getMiniLeaderShop(leaderId);
        String shopName = (shopInfo != null && shopInfo.getShopName() != null && shopInfo.getShopName().length() > 0)
                ? shopInfo.getShopName() : "店小团";
        String shopLogo = (shopInfo != null && shopInfo.getShopLogo() != null && shopInfo.getShopLogo().length() > 0)
                ? shopInfo.getShopLogo() : "https://shopgroup.obs.cn-north-9.myhuaweicloud.com/logo.png";
        dto.setShopName(shopName);
        dto.setShopLogoUrl(shopLogo);
        // 价格: 红色大字数字 + 灰色单位(元/商品单位)
        dto.setPriceValue(formatPosterPrice(goodsInfo.getGroupPrice()));
        dto.setPriceUnit("元" + getGoodsUnitSuffix(goodsId));
        // 底部提示语
        dto.setFooterText("长按保存手机相册");

        // 生成海报
        ByteArrayInputStream bis = null;
        try {
            bis = PosterUtils.generateGoodsPosterStream(dto);
        } catch (IOException e) {
            log.error("团购端-分享团购-商品-海报生成图片流失败,groupId:{},goodsName:{}", groupId, goodsInfo.getGoodsName(), e);
        }

        // 判断本地上传还是云存储上传: # 1=本地上传, 2=云端上传
        int type = uploadConfig.getType();
        String domain = uploadConfig.getDomain();
        String rootPath = uploadConfig.getPath();

        // 文件名称和访问路径
        String url = "";
        String obsKey = "poster/" + TimeUtils.getTodayStr() + "/" + UUID.randomUUID() + ".png";

        // 本地路径创建
        if (type == 1) {

            // 本地指定路径
            File fileFolder = new File(rootPath + File.separator + "poster" + File.separator + TimeUtils.getTodayStr());
            if (!fileFolder.exists()) fileFolder.mkdirs();

            // 保存到本地指定路径
            try {
                this.saveStreamToLocalFile(bis, rootPath + File.separator + obsKey);
            } catch (IOException e) {
                log.error("团购端-分享团购-商品-海报生成保存本地失败,groupId:{},path:{}", groupId, rootPath + File.separator + obsKey, e);
            }

            // 本地访问路径
            url = domain + "/" + obsKey;

        } else {

            // 上传到华为云OBS
            url = HuaWeiOBS.upload(obsKey, bis);
        }

        // 返回访问路径
        log.info("团购端-分享团购-商品-海报生成,leaderId:{},groupId:{},goodsId:{},uploadType:{},url:{}", leaderId, groupId, goodsId, type, url);
        return JsonResult.success("查询成功", url);
    }

    /**
     * 海报价格数字格式化: 去除多余小数位(1.80 -> 1.8, 2.0 -> 2)
     */
    private String formatPosterPrice(Double price) {

        if (price == null || price <= 0) {
            return "0";
        }
        return BigDecimal.valueOf(price).stripTrailingZeros().toPlainString();
    }

    /**
     * 海报"已售"单数 = 该商品的虚拟订单数 + 该商品在本次团购活动中的真实订单数(商品级口径):
     * 与C端商品列表 groupNum(已团数)同一数据源 getGroupGoodsGroupNum, 真实订单数按订单号去重、
     * 仅统计已支付未取消订单(status > 0 且 status < 6); 商品已下架或无订单时返回0
     */
    private int goodsSaleCount(Long groupId, Long goodsId) {

        Map<Long, Integer> groupNumMap = activityInfoService.getGroupGoodsGroupNum(groupId);
        return groupNumMap == null ? 0 : groupNumMap.getOrDefault(goodsId, 0);
    }

    /**
     * 依次取第一个非空(去空格)字符串, 全部为空时返回 ""
     */
    private String firstNotBlank(String... urls) {

        if (urls != null) {
            for (String url : urls) {
                if (url != null && url.trim().length() > 0) {
                    return url.trim();
                }
            }
        }
        return "";
    }

    /**
     * 海报价格单位后缀(商品单位): 查不到商品或单位为空时返回空串
     */
    private String getGoodsUnitSuffix(Long goodsId) {

        try {
            GbGoodsInfo goods = goodsService.getGoodsInfo(goodsId);
            if (goods != null && goods.getGoodsUnit() != null && goods.getGoodsUnit().trim().length() > 0) {
                return "/" + goods.getGoodsUnit().trim();
            }
        } catch (Exception e) {
            log.warn("海报获取商品单位失败,goodsId:{}", goodsId, e);
        }
        return "";
    }

    /**
     * 团长店铺二维码(店铺小程序码)图片, 用于合成到分享海报上
     * 优先复用店铺已生成的小程序码图片(小程序码永久有效, 避免重复调用微信接口);
     * 未生成时按 /leader/shop/makeQrCode 同口径(page=pages/order/verify, scene=shopId=xx)现场生成
     *
     * @param leaderId 团长id
     * @return 店铺小程序码图片, 获取失败返回 null(不阻断海报生成)
     */
    /**
     * 商品海报二维码: 落地页为该团购活动详情页(pages/group/index, scene: id=团购id&lid=团长id),
     * 与 /share/groupActivity/make/poster 海报的扫码落地页一致, 用户扫码直接进入该活动跟团;
     * access_token失效自动强刷重试一次, 生成失败返回null(海报右侧不绘制二维码, 不阻断海报生成)
     */
    private BufferedImage getGroupDetailQrCodeImage(Long groupId, Long leaderId) {

        String page = "pages/group/index";
        String scene = "id=" + groupId + "&lid=" + leaderId;
        int wh = 280; // 图片像素(最高1280像素)
        byte[] qrBytes = helper.getWxaCodeUnlimitWithRetry(page, scene, wh);
        if (qrBytes == null || qrBytes.length == 0) {
            log.warn("团购端-分享团购-商品-海报:生成活动详情小程序码失败,groupId:{},leaderId:{}", groupId, leaderId);
            return null;
        }
        try {
            return ImageIO.read(new ByteArrayInputStream(qrBytes));
        } catch (IOException e) {
            log.warn("团购端-分享团购-商品-海报:解析活动详情小程序码失败,groupId:{}", groupId, e);
            return null;
        }
    }

}
