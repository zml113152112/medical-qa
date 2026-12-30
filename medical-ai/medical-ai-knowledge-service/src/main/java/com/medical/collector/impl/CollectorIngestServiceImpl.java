package com.medical.collector.impl;


import com.medical.collector.CollectedItem;
import com.medical.utils.HashUtil;
import com.medical.utils.TagNameNormalizer;
import com.medical.utils.TextCleaner;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.medical.config.KnowledgeProperties;
import com.medical.config.MedicalCollectorProperties;
import com.medical.entity.MedicalCategory;
import com.medical.entity.MedicalDocument;
import com.medical.entity.MedicalDocumentReview;
import com.medical.entity.MedicalDocumentTag;
import com.medical.entity.MedicalDocumentVersion;
import com.medical.entity.MedicalTag;
import com.medical.knowledge.DocumentParseService;
import com.medical.mapper.MedicalCategoryMapper;
import com.medical.mapper.MedicalDocumentMapper;
import com.medical.mapper.MedicalDocumentReviewMapper;
import com.medical.mapper.MedicalDocumentTagMapper;
import com.medical.mapper.MedicalDocumentVersionMapper;
import com.medical.mapper.MedicalTagMapper;
import com.medical.rag.es.ChunkIndexEvent;
import com.medical.service.AuditService;
import com.medical.service.TagService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.medical.collector.CollectorIngestService;

import com.medical.common.enums.DocumentStatusEnum;
import com.medical.common.enums.ReviewStatusEnum;
import com.medical.common.enums.ReviewActionEnum;
import com.medical.common.enums.ParseStatusEnum;
import com.medical.common.enums.AuditTargetTypeEnum;
import jakarta.annotation.Resource;
/**
 * 采集条目入库：把 {@link CollectedItem} 写成标准知识文档（文档 → 版本 → 切片 → 标签 → 审核记录）。
 *
 * <p>复用现有链路与约束：切片由 {@link DocumentParseService#rebuildChunks} 生成（章节优先切分、
 * 写入 content_hash 与 context_meta）；去重按 source_url 与标题；autoPublish=true 时直接置为
 * APPROVED + PUBLISHED 并写入自动审核记录、审计日志，事务提交后发布 REFRESH 事件同步 ES；
 * autoPublish=false 时落为 PENDING + DRAFT 待人工审核。</p>
 */
@Service
@Slf4j
public class CollectorIngestServiceImpl implements CollectorIngestService {

    private static final int MIN_CONTENT_LENGTH = 30;
    private static final int MAX_TITLE_LENGTH = 500;
    private static final int MAX_URL_LENGTH = 1024;

    @Resource
    public MedicalDocumentMapper documentMapper;
    @Resource
    public MedicalDocumentVersionMapper versionMapper;
    @Resource
    public MedicalCategoryMapper categoryMapper;
    @Resource
    public MedicalTagMapper tagMapper;
    @Resource
    public MedicalDocumentTagMapper documentTagMapper;
    @Resource
    public MedicalDocumentReviewMapper reviewMapper;
    @Resource
    public DocumentParseService parseService;
    @Resource
    public AuditService auditService;
    @Resource
    public ApplicationEventPublisher eventPublisher;
    @Resource
    public MedicalCollectorProperties properties;
    @Resource
    public KnowledgeProperties knowledgeProperties;

    /**
     * 单条采集内容入库（独立事务：失败只回滚本条，不影响同批其他条目）。
     *
     * @param item        采集条目
     * @param autoPublish 是否自动审核通过并发布
     * @param operator    操作人标识（写入 created_by / reviewer / publish_by）
     */
    @Transactional(rollbackFor = Exception.class)
    public Outcome ingest(CollectedItem item, boolean autoPublish, String operator) {
        if (item == null || !StringUtils.hasText(item.title())) {
            throw new IllegalArgumentException("采集条目缺少标题");
        }
        if (!StringUtils.hasText(item.content())) {
            throw new IllegalArgumentException("采集条目缺少正文");
        }
        String op = StringUtils.hasText(operator) ? operator.trim() : "collector";
        String title = truncate(item.title().trim(), MAX_TITLE_LENGTH);
        String content = TextCleaner.clean(item.content());
        if (content.length() < MIN_CONTENT_LENGTH) {
            throw new IllegalArgumentException("采集内容过短（" + content.length() + " 字符），无法生成有效切片");
        }
        // 免责声明不计入正文长度校验，入库前统一追加（已在正文中包含时不重复追加）
        String disclaimer = properties.getDisclaimer();
        if (StringUtils.hasText(disclaimer) && !content.contains(disclaimer.trim())) {
            content = content + "\n\n" + disclaimer.trim();
        }
        String sourceUrl = truncate(item.sourceUrl(), MAX_URL_LENGTH);

        // 1. 幂等去重：source_url 优先，其次标题（覆盖已有人工上传/导入的同名资料）
        MedicalDocument existing = findBySourceUrl(sourceUrl);
        if (existing == null) {
            existing = findByTitle(title);
        }
        if (existing != null) {
            log.debug("采集条目已存在，跳过: title={}, existingId={}", title, existing.getId());
            return new Outcome(existing.getId(),
                    existing.getChunkCount() == null ? 0 : existing.getChunkCount(),
                    true, DocumentStatusEnum.PUBLISHED.matches(existing.getStatus()));
        }

        // 2. 分类解析（找不到依次回落 ARTICLE / OTHER）
        Long categoryId = resolveCategoryId(item.categoryCode());

        LocalDateTime now = LocalDateTime.now();
        LocalDate today = now.toLocalDate();
        MedicalDocument document = new MedicalDocument();
        document.setTitle(title);
        document.setCategoryId(categoryId);
        document.setSource(truncate(firstNonBlank(item.source(), "数据采集（" + item.sourceName() + "）"), 500));
        document.setPublisher(truncate(firstNonBlank(item.publisher(), "内置医学知识库"), 250));
        document.setSourceUrl(sourceUrl);
        document.setVersion("v1.0");
        document.setPublishDate(item.publishDate());
        document.setEffectiveDate(today);
        document.setExpireDate(null);
        document.setReviewStatus(autoPublish ? ReviewStatusEnum.APPROVED.name() : ReviewStatusEnum.PENDING.name());
        document.setStatus(autoPublish ? DocumentStatusEnum.PUBLISHED.name() : DocumentStatusEnum.DRAFT.name());
        document.setParseStatus(ParseStatusEnum.PARSING.name());
        document.setChunkCount(0);
        document.setCreatedBy(op);
        document.setUpdatedBy(op);
        document.setCreateTime(now);
        document.setUpdateTime(now);
        documentMapper.insert(document);

        // 3. 切片（复用现有解析切片逻辑：按章节标题切分 + content_hash + context_meta）
        int chunkCount = parseService.rebuildChunks(document, content, parseService.defaultParams());
        if (chunkCount <= 0) {
            throw new IllegalStateException("采集内容未能生成知识切片");
        }

        document.setChunkCount(chunkCount);
        document.setParseStatus(ParseStatusEnum.PARSED.name());
        document.setParseError(null);
        if (autoPublish) {
            document.setReviewBy(op);
            document.setReviewTime(now);
            document.setReviewOpinion("数据采集自动审核通过（来源：" + item.sourceName() + "）");
            document.setPublishBy(op);
            document.setPublishTime(now);
        }
        documentMapper.updateById(document);

        // 4. 版本快照
        MedicalDocumentVersion version = new MedicalDocumentVersion();
        version.setDocumentId(document.getId());
        version.setVersionNo(document.getVersion());
        version.setTitle(document.getTitle());
        version.setContentSnapshot(content);
        version.setSource(document.getSource());
        version.setPublisher(document.getPublisher());
        version.setSourceUrl(document.getSourceUrl());
        version.setPublishDate(document.getPublishDate());
        version.setEffectiveDate(document.getEffectiveDate());
        version.setExpireDate(document.getExpireDate());
        version.setChangeNote("数据采集入库（来源：" + item.sourceName() + "）");
        version.setCreatedBy(op);
        version.setFileHash(HashUtil.sha256(content));
        version.setChunkCount(chunkCount);
        version.setIsCurrent(true);
        version.setCreateTime(now);
        version.setUpdateTime(now);
        versionMapper.insert(version);

        // 5. 审核记录（自动发布记 APPROVE，待审记 SUBMIT，便于追溯）
        MedicalDocumentReview review = new MedicalDocumentReview();
        review.setDocumentId(document.getId());
        review.setVersionNo(document.getVersion());
        review.setAction(autoPublish ? ReviewActionEnum.APPROVE.name() : ReviewActionEnum.SUBMIT.name());
        review.setResult(autoPublish ? ReviewStatusEnum.APPROVED.name() : ReviewStatusEnum.PENDING.name());
        review.setReviewer(op);
        review.setOpinion(autoPublish
                ? "数据采集自动审核通过（来源：" + item.sourceName() + "）"
                : "数据采集待人工审核（来源：" + item.sourceName() + "）");
        review.setChunkSnapshotCount(chunkCount);
        review.setReviewedAt(now);
        review.setCreateTime(now);
        reviewMapper.insert(review);

        // 6. 标签（规范化 + 白名单/别名 + 单篇上限；不存在则自动创建）
        TagBinding tagBinding = bindTags(document.getId(), item.tags(), now);

        // 7. 审计
        auditService.record("COLLECTOR_INGEST", AuditTargetTypeEnum.DOCUMENT.name(), String.valueOf(document.getId()),
                truncate("数据采集入库：" + title + "，来源=" + item.sourceName() + "，切片=" + chunkCount
                        + "，标签=" + tagBinding.bound()
                        + (tagBinding.dropped() > 0 ? "，忽略标签=" + tagBinding.dropped() : "")
                        + "，自动发布=" + autoPublish, 900));

        // 8. 发布：事务提交后刷新 ES 副本（向量化回填完成后会再次刷新以补全向量）
        if (autoPublish) {
            eventPublisher.publishEvent(ChunkIndexEvent.refresh(document.getId()));
        }
        return new Outcome(document.getId(), chunkCount, false, autoPublish);
    }

    private MedicalDocument findBySourceUrl(String sourceUrl) {
        if (!StringUtils.hasText(sourceUrl)) {
            return null;
        }
        return documentMapper.selectOne(new LambdaQueryWrapper<MedicalDocument>()
                .eq(MedicalDocument::getSourceUrl, sourceUrl).last("LIMIT 1"));
    }

    private MedicalDocument findByTitle(String title) {
        return documentMapper.selectOne(new LambdaQueryWrapper<MedicalDocument>()
                .eq(MedicalDocument::getTitle, title).last("LIMIT 1"));
    }

    private Long resolveCategoryId(String categoryCode) {
        Long id = findCategoryId(categoryCode);
        if (id == null) {
            id = findCategoryId("ARTICLE");
        }
        if (id == null) {
            id = findCategoryId("OTHER");
        }
        if (id == null) {
            log.warn("未找到可用知识分类（categoryCode={}），采集文档将以无分类入库", categoryCode);
        }
        return id;
    }

    private Long findCategoryId(String code) {
        if (!StringUtils.hasText(code)) {
            return null;
        }
        MedicalCategory category = categoryMapper.selectOne(new LambdaQueryWrapper<MedicalCategory>()
                .eq(MedicalCategory::getCategoryCode, code.trim()).last("LIMIT 1"));
        return category == null ? null : category.getId();
    }

    private record TagBinding(int bound, int dropped) {
    }

    /**
     * 绑定标签：规范化名称（全半角/空白/首尾符号/长度），按配置应用白名单与别名映射，
     * 单篇最多绑定 maxPerDocument 个；不在白名单、无效或超限的标签计入 dropped（不建标签）。
     */
    private TagBinding bindTags(Long documentId, List<String> tags, LocalDateTime now) {
        if (tags == null || tags.isEmpty()) {
            return new TagBinding(0, 0);
        }
        KnowledgeProperties.TagGovernance gov = knowledgeProperties.getTagGovernance();
        boolean governed = gov.isEnabled();
        int maxNameLength = Math.max(8, gov.getMaxNameLength());
        int minNameLength = Math.max(1, gov.getMinNameLength());
        int maxPerDoc = governed ? Math.max(1, Math.min(50, gov.getMaxPerDocument())) : Integer.MAX_VALUE;

        Map<String, String> aliasMap = new LinkedHashMap<>();
        if (governed && gov.getAliasRules() != null) {
            for (String rule : gov.getAliasRules()) {
                if (!StringUtils.hasText(rule)) {
                    continue;
                }
                int sep = rule.indexOf('=');
                if (sep <= 0 || sep >= rule.length() - 1) {
                    continue;
                }
                String key = TagNameNormalizer.key(rule.substring(0, sep));
                String target = TagNameNormalizer.normalize(rule.substring(sep + 1), maxNameLength);
                if (key != null && TagNameNormalizer.isValid(target, minNameLength)) {
                    aliasMap.putIfAbsent(key, target);
                }
            }
        }
        Map<String, String> whitelist = new LinkedHashMap<>();
        if (governed && gov.isWhitelistEnabled() && gov.getWhitelist() != null) {
            for (String w : gov.getWhitelist()) {
                String norm = TagNameNormalizer.normalize(w, maxNameLength);
                if (!TagNameNormalizer.isValid(norm, minNameLength)) {
                    continue;
                }
                String key = TagNameNormalizer.key(norm);
                whitelist.putIfAbsent(key, w.trim());
            }
        }
        boolean whitelistActive = governed && gov.isWhitelistEnabled() && !whitelist.isEmpty();

        Set<String> seen = new LinkedHashSet<>();
        List<String> names = new ArrayList<>();
        int dropped = 0;
        for (String raw : tags) {
            String normalized = TagNameNormalizer.normalize(raw, maxNameLength);
            if (!TagNameNormalizer.isValid(normalized, minNameLength)) {
                dropped++;
                continue;
            }
            String canonical = normalized;
            if (governed) {
                String key = TagNameNormalizer.key(normalized);
                String aliasTarget = aliasMap.get(key);
                if (aliasTarget != null) {
                    canonical = aliasTarget;
                } else if (whitelistActive) {
                    String hit = whitelist.get(key);
                    if (hit == null) {
                        dropped++;
                        continue;
                    }
                    canonical = hit;
                }
            }
            if (!seen.add(TagNameNormalizer.key(canonical))) {
                continue;
            }
            if (names.size() >= maxPerDoc) {
                dropped++;
                continue;
            }
            names.add(canonical);
        }

        int bound = 0;
        for (String name : names) {
            String key = TagNameNormalizer.key(name);
            MedicalTag tag = tagMapper.selectOne(new LambdaQueryWrapper<MedicalTag>()
                    .apply("lower(tag_name) = {0}", key).last("LIMIT 1"));
            if (tag == null) {
                tag = new MedicalTag();
                tag.setTagName(name);
                tag.setTagCode(TagService.AUTO_TAG_CODE_PREFIX + HashUtil.sha256(name).substring(0, 12).toUpperCase());
                tag.setCreateTime(now);
                tag.setUpdateTime(now);
                tagMapper.insert(tag);
            }
            MedicalDocumentTag relation = new MedicalDocumentTag();
            relation.setDocumentId(documentId);
            relation.setTagId(tag.getId());
            relation.setCreateTime(now);
            documentTagMapper.insert(relation);
            bound++;
        }
        if (dropped > 0) {
            log.debug("采集标签治理：documentId={} 无效/未收录/超限标签 {} 个已忽略，实际绑定 {} 个",
                    documentId, dropped, bound);
        }
        return new TagBinding(bound, dropped);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (StringUtils.hasText(v)) {
                return v;
            }
        }
        return null;
    }

}
