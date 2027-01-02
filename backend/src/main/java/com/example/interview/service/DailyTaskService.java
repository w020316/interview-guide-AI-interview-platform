package com.example.interview.service;

import com.example.interview.entity.DailyTaskCheckEntity;
import com.example.interview.repository.DailyTaskCheckRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 每日任务勾选服务（v2.2.8，体验审计缺失功能 M07）。
 *
 * <p>把首页「今日任务」的自我提醒勾选从浏览器 localStorage 升级为账号级持久化：
 * 同一账号在不同设备 / 浏览器上看到同一份当日已勾选清单。
 *
 * <p><b>日期口径</b>：任务归属日由客户端传入其本地日期（{@code YYYY-MM-DD}），
 * 服务端只接受与服务器当前日期相差不超过 1 天的值——足以覆盖全球时区差，
 * 又避免任意日期写入把表撑大。不传时取服务器当天。
 *
 * <p><b>语义边界</b>：这里只记录「用户自述的自我提醒进度」，不做业务完成判定，
 * 也不触发任何平台任务完成统计（页面文案同样如实说明）。
 */
@Service
public class DailyTaskService {

    private static final Logger log = LoggerFactory.getLogger(DailyTaskService.class);

    /** 任务标识最大长度（与列宽一致） */
    static final int MAX_KEY_LENGTH = 200;

    /** 单日最多勾选条目数：防止脚本无限写入把单日清单撑爆 */
    static final int MAX_KEYS_PER_DAY = 50;

    /** 允许的日期偏移（天）：覆盖 UTC±14 时区的「今天」与服务器日期最多差 1 天 */
    private static final int MAX_DATE_OFFSET_DAYS = 1;

    private final DailyTaskCheckRepository repository;

    public DailyTaskService(DailyTaskCheckRepository repository) {
        this.repository = repository;
    }

    /**
     * 解析并校验任务归属日期。
     *
     * @param dateParam 客户端本地日期（可为空，空则取服务器当天）
     * @throws IllegalArgumentException 格式非法或与服务器日期相差超过 1 天
     */
    public LocalDate resolveDate(String dateParam) {
        LocalDate today = LocalDate.now();
        if (dateParam == null || dateParam.isBlank()) {
            return today;
        }
        LocalDate parsed;
        try {
            parsed = LocalDate.parse(dateParam.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("日期格式需为 YYYY-MM-DD");
        }
        long offset = Math.abs(ChronoUnit.DAYS.between(today, parsed));
        if (offset > MAX_DATE_OFFSET_DAYS) {
            throw new IllegalArgumentException("只能同步今天（或时区相邻一天）的任务清单");
        }
        return parsed;
    }

    /**
     * 查询某用户某日已勾选的任务标识。
     *
     * @return {@code {date, keys, count}}
     */
    public Map<String, Object> checklist(String userId, String dateParam) {
        LocalDate date = resolveDate(dateParam);
        List<String> keys = new ArrayList<>();
        for (DailyTaskCheckEntity e : repository.findByUserIdAndTaskDateOrderByCreatedAtAscIdAsc(userId, date)) {
            keys.add(e.getTaskKey());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("date", date.toString());
        result.put("keys", keys);
        result.put("count", keys.size());
        return result;
    }

    /**
     * 勾选 / 取消勾选一条任务（幂等：重复勾选不报错，删除不存在的行也视为成功）。
     *
     * @return 更新后的完整清单 {@code {date, keys, count}}
     */
    public Map<String, Object> toggle(String userId, String dateParam, String rawKey, boolean done) {
        String key = rawKey == null ? "" : rawKey.trim();
        if (key.isEmpty()) {
            throw new IllegalArgumentException("任务标识不能为空");
        }
        if (key.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("任务标识过长（最多 " + MAX_KEY_LENGTH + " 字符）");
        }
        LocalDate date = resolveDate(dateParam);

        if (done) {
            if (!repository.existsByUserIdAndTaskDateAndTaskKey(userId, date, key)) {
                List<DailyTaskCheckEntity> existing =
                        repository.findByUserIdAndTaskDateOrderByCreatedAtAscIdAsc(userId, date);
                if (existing.size() >= MAX_KEYS_PER_DAY) {
                    throw new IllegalArgumentException("今日任务条目已达上限（" + MAX_KEYS_PER_DAY + " 条）");
                }
                try {
                    repository.saveAndFlush(DailyTaskCheckEntity.builder()
                            .userId(userId)
                            .taskDate(date)
                            .taskKey(key)
                            .build());
                } catch (DataIntegrityViolationException e) {
                    // 并发双击 / 多端同时勾选：唯一约束兜底，已存在即视为成功（幂等）。
                    // 刻意不给 toggle 加 @Transactional：saveAndFlush 在独立事务提交，
                    // 捕获冲突后不会把当前事务标记成 rollback-only。
                    log.debug("每日任务勾选并发冲突，已按幂等处理 userId={} date={} key={}", userId, date, key);
                }
            }
        } else {
            repository.deleteByUserIdAndTaskDateAndTaskKey(userId, date, key);
        }
        return checklist(userId, date.toString());
    }
}
