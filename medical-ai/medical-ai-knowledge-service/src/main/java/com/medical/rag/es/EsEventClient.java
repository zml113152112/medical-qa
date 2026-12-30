package com.medical.rag.es;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.config.EsProperties;
import com.medical.config.EventIndexProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 搜索事件与平台操作日志的 ES 异步写入客户端（Spring RestClient，无需新增依赖）。
 *
 * <p>写入走有界内存队列 + 后台单线程批量 _bulk，主请求零阻塞；ES 故障只降级记录计数，
 * 不影响用户搜索或平台操作。两类事件分别写入独立别名，与知识切片 medical_chunk_* 完全隔离。</p>
 */
@Component
@Slf4j
public class EsEventClient {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy.MM");
    private static final MediaType NDJSON = MediaType.parseMediaType("application/x-ndjson");

    @Resource
    public EsProperties esProperties;
    @Resource
    public EventIndexProperties eventProperties;
    @Resource
    public ObjectMapper objectMapper;

    private RestClient restClient;
    private BlockingQueue<PendingEvent> queue;
    private Thread worker;
    private volatile boolean running;
    private final AtomicLong written = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong lastWarnAt = new AtomicLong();

    @PostConstruct
    public void init() {
        String baseUrl = esProperties.getBaseUrl() == null
                ? "http://127.0.0.1:9200" : esProperties.getBaseUrl().replaceAll("/+$", "");
        Duration connect = Duration.ofMillis(Math.max(50, esProperties.getConnectTimeoutMs()));
        Duration read = Duration.ofMillis(Math.max(500, esProperties.getWriteReadTimeoutMs()));
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connect);
        factory.setReadTimeout(read);
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.queue = new LinkedBlockingQueue<>(Math.max(100, eventProperties.getQueueCapacity()));
        ensureWriteIndex(eventProperties.getSearchWriteAlias(), eventProperties.getSearchIndexPrefix());
        ensureWriteIndex(eventProperties.getAuditWriteAlias(), eventProperties.getAuditIndexPrefix());
        this.running = true;
        this.worker = new Thread(this::drainLoop, "es-event-writer");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    /** 若写别名尚不存在，按当月创建索引并绑定读写别名；模板需已由 init-event-templates.js 注册。 */
    public void ensureWriteIndex(String writeAlias, String indexPrefix) {
        if (!eventProperties.isEnabled()) {
            return;
        }
        try {
            restClient.head().uri("/_alias/{alias}", writeAlias)
                    .retrieve().toBodilessEntity();
            return;
        } catch (Exception absent) {
            // 别名不存在（404）或 ES 暂不可达时尝试创建
        }
        String index = indexPrefix + LocalDate.now().format(MONTH);
        String readAlias = eventProperties.getSearchWriteAlias().equals(writeAlias)
                ? eventProperties.getSearchReadAlias() : eventProperties.getAuditReadAlias();
        try {
            Map<String, Object> aliases = new LinkedHashMap<>();
            aliases.put(readAlias, Map.of());
            aliases.put(writeAlias, Map.of("is_write_index", true));
            restClient.put().uri("/{index}", index)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("aliases", aliases))
                    .retrieve().toBodilessEntity();
            log.info("ES 事件索引已自动创建: {} (aliases={})", index, aliases.keySet());
        } catch (Exception e) {
            log.warn("ES 事件索引自动创建失败（请确认模板已初始化）: {} -> {}", index, e.getMessage());
        }
    }

    /** 异步投递单条事件，队列满时丢弃并告警，不抛异常影响主流程。 */
    public void publish(String writeAlias, Map<String, Object> doc) {
        if (!eventProperties.isEnabled() || writeAlias == null || doc == null || doc.isEmpty()) {
            return;
        }
        boolean accepted = queue.offer(new PendingEvent(writeAlias, doc));
        if (!accepted) {
            dropped.incrementAndGet();
            warnThrottled("ES 事件队列已满，丢弃事件: alias=" + writeAlias);
        }
    }

    /** 同步查询事件索引（供后台分析与分页查询使用）。 */
    public String search(String readAlias, String dsl) {
        return restClient.post()
                .uri("/{alias}/_search", readAlias)
                .contentType(MediaType.APPLICATION_JSON)
                .body(dsl)
                .retrieve().body(String.class);
    }

    public long written() { return written.get(); }
    public long dropped() { return dropped.get(); }
    public int pending() { return queue == null ? 0 : queue.size(); }

    /** 删除超过保留天数的按月索引，永不删除当前写别名指向的索引。 */
    public int cleanupExpiredIndices(String indexPrefix, String writeAlias, int retentionDays) {
        int deleted = 0;
        try {
            String cutoff = LocalDate.now().minusDays(Math.max(1, retentionDays)).format(MONTH);
            String body = restClient.get()
                    .uri("/_cat/indices/{prefix}*?format=json", indexPrefix)
                    .retrieve().body(String.class);
            JsonNode rows = objectMapper.readTree(body);
            for (JsonNode row : rows) {
                String index = row.path("index").asText();
                String suffix = index.startsWith(indexPrefix) ? index.substring(indexPrefix.length()) : "";
                if (!suffix.matches("\\d{4}\\.\\d{2}") || suffix.compareTo(cutoff) >= 0) {
                    continue;
                }
                String aliasesBody = restClient.get().uri("/{index}/_alias", index)
                        .retrieve().body(String.class);
                JsonNode aliases = objectMapper.readTree(aliasesBody).path(index).path("aliases");
                if (aliases.has(writeAlias)) {
                    continue;
                }
                restClient.delete().uri("/{index}", index).retrieve().toBodilessEntity();
                deleted++;
                log.info("ES 事件过期索引已清理: {} (保留 {} 天)", index, retentionDays);
            }
        } catch (Exception e) {
            log.warn("ES 事件过期索引清理跳过: {}", e.getMessage());
        }
        return deleted;
    }

    private void drainLoop() {
        int batchLimit = Math.max(1, eventProperties.getBatchSize());
        long waitMs = Math.max(50, eventProperties.getFlushIntervalMs());
        while (running || !queue.isEmpty()) {
            try {
                PendingEvent first = queue.poll(waitMs, TimeUnit.MILLISECONDS);
                if (first == null) continue;
                List<PendingEvent> batch = new ArrayList<>(batchLimit);
                batch.add(first);
                queue.drainTo(batch, batchLimit - 1);
                flush(batch);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                dropped.addAndGet(queue.size());
                queue.clear();
                warnThrottled("ES 事件批量写入异常: " + e.getMessage());
            }
        }
    }

    private void flush(List<PendingEvent> events) {
        Map<String, List<Map<String, Object>>> byAlias = new LinkedHashMap<>();
        for (PendingEvent event : events) {
            byAlias.computeIfAbsent(event.alias(), k -> new ArrayList<>()).add(event.doc());
        }
        for (Map.Entry<String, List<Map<String, Object>>> entry : byAlias.entrySet()) {
            try {
                bulk(entry.getKey(), entry.getValue());
            } catch (Exception e) {
                try {
                    Thread.sleep(200);
                    bulk(entry.getKey(), entry.getValue());
                } catch (Exception retry) {
                    dropped.addAndGet(entry.getValue().size());
                    warnThrottled("ES 事件写入重试失败，丢弃 " + entry.getValue().size()
                            + " 条: " + retry.getMessage());
                }
            }
        }
    }

    private void bulk(String alias, List<Map<String, Object>> docs) throws Exception {
        StringBuilder ndjson = new StringBuilder();
        for (Map<String, Object> doc : docs) {
            ndjson.append("{\"index\":{\"_index\":\"").append(alias).append("\"}}\n");
            ndjson.append(objectMapper.writeValueAsString(doc)).append('\n');
        }
        String response = restClient.post()
                .uri("/_bulk")
                .contentType(NDJSON)
                .body(ndjson.toString().getBytes(StandardCharsets.UTF_8))
                .retrieve().body(String.class);
        JsonNode root = objectMapper.readTree(response);
        if (root.path("errors").asBoolean(false)) {
            int failed = 0;
            for (JsonNode item : root.path("items")) {
                JsonNode indexNode = item.path("index");
                if (indexNode.has("error")) {
                    failed++;
                    if (failed == 1) {
                        warnThrottled("ES 事件单条写入失败: "
                                + indexNode.path("error").path("reason").asText("unknown"));
                    }
                }
            }
            written.addAndGet(docs.size() - failed);
            dropped.addAndGet(failed);
        } else {
            written.addAndGet(docs.size());
        }
    }

    private void warnThrottled(String message) {
        long now = System.currentTimeMillis();
        if (now - lastWarnAt.get() > 30_000 && lastWarnAt.compareAndSet(now - 30_000, now)) {
            log.warn("{}", message);
        }
    }

    @PreDestroy
    public void close() {
        this.running = false;
        if (worker != null) {
            worker.interrupt();
            try {
                worker.join(2000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        List<PendingEvent> remaining = new ArrayList<>();
        queue.drainTo(remaining);
        if (!remaining.isEmpty()) {
            try {
                flush(remaining);
            } catch (Exception e) {
                log.warn("ES 事件关闭前 flush 失败: {}", e.getMessage());
            }
        }
    }

    private record PendingEvent(String alias, Map<String, Object> doc) {}
}
