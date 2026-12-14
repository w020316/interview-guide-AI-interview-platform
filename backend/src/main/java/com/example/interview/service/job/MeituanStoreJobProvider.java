package com.example.interview.service.job;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 美团门店与物流岗（国内实时数据源，v1.107.1）
 *
 * <p><b>为什么要单独一个源</b>：既有 {@link MeituanJobProvider} 拉的是
 * {@code jobShareType=1} 的主站岗位池（约 3400 条，以技术 / 产品 / 运营为主）。
 * 同一个公开接口下 {@code jobShareType=2} 是**另一批完全不重叠**的岗位
 * （实测约 2700 条，以门店、仓储、配送、零售运营为主，如「华南仓拣经理」），
 * 这批岗位此前完全不在库里——而平台本身有「服务精选 / 兼职专区」分栏，
 * 说明蓝领与服务类求职者在目标用户内，不该只覆盖白领岗。
 *
 * <p><b>接口</b>：{@code POST https://zhaopin.meituan.com/api/official/job/getJobList}
 * —— 与主站源同一公开端点、同一鉴权要求（无 Key / 无 Cookie），
 * 差别只有请求体里的 {@code jobShareType}。字段口径与主站源一致：
 * 上游不公开薪资 / 学历 / 截止日期的一律留空，不推算。
 *
 * <p><b>去重</b>：externalId 前缀用 {@code mt2-} 与主站源区分；跨源同公司+同岗位
 * 由 {@code JobAgentService} 的去重键兜底。
 */
@Component
public class MeituanStoreJobProvider extends AbstractOpenApiJobProvider {

    private static final Logger log = LoggerFactory.getLogger(MeituanStoreJobProvider.class);

    private static final String PLATFORM = "美团门店与物流岗";

    /** 实测 50 条/页稳定 */
    private static final int PAGE_SIZE = 50;

    /** 取不到总条数时的保守页数上限（10 页 × 50 = 500 条） */
    private static final int FALLBACK_MAX_PAGE = 10;

    private static final String ENDPOINT =
            "https://zhaopin.meituan.com/api/official/job/getJobList";

    private static final String REFERER = "https://zhaopin.meituan.com/web/position";

    private static final String DETAIL_URL =
            "https://zhaopin.meituan.com/web/position/detail?jobUnionId=";

    private final java.util.concurrent.atomic.AtomicInteger pageCursor =
            new java.util.concurrent.atomic.AtomicInteger(1);

    private volatile int maxPage = FALLBACK_MAX_PAGE;

    /** 每轮拉取几页，默认 1（55 页 × 6h ≈ 14 天覆盖全量） */
    @org.springframework.beans.factory.annotation.Value("${app.job-agent.meituan-store.pages-per-refresh:1}")
    private int pagesPerRefresh = 1;

    public MeituanStoreJobProvider(ObjectMapper objectMapper) {
        super(objectMapper);
    }

    @Override
    public String platform() {
        return PLATFORM;
    }

    /** 国内岗位：不进「海外远程」分栏 */
    @Override
    public boolean overseas() {
        return false;
    }

    @Override
    protected int maxItemsPerRefresh() {
        return PAGE_SIZE;
    }

    @Override
    protected String endpoint() {
        return ENDPOINT;
    }

    @Override
    public List<JobDto> fetch() {
        int pages = Math.max(1, pagesPerRefresh);
        List<JobDto> all = new ArrayList<>();
        for (int i = 0; i < pages; i++) {
            String body = fetchRawPost(ENDPOINT, buildBody(nextPage()), REFERER);
            JsonNode root;
            try {
                root = objectMapper.readTree(body);
            } catch (Exception e) {
                log.warn("公开数据源 {} 数据解析失败：{}", platform(), e.getMessage());
                throw new IllegalStateException("数据解析失败：" + e.getMessage(), e);
            }
            updateMaxPage(root);
            all.addAll(applyQuotaForSource(parse(root)));
        }
        return all;
    }

    /** 请求体：jobShareType=2 即门店/物流岗池（页码是唯一变量） */
    static String buildBody(int pageNo) {
        return "{\"jobShareType\":\"2\",\"keyword\":\"\",\"page\":{\"pageNo\":" + pageNo
                + ",\"pageSize\":" + PAGE_SIZE + "}}";
    }

    /** 由总条数推导页数：{@code ceil(total / 50)}；非法值回退保守上限 */
    static int maxPageOf(long totalCount) {
        if (totalCount <= 0) {
            return FALLBACK_MAX_PAGE;
        }
        return Math.max(1, (int) Math.ceil(totalCount / (double) PAGE_SIZE));
    }

    /** 当前页数上限（测试与诊断用） */
    int maxPage() {
        return maxPage;
    }

    /** 取下一页页码并推进游标（末页回绕到 1） */
    private int nextPage() {
        return pageCursor.getAndUpdate(p -> p >= maxPage ? 1 : p + 1);
    }

    private void updateMaxPage(JsonNode root) {
        JsonNode total = root == null ? null : root.path("data").path("page").path("totalCount");
        if (total == null || !total.isNumber()) {
            return;
        }
        maxPage = maxPageOf(total.asLong());
    }

    @Override
    protected List<JobDto> parse(JsonNode root) {
        List<JobDto> result = new ArrayList<>();
        JsonNode list = root == null ? null : root.path("data").path("list");
        if (list == null || !list.isArray()) {
            return result;
        }
        for (JsonNode node : list) {
            String id = text(node, "jobUnionId");
            String title = text(node, "name");
            // 无稳定 id 无法保证幂等 upsert，丢弃
            if (id == null || title == null) {
                continue;
            }
            String jobFamily = text(node, "jobFamily");
            result.add(new JobDto(
                    clip("mt2-" + id, LEN_EXTERNAL_ID),
                    clip(title, LEN_TITLE),
                    "美团",
                    null,                                   // 行业未提供，交给分类服务
                    // 门店/物流岗的 jobFamily 多为「零售类 / 物流类」，与系统 jobType 不等价时不硬塞
                    MeituanJobProvider.jobTypeOf(jobFamily),
                    clip(MeituanJobProvider.cityNames(node.get("cityList")), LEN_LOCATION),
                    null,                                   // 薪资未公开
                    null,                                   // 学历未提供
                    clip(text(node, "workYear"), LEN_SALARY),
                    MeituanJobProvider.recruitTypeOf(title),
                    null,                                   // 截止日期未提供
                    clip(DETAIL_URL + id, LEN_URL),
                    plainText(text(node, "jobDuty"), DESC_MAX_LEN),
                    plainText(text(node, "jobRequirement"), DESC_MAX_LEN),
                    clip(jobFamily, LEN_TAGS)
            ));
        }
        return result;
    }
}
