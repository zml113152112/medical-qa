package com.medical.rag.es.impl;


import com.medical.rag.es.EsClient;
import com.medical.mapper.EsSyncMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import com.medical.rag.es.EsIndexService;

import jakarta.annotation.Resource;
/**
 * ES 索引写入（knowledge-service 写路径）：把 PostgreSQL 白名单切片同步到 ES 写别名。
 *
 * <p>所有方法幂等：文档级刷新 = 先覆盖写入当前合规切片 + 再清理不在合规集合内的旧副本；
 * 全量重建 = 清空 + 重灌；定时补偿 = 以 PG（chunk_id + content_hash）为真源做差异修复
 * （只处理数字 chunk_id，外部/样例文档不自动删除，召回时也会被白名单回查丢弃）。</p>
 */
@Service
@Slf4j
public class EsIndexServiceImpl implements EsIndexService {

    private static final int BATCH_SIZE = 200;
    private static final Pattern DIGITS = Pattern.compile("\\d+");

    @Resource
    public EsClient esClient;
    @Resource
    public EsSyncMapper syncMapper;

    /**
     * 文档级刷新（幂等，CR-010）：先覆盖写入当前合规切片，再清理不在合规集合内的旧副本。
     * 写入失败时保留旧副本并抛出异常，交由定时补偿重试，避免「先删后写」在失败时留下检索空窗。
     */
    public int refreshDocument(Long documentId) {
        if (documentId == null) {
            return 0;
        }
        List<EsSyncMapper.EsChunkRow> rows = syncMapper.selectEligibleByDocument(documentId);
        List<EsSyncMapper.EsChunkRow> eligible = rows == null ? List.of() : rows;
        int written = indexRows(eligible);
        if (written < eligible.size()) {
            throw new IllegalStateException("ES 刷新文档 " + documentId + " 写入不完整（"
                    + written + "/" + eligible.size() + "），保留旧副本等待补偿重试");
        }
        Set<String> keep = new LinkedHashSet<>();
        for (EsSyncMapper.EsChunkRow row : eligible) {
            if (StringUtils.hasText(row.getChunkId())) {
                keep.add(row.getChunkId());
            }
        }
        long deleted = esClient.deleteByDocumentExcluding(String.valueOf(documentId), keep);
        log.debug("ES 刷新文档 {}: 写入 {} 条，清理过期副本 {} 条", documentId, written, deleted);
        return written;
    }

    /** 删除文档全部副本（下线/删除/驳回）。 */
    public long deleteDocument(Long documentId) {
        return documentId == null ? 0L : esClient.deleteByDocument(String.valueOf(documentId));
    }

    /** 全量重建：清空后重灌全部合规切片；返回写入条数。 */
    public int reindexAll() {
        long deleted = esClient.deleteAll();
        List<EsSyncMapper.EsChunkRow> rows = syncMapper.selectAllEligible();
        int written = indexRows(rows == null ? List.of() : rows);
        log.info("ES 全量重建完成: 清空 {} 条，重灌 {} 条", deleted, written);
        return written;
    }

    /**
     * 定时补偿：对比 PG 合规切片（chunk_id + content_hash）与 ES 副本，补写缺失/变脏、删除多余。
     */
    public CompensateResult compensate() {
        Map<String, EsSyncMapper.EsChunkHashRow> pg = new LinkedHashMap<>();
        for (EsSyncMapper.EsChunkHashRow row : syncMapper.selectEligibleHashes()) {
            if (row == null || row.getChunkId() == null || !DIGITS.matcher(row.getChunkId()).matches()) {
                continue;
            }
            pg.put(row.getChunkId(), row);
        }
        Map<String, String> es = esClient.chunkHashes();

        Set<Long> dirtyDocuments = new LinkedHashSet<>();
        int missing = 0;
        for (Map.Entry<String, EsSyncMapper.EsChunkHashRow> entry : pg.entrySet()) {
            String pgHash = entry.getValue().getContentHash() == null ? "" : entry.getValue().getContentHash();
            String esHash = es.get(entry.getKey());
            if (esHash == null || !pgHash.equals(esHash)) {
                missing++;
                String docId = entry.getValue().getDocumentId();
                if (docId != null && DIGITS.matcher(docId).matches()) {
                    dirtyDocuments.add(Long.parseLong(docId));
                }
            }
        }
        List<String> extra = new ArrayList<>();
        for (String id : es.keySet()) {
            if (DIGITS.matcher(id).matches() && !pg.containsKey(id)) {
                extra.add(id);
            }
        }

        int upserted = 0;
        int failedDocuments = 0;
        for (Long documentId : dirtyDocuments) {
            try {
                upserted += refreshDocument(documentId);
            } catch (Exception e) {
                // 单文档补写失败不阻断其余文档与多余副本清理，失败文档留待下次定时补偿重试
                failedDocuments++;
                log.warn("ES 补偿：文档 {} 补写失败（下次补偿重试）: {}", documentId, e.getMessage());
            }
        }
        long deleted = extra.isEmpty() ? 0L : esClient.deleteByChunkIds(extra);
        if (failedDocuments > 0) {
            log.warn("ES 补偿部分失败: {} 个文档未补写成功（共 {} 个待补写文档）", failedDocuments, dirtyDocuments.size());
        }
        return new CompensateResult(upserted, deleted, dirtyDocuments.size(), missing, extra.size(), failedDocuments);
    }

    private int indexRows(List<EsSyncMapper.EsChunkRow> rows) {
        int written = 0;
        for (int i = 0; i < rows.size(); i += BATCH_SIZE) {
            List<Map<String, Object>> docs = rows.subList(i, Math.min(rows.size(), i + BATCH_SIZE)).stream()
                    .map(EsIndexServiceImpl::toDoc)
                    .toList();
            written += esClient.indexDocuments(docs);
        }
        return written;
    }

    /** PG 行 → ES 文档（字段与 scripts/es-import.js --from-db 口径一致，空值字段不写入）。 */
    public static Map<String, Object> toDoc(EsSyncMapper.EsChunkRow row) {
        Map<String, Object> doc = new LinkedHashMap<>();
        putIfText(doc, "chunk_id", row.getChunkId());
        putIfText(doc, "document_id", row.getDocumentId());
        if (row.getChunkIndex() != null) doc.put("chunk_index", row.getChunkIndex());
        putIfText(doc, "chunk_title", row.getChunkTitle());
        putIfText(doc, "document_title", row.getDocumentTitle());
        putIfText(doc, "content", row.getContent());
        putIfText(doc, "section_path", row.getSectionPath());
        putIfText(doc, "source_page", row.getSourcePage());
        if (row.getCategoryId() != null) doc.put("category_id", row.getCategoryId());
        putIfText(doc, "review_status", row.getReviewStatus());
        putIfText(doc, "status", row.getStatus());
        if (row.getTokenCount() != null) doc.put("token_count", row.getTokenCount());
        putIfText(doc, "source", row.getSource());
        putIfText(doc, "publisher", row.getPublisher());
        putIfText(doc, "source_url", row.getSourceUrl());
        putIfText(doc, "version", row.getVersion());
        putIfText(doc, "publish_date", row.getPublishDate());
        putIfText(doc, "effective_date", row.getEffectiveDate());
        putIfText(doc, "expire_date", row.getExpireDate());
        putIfText(doc, "content_hash", row.getContentHash());
        List<Float> vector = parseVector(row.getEmbeddingText());
        if (!vector.isEmpty()) {
            doc.put("embedding", vector);
        }
        return doc;
    }

    /** pgvector 文本字面量 "[0.1,0.2,...]" 解析为浮点列表。 */
    public static List<Float> parseVector(String text) {
        if (!StringUtils.hasText(text)) {
            return List.of();
        }
        String s = text.trim();
        if (s.startsWith("[")) {
            s = s.substring(1);
        }
        if (s.endsWith("]")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.isBlank()) {
            return List.of();
        }
        String[] parts = s.split(",");
        List<Float> vector = new ArrayList<>(parts.length);
        for (String part : parts) {
            vector.add(Float.parseFloat(part.trim()));
        }
        return vector;
    }

    private static void putIfText(Map<String, Object> doc, String key, String value) {
        if (StringUtils.hasText(value)) {
            doc.put(key, value);
        }
    }

}
