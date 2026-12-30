package com.medical.collector.impl;



import com.medical.collector.CollectedItem;
import com.medical.collector.CollectorIngestService;
import com.medical.collector.CollectorSource;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.config.MedicalCollectorProperties;
import com.medical.entity.MedicalDocument;
import com.medical.knowledge.VectorizationService;
import com.medical.mapper.MedicalDocumentMapper;
import com.medical.service.AuditService;
import com.medical.utils.TimeUtil;
import com.medical.vo.BackfillResultVO;
import com.medical.vo.CollectorRunResultVO;
import com.medical.vo.CollectorSourceResultVO;
import com.medical.vo.CollectorStatusVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import com.medical.collector.CollectorService;

import com.medical.common.enums.AuditTargetTypeEnum;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
/**
 * 医疗数据采集编排：按配置的数据源采集 → 逐条入库（去重/切片/标签/自动发布）→ 触发向量化回填 → ES 同步。
 *
 * <p>后台定时（{@link CollectorScheduler}，cron 默认每小时整点）与管理接口
 * {@code POST /api/v1/knowledge/collector/run} 共用同一个 {@link #run(String, Integer)}；
 * 同一时刻只允许一个采集任务执行（{@link AtomicBoolean} 互斥，冲突返回 400 业务错误）。
 * 单条入库失败只计入 failed，不中断同批其他条目；单个数据源失败记为源级 error，不中断其他数据源。</p>
 */
@Service
@Slf4j
public class CollectorServiceImpl implements CollectorService {

    private static final int MAX_LIMIT = 500;

    @Resource
    public MedicalCollectorProperties properties;
    @Resource
    public CollectorIngestService ingestService;
    @Resource
    public VectorizationService vectorizationService;
    @Resource
    public AuditService auditService;
    @Resource
    public MedicalDocumentMapper documentMapper;
    @Resource
    public List<CollectorSource> sources;

    private Map<String, CollectorSource> sourcesByType = new LinkedHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicReference<String> lastResult = new AtomicReference<>("NONE");

    private volatile String lastRunTime;
    private volatile String lastSource;
    private volatile int lastFetched;
    private volatile int lastInserted;
    private volatile int lastSkipped;
    private volatile int lastFailed;
    private volatile int lastChunks;
    private volatile int lastPublished;
    private volatile int lastVectorized;
    private volatile boolean lastVectorizeDeferred;
    private volatile long lastDurationMs;
    private volatile String lastError;
    private volatile List<CollectorSourceResultVO> lastSources = List.of();

    @PostConstruct
    public void init() {
        Map<String, CollectorSource> map = new LinkedHashMap<>();
        for (CollectorSource source : sources) {
            map.put(source.type().toLowerCase(), source);
        }
        this.sourcesByType = map;
    }

    /**
     * 执行一次采集（同步），使用配置的 auto-publish。
     *
     * @param sourceName 只采集指定数据源；为空则采集全部启用数据源
     * @param limit      本次最多入库条数；为空取 medical.collector.max-items-per-run
     */
    public CollectorRunResultVO run(String sourceName, Integer limit) {
        return run(sourceName, limit, null);
    }

    /**
     * 执行一次采集（同步）。定时任务与管理接口共用。
     *
     * @param autoPublishOverride 是否自动审核发布；为空取 medical.collector.auto-publish
     */
    public CollectorRunResultVO run(String sourceName, Integer limit, Boolean autoPublishOverride) {
        if (!properties.isEnabled()) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "数据采集未启用（medical.collector.enabled=false）");
        }
        String requested = StringUtils.hasText(sourceName) ? sourceName.trim() : null;
        // 参数校验（未知/未启用数据源）属于调用方错误，直接拒绝且不污染上一次采集结果 lastResult
        List<MedicalCollectorProperties.SourceConfig> configs = resolveSources(requested);
        if (!running.compareAndSet(false, true)) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "数据采集任务正在执行，请稍后重试");
        }
        long start = System.currentTimeMillis();
        boolean autoPublish = autoPublishOverride != null ? autoPublishOverride : properties.isAutoPublish();
        String operator = StringUtils.hasText(properties.getOperator()) ? properties.getOperator() : "collector";
        try {
            int maxItems = limit != null && limit > 0
                    ? Math.min(limit, MAX_LIMIT)
                    : Math.max(1, properties.getMaxItemsPerRun());

            CollectorRunResultVO result = new CollectorRunResultVO();
            result.setSource(requested == null ? "ALL" : requested);
            List<CollectorSourceResultVO> sourceResults = new ArrayList<>();
            int fetched = 0, inserted = 0, skipped = 0, failed = 0, chunks = 0, published = 0;
            int sourceErrors = 0;
            String firstError = null;

            for (MedicalCollectorProperties.SourceConfig config : configs) {
                CollectorSourceResultVO sr = new CollectorSourceResultVO();
                sr.setSource(config.getName());
                sr.setType(config.getType());
                long sourceStart = System.currentTimeMillis();
                String type = config.getType() == null ? "" : config.getType().trim().toLowerCase();
                CollectorSource impl = sourcesByType.get(type);
                if (impl == null) {
                    sr.setError("不支持的数据源类型: " + config.getType());
                    sr.setDurationMs(System.currentTimeMillis() - sourceStart);
                    sourceResults.add(sr);
                    sourceErrors++;
                    if (firstError == null) {
                        firstError = "数据源 " + config.getName() + " 类型不支持: " + config.getType();
                    }
                    continue;
                }
                List<CollectedItem> items;
                try {
                    items = impl.collect(config, properties);
                } catch (Exception e) {
                    String msg = safeMessage(e);
                    sr.setError(msg);
                    sr.setDurationMs(System.currentTimeMillis() - sourceStart);
                    sourceResults.add(sr);
                    sourceErrors++;
                    if (firstError == null) {
                        firstError = "数据源 " + config.getName() + " 采集失败: " + msg;
                    }
                    log.warn("数据源 {} 采集失败: {}", config.getName(), msg);
                    continue;
                }
                if (items == null) {
                    items = List.of();
                }
                sr.setFetched(items.size());
                fetched += items.size();
                for (CollectedItem item : items) {
                    if (inserted >= maxItems) {
                        break;
                    }
                    if (item == null || !StringUtils.hasText(item.title()) || !StringUtils.hasText(item.content())) {
                        sr.setFailed(sr.getFailed() + 1);
                        failed++;
                        if (sr.getError() == null) {
                            sr.setError("存在缺少标题或正文的条目，已跳过");
                        }
                        if (firstError == null) {
                            firstError = "数据源 " + config.getName() + " 存在缺少标题或正文的条目";
                        }
                        continue;
                    }
                    try {
                        CollectorIngestService.Outcome outcome = ingestService.ingest(item, autoPublish, operator);
                        if (outcome.skipped()) {
                            sr.setSkipped(sr.getSkipped() + 1);
                            skipped++;
                        } else {
                            sr.setInserted(sr.getInserted() + 1);
                            sr.setChunks(sr.getChunks() + outcome.chunkCount());
                            inserted++;
                            chunks += outcome.chunkCount();
                            if (outcome.published()) {
                                published++;
                            }
                        }
                    } catch (Exception e) {
                        String msg = safeMessage(e);
                        sr.setFailed(sr.getFailed() + 1);
                        failed++;
                        if (sr.getError() == null) {
                            sr.setError("条目入库失败：" + msg);
                        }
                        if (firstError == null) {
                            firstError = "条目入库失败：" + msg;
                        }
                        log.warn("采集条目入库失败 [{}] {}: {}", config.getName(), item.title(), msg);
                    }
                }
                sr.setDurationMs(System.currentTimeMillis() - sourceStart);
                sourceResults.add(sr);
            }

            // 新入库切片立即触发一次向量化回填（使向量路尽快可搜）；已有回填任务在执行时顺延给定时回填
            int vectorized = 0;
            int vectorizeFailed = 0;
            boolean vectorizeDeferred = false;
            String vectorizeMessage = null;
            if (inserted > 0 && properties.isTriggerVectorization()) {
                try {
                    BackfillResultVO backfill = vectorizationService.backfill(false, null);
                    vectorized = backfill.getIndexed();
                    vectorizeFailed = backfill.getFailed();
                } catch (BusinessException e) {
                    vectorizeDeferred = true;
                    vectorizeMessage = e.getMessage();
                    log.info("采集后立即向量化回填顺延（{}），由定时回填补齐", e.getMessage());
                } catch (Exception e) {
                    vectorizeMessage = "向量化回填异常：" + safeMessage(e);
                    log.warn("采集后向量化回填异常: {}", e.getMessage());
                }
            }

            long cost = System.currentTimeMillis() - start;
            String state;
            if (sourceErrors == 0 && failed == 0) {
                state = "OK";
            } else if (inserted == 0 && skipped == 0) {
                state = "FAIL";
            } else {
                state = "PARTIAL";
            }
            String finishedAt = TimeUtil.format(LocalDateTime.now());

            result.setFetched(fetched);
            result.setInserted(inserted);
            result.setSkipped(skipped);
            result.setFailed(failed);
            result.setChunks(chunks);
            result.setPublished(published);
            result.setVectorized(vectorized);
            result.setVectorizeFailed(vectorizeFailed);
            result.setVectorizeDeferred(vectorizeDeferred);
            result.setVectorizeMessage(vectorizeMessage);
            result.setDurationMs(cost);
            result.setFinishTime(finishedAt);
            result.setSources(sourceResults);
            result.setResult(state);

            lastRunTime = finishedAt;
            lastSource = result.getSource();
            lastFetched = fetched;
            lastInserted = inserted;
            lastSkipped = skipped;
            lastFailed = failed;
            lastChunks = chunks;
            lastPublished = published;
            lastVectorized = vectorized;
            lastVectorizeDeferred = vectorizeDeferred;
            lastDurationMs = cost;
            lastError = firstError == null ? null : truncate(firstError, 500);
            lastSources = sourceResults;
            lastResult.set("FAIL".equals(state) && firstError != null
                    ? "FAIL: " + truncate(firstError, 300) : state);

            auditService.record("COLLECTOR_RUN", AuditTargetTypeEnum.COLLECTOR.name(), result.getSource(),
                    "数据采集完成: fetched=" + fetched + ",inserted=" + inserted + ",skipped=" + skipped
                            + ",failed=" + failed + ",chunks=" + chunks + ",published=" + published
                            + ",vectorized=" + vectorized + ",result=" + state + "," + cost + "ms");
            log.info("数据采集完成: source={}, fetched={}, inserted={}, skipped={}, failed={}, chunks={}, published={}, vectorized={}, deferred={}, result={}, {}ms",
                    result.getSource(), fetched, inserted, skipped, failed, chunks, published,
                    vectorized, vectorizeDeferred, state, cost);
            return result;
        } catch (BusinessException e) {
            markFail(e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            markFail(safeMessage(e));
            throw e;
        } finally {
            running.set(false);
        }
    }

    /**
     * 定时采集入口：关闭或已有任务在执行时静默跳过。
     * scheduled-auto-publish=true（默认）时定时采集自动审核发布，无需人工审核。
     */
    public void scheduledRun() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            run(null, null, properties.isScheduledAutoPublish() ? Boolean.TRUE : null);
        } catch (Exception e) {
            log.warn("定时数据采集跳过或失败: {}", e.getMessage());
        }
    }

    /** 采集服务状态与最近一次运行结果（管理接口）。 */
    public CollectorStatusVO status() {
        CollectorStatusVO vo = new CollectorStatusVO();
        vo.setEnabled(properties.isEnabled());
        vo.setAutoPublish(properties.isAutoPublish());
        vo.setScheduledAutoPublish(properties.isScheduledAutoPublish());
        vo.setCron(properties.getCron());
        vo.setRunOnStartup(properties.isRunOnStartup());
        vo.setOperator(properties.getOperator());
        vo.setMaxItemsPerRun(properties.getMaxItemsPerRun());
        vo.setTriggerVectorization(properties.isTriggerVectorization());
        vo.setRunning(running.get());
        vo.setLastResult(lastResult.get());
        vo.setLastRunTime(lastRunTime);
        vo.setLastSource(lastSource);
        vo.setLastFetched(lastFetched);
        vo.setLastInserted(lastInserted);
        vo.setLastSkipped(lastSkipped);
        vo.setLastFailed(lastFailed);
        vo.setLastChunks(lastChunks);
        vo.setLastPublished(lastPublished);
        vo.setLastVectorized(lastVectorized);
        vo.setLastVectorizeDeferred(lastVectorizeDeferred);
        vo.setLastDurationMs(lastDurationMs);
        vo.setLastError(lastError);
        vo.setLastSources(lastSources);
        List<CollectorStatusVO.SourceInfo> infos = new ArrayList<>();
        if (properties.getSources() != null) {
            for (MedicalCollectorProperties.SourceConfig c : properties.getSources()) {
                infos.add(new CollectorStatusVO.SourceInfo(c.getName(), c.getType(), c.isEnabled()));
            }
        }
        vo.setSources(infos);
        try {
            Long count = documentMapper.selectCount(new LambdaQueryWrapper<MedicalDocument>()
                    .eq(MedicalDocument::getCreatedBy, properties.getOperator()));
            vo.setCollectedDocuments(count == null ? 0L : count);
        } catch (Exception e) {
            log.debug("统计采集文档数失败: {}", e.getMessage());
            vo.setCollectedDocuments(0L);
        }
        return vo;
    }

    private List<MedicalCollectorProperties.SourceConfig> resolveSources(String requested) {
        List<MedicalCollectorProperties.SourceConfig> configured = properties.getSources() == null
                ? List.of() : properties.getSources();
        List<MedicalCollectorProperties.SourceConfig> enabled = configured.stream()
                .filter(c -> c != null && c.isEnabled())
                .toList();
        if (requested == null) {
            return enabled;
        }
        List<MedicalCollectorProperties.SourceConfig> matched = enabled.stream()
                .filter(c -> requested.equals(c.getName()))
                .toList();
        if (matched.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "数据源不存在或未启用: " + requested);
        }
        return matched;
    }

    private void markFail(String message) {
        lastResult.set("FAIL: " + truncate(message == null ? "unknown" : message, 300));
        lastError = truncate(message, 500);
    }

    private static String safeMessage(Exception e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return msg.length() > 300 ? msg.substring(0, 300) : msg;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
