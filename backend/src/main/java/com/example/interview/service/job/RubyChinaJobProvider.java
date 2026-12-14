package com.example.interview.service.job;

import com.example.interview.config.JobAgentProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ruby China 招聘节点（国内中文活源，v1.107.0）
 *
 * <p><b>为什么加这个源</b>：国内实时源只有腾讯 / 美团 / 网易等大厂官网，以及 V2EX 酷工作；
 * 电鸭社区从 Render 出口稳定 Connection refused（见 {@code JobSourceHealthRegistry} 的熔断策略）。
 * Ruby China 是少数仍提供<b>公开、免鉴权、结构化 JSON</b> 的中文技术社区，
 * 招聘节点（node_id=25）滚动更新中文岗位，正好补上「中小公司 / 远程中文岗位」的缺口。
 *
 * <p><b>接口</b>：{@code GET https://ruby-china.org/api/v3/topics.json?node_id=25&limit=20}
 * 列表只给标题与元数据，正文需要 {@code GET /api/v3/topics/{id}.json} 单取。
 * 每轮只对最新 {@value #DETAIL_BUDGET} 条招聘帖取详情（礼貌性调用），
 * 详情失败不影响该源整体（正文只是增强字段）。
 *
 * <p><b>字段取舍（不编造）</b>：社区帖没有结构化薪资/学历/截止日期 ——
 * 只从标题与正文里**明确写出**的内容抽取（如 {@code [广州]}、{@code 15-20K}），
 * 抽不到就留空；公司名抽不到回退「见岗位详情」，不臆测。
 */
@Component
public class RubyChinaJobProvider extends AbstractOpenApiJobProvider {

    private static final Logger log = LoggerFactory.getLogger(RubyChinaJobProvider.class);

    private static final String PLATFORM = "Ruby China 招聘";

    /** 招聘节点（Ruby China 的 node_id=25 即「招聘」） */
    private static final String LIST_ENDPOINT =
            "https://ruby-china.org/api/v3/topics.json?node_id=25&limit=20";

    private static final String DETAIL_ENDPOINT = "https://ruby-china.org/api/v3/topics/";

    /** 3 小时一轮：社区帖更新慢，且详情是逐条请求 */
    private static final long REFRESH_INTERVAL_MS = 3 * 3600 * 1000L;

    /** 单轮最多取多少条帖子详情（避免一次几十个请求打扰上游） */
    private static final int DETAIL_BUDGET = 10;

    /** 单轮配额：中文岗位稀缺，不再被默认的 10 卡住 */
    private static final int QUOTA = 40;

    /** 已结束的帖子不能当在招岗位 */
    private static final String[] CLOSED_MARKERS = {"已招到", "已招满", "已结束", "已关闭", "停止招聘"};

    /** 出现这些词说明是「求职帖」而不是「招聘帖」 */
    private static final String[] SEEKER_MARKERS = {"求职", "求内推", "找工作", "求一份", "个人简历", "求职者"};

    /** 出现这些词说明是招聘帖 */
    private static final String[] HIRING_MARKERS = {"招聘", "招人", "诚招", "急招", "招募", "内推", "岗位", "职位", "hiring"};

    private static final String[] LOCATIONS = {
            "北京", "上海", "深圳", "广州", "杭州", "成都", "南京", "武汉", "西安", "苏州",
            "长沙", "重庆", "天津", "合肥", "郑州", "青岛", "厦门", "福州", "济南", "大连",
            "宁波", "无锡", "珠海", "东莞", "佛山", "香港", "台北", "远程",
    };

    private static final Pattern SALARY = Pattern.compile(
            "(\\d{1,3}\\s*[kK]\\s*[-–—~至]\\s*\\d{1,3}\\s*[kK])|(\\d{1,3}\\s*[-–—~至]\\s*\\d{1,3}\\s*[kK])");

    private static final Pattern BRACKET_CITY = Pattern.compile("[\\[【(（]([^\\]】)）]{2,12})[\\]】)）]");

    private final JobAgentProperties properties;

    public RubyChinaJobProvider(ObjectMapper objectMapper, JobAgentProperties properties) {
        super(objectMapper);
        this.properties = properties;
    }

    @Override
    public String platform() {
        return PLATFORM;
    }

    @Override
    public boolean isEnabled() {
        return properties.isOpenApiEnabled();
    }

    /** 国内中文岗位：不进「海外远程」分栏 */
    @Override
    public boolean overseas() {
        return false;
    }

    @Override
    public long minRefreshIntervalMs() {
        return REFRESH_INTERVAL_MS;
    }

    @Override
    protected int maxItemsPerRefresh() {
        return QUOTA;
    }

    @Override
    protected String endpoint() {
        return LIST_ENDPOINT;
    }

    @Override
    public List<JobDto> fetch() {
        String body = fetchRaw(LIST_ENDPOINT);
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (Exception e) {
            log.warn("公开数据源 {} 数据解析失败：{}", platform(), e.getMessage());
            throw new IllegalStateException("数据解析失败：" + e.getMessage(), e);
        }
        JsonNode topics = root == null ? null : root.get("topics");
        if (topics == null || !topics.isArray()) {
            throw new IllegalStateException("数据解析失败：响应缺少 topics 数组");
        }

        List<JobDto> result = new ArrayList<>();
        int detailBudget = DETAIL_BUDGET;
        for (JsonNode topic : topics) {
            String id = text(topic, "id");
            String title = text(topic, "title");
            if (id == null || title == null || !looksLikeHiring(title)) {
                continue;
            }
            String html = null;
            if (detailBudget > 0) {
                detailBudget--;
                html = fetchDetailHtml(id);
            }
            result.add(toDto(id, title, html));
            if (result.size() >= maxItemsPerRefresh()) {
                break;
            }
        }
        return result;
    }

    /** 取帖子正文 HTML；失败返回 null（正文只是增强，不能因此整源失败） */
    private String fetchDetailHtml(String id) {
        try {
            JsonNode root = objectMapper.readTree(fetchRaw(DETAIL_ENDPOINT + id + ".json"));
            JsonNode topic = root == null ? null : root.get("topic");
            return topic == null ? null : text(topic, "body_html", "body");
        } catch (Exception e) {
            log.warn("公开数据源 {} 帖子 {} 详情拉取失败（不影响列表）：{}", platform(), id, e.getMessage());
            return null;
        }
    }

    /** 单条帖子 → JobDto（包级可见，便于单测直接断言字段口径） */
    JobDto toDto(String id, String title, String bodyHtml) {
        return new JobDto(
                clip("rubychina-" + id, LEN_EXTERNAL_ID),
                clip(title, LEN_TITLE),
                clip(companyOf(title), LEN_COMPANY),
                "互联网",
                jobTypeOf(title),
                clip(locationOf(title, bodyHtml), LEN_LOCATION),
                clip(salaryOf(title, bodyHtml), LEN_SALARY),
                "不限",
                "不限",
                recruitTypeOf(title),
                null,   // 上游无截止信息 → 留空
                clip("https://ruby-china.org/topics/" + id, LEN_URL),
                bodyHtml == null ? null : plainText(bodyHtml, DESC_MAX_LEN),
                null,
                clip("RubyChina,招聘", LEN_TAGS)
        );
    }

    /** 已招到 / 求职帖过滤 + 招聘关键词判定 */
    static boolean looksLikeHiring(String title) {
        for (String s : CLOSED_MARKERS) {
            if (title.contains(s)) return false;
        }
        for (String s : SEEKER_MARKERS) {
            if (title.contains(s)) return false;
        }
        for (String s : HIRING_MARKERS) {
            if (title.toLowerCase().contains(s)) return true;
        }
        return false;
    }

    /** 城市：优先标题里的 [城市]，其次正文「📍 城市」，最后按常见城市词匹配 */
    static String locationOf(String title, String bodyHtml) {
        Matcher m = BRACKET_CITY.matcher(title == null ? "" : title);
        while (m.find()) {
            String inside = m.group(1);
            for (String city : LOCATIONS) {
                if (inside.contains(city)) return city;
            }
        }
        String text = bodyHtml == null ? "" : plainText(bodyHtml, 80);
        if (text != null) {
            for (String city : LOCATIONS) {
                if (text.contains(city)) return city;
            }
        }
        String full = (title == null ? "" : title) + " " + (text == null ? "" : text);
        if (full.toLowerCase().contains("remote") || full.contains("远程")) return "远程";
        return "不限";
    }

    /** 薪资：只采用标题/正文里明确写出的 k 区间，不推算 */
    static String salaryOf(String title, String bodyHtml) {
        String text = (title == null ? "" : title) + " " + (bodyHtml == null ? "" : plainText(bodyHtml, 400));
        Matcher m = SALARY.matcher(text);
        return m.find() ? m.group(1) == null ? m.group(2) : m.group(1).replaceAll("\\s+", "") : null;
    }

    /** 公司名：取「招聘」等关键词之前的片段；抽不到回退「见岗位详情」，不编造 */
    static String companyOf(String title) {
        if (title == null) return "见岗位详情";
        String t = title.replaceAll("^\\s*[\\[【(（][^\\]】)）]{1,12}[\\]】)）]\\s*", "");
        for (String kw : HIRING_MARKERS) {
            int i = t.indexOf(kw);
            if (i > 1) {
                String c = t.substring(0, i).replaceAll("[\\s\\-—|,，、:：/]+$", "").trim();
                if (!c.isBlank() && c.length() <= 40) {
                    return c;
                }
            }
        }
        return "见岗位详情";
    }

    static String recruitTypeOf(String title) {
        String t = title == null ? "" : title;
        if (t.contains("实习")) return "INTERN";
        if (t.contains("校招") || t.contains("秋招") || t.contains("春招") || t.contains("应届")) return "AUTUMN";
        return "SOCIAL";
    }

    static String jobTypeOf(String title) {
        String t = (title == null ? "" : title).toLowerCase();
        if (matchAny(t, "前端", "后端", "java", "python", "golang", "go ", "rust", "c++", "运维", "测试",
                "算法", "架构", "开发", "工程师", "devops", "sre", "数据", "android", "ios", "全栈", "安全", "嵌入式",
                "ruby", "rails")) return "技术";
        if (matchAny(t, "产品经理", "产品")) return "产品";
        if (matchAny(t, "设计", "ui", "ux", "视觉")) return "设计";
        if (matchAny(t, "运营")) return "运营";
        if (matchAny(t, "市场", "marketing", "增长", "品牌")) return "市场";
        if (matchAny(t, "销售", "sales", "商务", "bd")) return "销售";
        if (matchAny(t, "人事", "hr", "财务", "法务", "行政")) return "职能";
        if (matchAny(t, "客服", "支持", "support")) return "客服";
        return "技术";
    }

    private static boolean matchAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }
}
