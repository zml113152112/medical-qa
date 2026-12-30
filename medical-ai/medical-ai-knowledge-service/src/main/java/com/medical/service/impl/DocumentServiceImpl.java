package com.medical.service.impl;


import com.medical.service.AuditService;
import com.medical.service.CategoryNameCache;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.medical.common.BusinessException;
import com.medical.common.PageResult;
import com.medical.common.ResultCode;
import com.medical.config.KnowledgeProperties;
import com.medical.bo.DocumentQueryBo;
import com.medical.bo.DocumentTagsBo;
import com.medical.bo.DocumentUpdateBo;
import com.medical.bo.DocumentUploadBo;
import com.medical.bo.OfflineBo;
import com.medical.bo.PublishBo;
import com.medical.bo.ReviewBo;
import com.medical.bo.RollbackBo;
import com.medical.entity.MedicalCategory;
import com.medical.entity.MedicalChunk;
import com.medical.entity.MedicalDocument;
import com.medical.entity.MedicalDocumentFile;
import com.medical.entity.MedicalDocumentParseTask;
import com.medical.entity.MedicalDocumentReview;
import com.medical.entity.MedicalDocumentTag;
import com.medical.entity.MedicalDocumentVersion;
import com.medical.entity.RagEligibleChunk;
import com.medical.knowledge.DocumentParseService;
import com.medical.knowledge.KnowledgeFileService;
import com.medical.mapper.MedicalCategoryMapper;
import com.medical.mapper.MedicalChunkMapper;
import com.medical.mapper.MedicalDocumentFileMapper;
import com.medical.mapper.MedicalDocumentMapper;
import com.medical.mapper.MedicalDocumentParseTaskMapper;
import com.medical.mapper.MedicalDocumentReviewMapper;
import com.medical.mapper.MedicalDocumentTagMapper;
import com.medical.mapper.MedicalDocumentVersionMapper;
import com.medical.mapper.MedicalTagMapper;
import com.medical.mapper.RagEligibleChunkMapper;
import com.medical.rag.es.ChunkIndexEvent;
import com.medical.security.AuthContext;
import com.medical.utils.TextCleaner;
import com.medical.utils.TimeUtil;
import com.medical.vo.DocumentDetailVO;
import com.medical.vo.DocumentVO;
import com.medical.vo.PublishResultVO;
import com.medical.vo.ReviewRecordVO;
import com.medical.vo.ReviewResultVO;
import com.medical.vo.TagVO;
import com.medical.vo.UploadResultVO;
import com.medical.vo.VersionVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import com.medical.service.DocumentService;

import com.medical.common.enums.DocumentStatusEnum;
import com.medical.common.enums.ReviewStatusEnum;
import com.medical.common.enums.ReviewActionEnum;
import com.medical.common.enums.ParseStatusEnum;
import com.medical.common.enums.AuditTargetTypeEnum;
import jakarta.annotation.Resource;
/**
 * 知识文档业务（接口设计 2.2~2.10、2.13、2.14 标签关联）。
 * 落实三态状态机与 3.2 前置条件矩阵；所有写操作落审计日志。
 */
@Service
@Slf4j
public class DocumentServiceImpl implements DocumentService {

    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of("create_time", "update_time", "title", "expire_date");

    @Resource
    public MedicalDocumentMapper documentMapper;
    @Resource
    public MedicalDocumentFileMapper fileMapper;
    @Resource
    public MedicalDocumentVersionMapper versionMapper;
    @Resource
    public MedicalDocumentTagMapper documentTagMapper;
    @Resource
    public MedicalDocumentReviewMapper reviewMapper;
    @Resource
    public MedicalDocumentParseTaskMapper taskMapper;
    @Resource
    public MedicalChunkMapper chunkMapper;
    @Resource
    public MedicalCategoryMapper categoryMapper;
    @Resource
    public MedicalTagMapper tagMapper;
    @Resource
    public RagEligibleChunkMapper eligibleMapper;
    @Resource
    public KnowledgeFileService fileService;
    @Resource
    public DocumentParseService parseService;
    @Resource
    public AuditService auditService;
    @Resource
    public CategoryNameCache categoryNameCache;
    @Resource
    public KnowledgeProperties properties;
    /** 索引同步事件发布器：事务提交后由 EsSyncService 刷新 ES 副本 */
    @Resource
    public ApplicationEventPublisher eventPublisher;

    // ---------------- 1. 上传 ----------------

    @Transactional(rollbackFor = Exception.class)
    public UploadResultVO upload(MultipartFile file, DocumentUploadBo form) {
        KnowledgeFileService.StoredFile stored = fileService.validateAndStore(file);
        cleanupStoredFileOnRollback(stored.storagePath);
        Long duplicate = fileMapper.selectCount(new LambdaQueryWrapper<MedicalDocumentFile>()
                .eq(MedicalDocumentFile::getFileHash, stored.sha256));
        if (duplicate != null && duplicate > 0) {
            throw new BusinessException(ResultCode.FILE_DUPLICATED);
        }
        Long categoryId = parseLong(form.getCategoryId());
        if (categoryId == null || categoryMapper.selectById(categoryId) == null) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "分类不存在");
        }
        LocalDateTime now = LocalDateTime.now();
        String version = StringUtils.hasText(form.getVersion()) ? form.getVersion() : "v1.0";
        MedicalDocument document = new MedicalDocument();
        document.setTitle(StringUtils.hasText(form.getTitle()) ? form.getTitle() : stored.originalName);
        document.setCategoryId(categoryId);
        document.setSource(form.getSource());
        document.setPublisher(form.getPublisher());
        document.setSourceUrl(form.getSourceUrl());
        document.setVersion(version);
        document.setPublishDate(TimeUtil.parseDate(form.getPublishDate()));
        document.setEffectiveDate(TimeUtil.parseDate(form.getEffectiveDate()));
        document.setExpireDate(TimeUtil.parseDate(form.getExpireDate()));
        document.setReviewStatus(ReviewStatusEnum.PENDING.name());
        document.setStatus(DocumentStatusEnum.DRAFT.name());
        document.setParseStatus(ParseStatusEnum.PENDING.name());
        document.setChunkCount(0);
        document.setFileHash(stored.sha256);
        document.setFileType(stored.fileType);
        document.setFileSize(stored.size);
        document.setCreatedBy(AuthContext.operator());
        document.setUpdatedBy(AuthContext.operator());
        document.setCreateTime(now);
        document.setUpdateTime(now);
        documentMapper.insert(document);

        MedicalDocumentFile fileRow = newFileRow(document.getId(), version, stored, now);
        fileMapper.insert(fileRow);
        createVersion(document, stored.sha256, form.getChangeNote(), now, "");
        replaceTags(document.getId(), parseTagIds(form.getTagIds()));
        MedicalDocumentParseTask task = createParseTask(document.getId(), fileRow.getId(), now);
        document.setCurrentParseTaskId(task.getId());
        documentMapper.updateById(document);
        auditService.record("DOCUMENT_UPLOAD", AuditTargetTypeEnum.DOCUMENT.name(), String.valueOf(document.getId()),
                "上传文件 " + stored.originalName + " (" + stored.sha256 + ")");
        triggerParse(task.getId());

        UploadResultVO vo = new UploadResultVO();
        vo.setDocumentId(String.valueOf(document.getId()));
        vo.setFileId(String.valueOf(fileRow.getId()));
        vo.setParseTaskId(String.valueOf(task.getId()));
        vo.setVersion(version);
        vo.setParseStatus(ParseStatusEnum.PENDING.name());
        vo.setReviewStatus(ReviewStatusEnum.PENDING.name());
        vo.setStatus(DocumentStatusEnum.DRAFT.name());
        vo.setFileHash(stored.sha256);
        return vo;
    }

    // ---------------- 2~3. 分页与详情 ----------------

    public PageResult<DocumentVO> page(DocumentQueryBo query) {
        int pageNum = Math.max(1, query.getPageNum());
        int pageSize = Math.min(100, Math.max(1, query.getPageSize()));
        LambdaQueryWrapper<MedicalDocument> wrapper = buildWrapper(query);
        boolean asc = "asc".equalsIgnoreCase(query.getSortOrder());
        String field = ALLOWED_SORT_FIELDS.contains(query.getSortField()) ? query.getSortField() : "create_time";
        switch (field) {
            case "update_time" -> wrapper.orderBy(true, asc, MedicalDocument::getUpdateTime);
            case "title" -> wrapper.orderBy(true, asc, MedicalDocument::getTitle);
            case "expire_date" -> wrapper.orderBy(true, asc, MedicalDocument::getExpireDate);
            default -> wrapper.orderBy(true, asc, MedicalDocument::getCreateTime);
        }
        IPage<MedicalDocument> result = documentMapper.selectPage(new Page<>(pageNum, pageSize), wrapper);
        return PageResult.of(toVOList(result.getRecords()), result.getTotal(), pageNum, pageSize);
    }

    public DocumentDetailVO detail(Long id) {
        MedicalDocument document = requireDocument(id);
        DocumentDetailVO vo = new DocumentDetailVO();
        BeanUtils.copyProperties(toVO(document), vo);
        vo.setParseError(document.getParseError());
        List<MedicalChunk> chunks = chunkMapper.selectList(new LambdaQueryWrapper<MedicalChunk>()
                .eq(MedicalChunk::getDocumentId, id).orderByAsc(MedicalChunk::getChunkIndex));
        StringBuilder preview = new StringBuilder();
        for (MedicalChunk chunk : chunks) {
            if (preview.length() >= 500) {
                break;
            }
            preview.append(chunk.getContent() == null ? "" : chunk.getContent()).append('\n');
        }
        String text = preview.toString();
        vo.setContentPreview(text.length() > 500 ? text.substring(0, 500) : text);
        List<MedicalDocumentTag> relations = documentTagMapper.selectList(new LambdaQueryWrapper<MedicalDocumentTag>()
                .eq(MedicalDocumentTag::getDocumentId, id));
        List<Long> tagIds = relations.stream().map(MedicalDocumentTag::getTagId)
                .filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, com.medical.entity.MedicalTag> tagById = tagIds.isEmpty() ? Map.of()
                : tagMapper.selectBatchIds(tagIds).stream()
                        .filter(t -> t != null && t.getId() != null)
                        .collect(Collectors.toMap(com.medical.entity.MedicalTag::getId, t -> t, (a, b) -> a));
        List<TagVO> tags = new ArrayList<>();
        for (MedicalDocumentTag relation : relations) {
            com.medical.entity.MedicalTag tag = tagById.get(relation.getTagId());
            if (tag != null) {
                TagVO t = new TagVO();
                t.setId(String.valueOf(tag.getId()));
                t.setTagName(tag.getTagName());
                t.setTagCode(tag.getTagCode());
                t.setCreateTime(TimeUtil.format(tag.getCreateTime()));
                t.setUpdateTime(TimeUtil.format(tag.getUpdateTime()));
                tags.add(t);
            }
        }
        vo.setTags(tags);
        List<VersionVO> all = versions(id);
        vo.setVersions(all.size() > 5 ? all.subList(0, 5) : all);
        return vo;
    }

    // ---------------- 4~5. 修改与删除 ----------------

    @Transactional(rollbackFor = Exception.class)
    public DocumentVO update(Long id, DocumentUpdateBo request) {
        MedicalDocument document = requireDocument(id);
        requireNotPublished(document, "修改");
        LocalDateTime now = LocalDateTime.now();
        if (StringUtils.hasText(request.getTitle())) document.setTitle(request.getTitle());
        if (StringUtils.hasText(request.getCategoryId())) {
            Long categoryId = parseLong(request.getCategoryId());
            if (categoryId == null || categoryMapper.selectById(categoryId) == null) {
                throw new BusinessException(ResultCode.PARAM_INVALID, "分类不存在");
            }
            document.setCategoryId(categoryId);
        }
        if (request.getSource() != null) document.setSource(request.getSource());
        if (request.getPublisher() != null) document.setPublisher(request.getPublisher());
        if (request.getSourceUrl() != null) document.setSourceUrl(request.getSourceUrl());
        if (request.getPublishDate() != null) document.setPublishDate(TimeUtil.parseDate(request.getPublishDate()));
        if (request.getEffectiveDate() != null) document.setEffectiveDate(TimeUtil.parseDate(request.getEffectiveDate()));
        if (request.getExpireDate() != null) document.setExpireDate(TimeUtil.parseDate(request.getExpireDate()));
        validateDates(document);
        document.setVersion(nextVersion(document.getVersion()));
        document.setReviewStatus(ReviewStatusEnum.PENDING.name());
        document.setUpdatedBy(AuthContext.operator());
        document.setUpdateTime(now);
        documentMapper.updateById(document);
        markOldVersionsNotCurrent(id);
        createVersion(document, document.getFileHash(), request.getChangeNote(), now, concatChunks(id));
        if (request.getTagIds() != null) {
            replaceTags(id, request.getTagIds().stream().map(this::parseLong)
                    .filter(java.util.Objects::nonNull).toList());
        }
        auditService.record("DOCUMENT_UPDATE", AuditTargetTypeEnum.DOCUMENT.name(), String.valueOf(id),
                "修改元数据，生成版本 " + document.getVersion());
        eventPublisher.publishEvent(ChunkIndexEvent.refresh(id));
        return toVO(document);
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Long id) {
        MedicalDocument document = requireDocument(id);
        requireNotPublished(document, "删除");
        List<MedicalDocumentFile> files = fileMapper.selectList(new LambdaQueryWrapper<MedicalDocumentFile>()
                .eq(MedicalDocumentFile::getDocumentId, id));
        documentMapper.deleteById(id);
        for (MedicalDocumentFile file : files) {
            try {
                // 按 storageType / 定位符交给对应存储后端删除，不再把 minio:// 当本地路径吞异常（CR-013）
                if (!fileService.deleteStoredFile(file.getStorageType(), file.getStoragePath())) {
                    log.warn("删除文档 {} 的原始文件失败或后端不匹配，需运维清理: {} ({})",
                            id, file.getStoragePath(), file.getStorageType());
                }
            } catch (Exception e) {
                log.warn("删除文档 {} 的原始文件 {} 出错: {}", id, file.getStoragePath(), e.getMessage());
            }
        }
        auditService.record("DOCUMENT_DELETE", AuditTargetTypeEnum.DOCUMENT.name(), String.valueOf(id),
                "删除文档（子表由 ON DELETE CASCADE 清理，含向量行）");
        eventPublisher.publishEvent(ChunkIndexEvent.delete(id));
        return true;
    }

    // ---------------- 6~8. 审核 / 发布 / 下线 ----------------

    @Transactional(rollbackFor = Exception.class)
    public ReviewResultVO review(Long id, ReviewBo request) {
        MedicalDocument document = requireDocument(id);
        String result = request.getResult();
        if (!ReviewStatusEnum.APPROVED.matches(result) && !ReviewStatusEnum.REJECTED.matches(result)) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "result 只能是 APPROVED 或 REJECTED");
        }
        if (ReviewStatusEnum.REJECTED.matches(result) && !StringUtils.hasText(request.getOpinion())) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "驳回时必须填写审核意见");
        }
        if (properties.getReview().isRequireParsed()
                && (!ParseStatusEnum.PARSED.matches(document.getParseStatus())
                || document.getChunkCount() == null || document.getChunkCount() <= 0)) {
            throw new BusinessException(ResultCode.DOCUMENT_PARSE_FAILED, "文档尚未解析完成，无法审核");
        }
        if (!ReviewStatusEnum.PENDING.matches(document.getReviewStatus())) {
            throw new BusinessException(ResultCode.ILLEGAL_STATE_TRANSITION, "文档不在待审状态");
        }
        String versionNo = StringUtils.hasText(request.getVersionNo()) ? request.getVersionNo() : document.getVersion();
        LocalDateTime now = LocalDateTime.now();
        MedicalDocumentReview record = new MedicalDocumentReview();
        record.setDocumentId(id);
        record.setVersionNo(versionNo);
        record.setAction(ReviewStatusEnum.APPROVED.matches(result) ? ReviewActionEnum.APPROVE.name() : ReviewActionEnum.REJECT.name());
        record.setResult(result);
        record.setReviewer(AuthContext.operator());
        record.setOpinion(request.getOpinion());
        record.setChunkSnapshotCount(document.getChunkCount());
        record.setReviewedAt(now);
        record.setCreateTime(now);
        reviewMapper.insert(record);
        document.setReviewStatus(result);
        document.setReviewBy(record.getReviewer());
        document.setReviewTime(now);
        document.setReviewOpinion(request.getOpinion());
        documentMapper.updateById(document);
        auditService.record("DOCUMENT_REVIEW", AuditTargetTypeEnum.DOCUMENT.name(), String.valueOf(id),
                "审核 " + versionNo + " -> " + result);
        if (ReviewStatusEnum.REJECTED.matches(result)) {
            // 驳回：若 ES 中存在旧副本（曾发布后下线再改审的历史数据），事务提交后清理
            eventPublisher.publishEvent(ChunkIndexEvent.delete(id));
        }

        ReviewResultVO vo = new ReviewResultVO();
        vo.setDocumentId(String.valueOf(id));
        vo.setVersionNo(versionNo);
        vo.setResult(result);
        vo.setReviewBy(record.getReviewer());
        vo.setReviewTime(TimeUtil.format(now));
        return vo;
    }

    @Transactional(rollbackFor = Exception.class)
    public PublishResultVO publish(Long id, PublishBo request) {
        MedicalDocument document = requireDocument(id);
        if (!ReviewStatusEnum.APPROVED.matches(document.getReviewStatus())) {
            throw new BusinessException(ResultCode.REVIEW_NOT_APPROVED);
        }
        if (!DocumentStatusEnum.DRAFT.matches(document.getStatus()) && !DocumentStatusEnum.OFFLINE.matches(document.getStatus())) {
            throw new BusinessException(ResultCode.ILLEGAL_STATE_TRANSITION, "仅草稿或已下线文档可发布");
        }
        if (document.getChunkCount() == null || document.getChunkCount() <= 0) {
            throw new BusinessException(ResultCode.DOCUMENT_PARSE_FAILED, "尚无可用知识切片");
        }
        if (request != null && request.getEffectiveDate() != null)
            document.setEffectiveDate(TimeUtil.parseDate(request.getEffectiveDate()));
        if (request != null && request.getExpireDate() != null)
            document.setExpireDate(TimeUtil.parseDate(request.getExpireDate()));
        validateDates(document);
        LocalDateTime now = LocalDateTime.now();
        document.setStatus(DocumentStatusEnum.PUBLISHED.name());
        document.setPublishBy(AuthContext.operator());
        document.setPublishTime(now);
        documentMapper.updateById(document);
        Long eligibleCount = eligibleMapper.selectCount(new LambdaQueryWrapper<RagEligibleChunk>()
                .eq(RagEligibleChunk::getDocumentId, id));
        int eligible = eligibleCount == null ? 0 : eligibleCount.intValue();
        auditService.record("DOCUMENT_PUBLISH", AuditTargetTypeEnum.DOCUMENT.name(), String.valueOf(id), "发布文档，进入检索白名单");
        // 发布：事务提交后按当前合规切片刷新 ES 副本
        eventPublisher.publishEvent(ChunkIndexEvent.refresh(id));

        PublishResultVO vo = new PublishResultVO();
        vo.setDocumentId(String.valueOf(id));
        vo.setStatus(DocumentStatusEnum.PUBLISHED.name());
        vo.setPublishTime(TimeUtil.format(now));
        vo.setEligibleChunkCount(eligible);
        return vo;
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean offline(Long id, OfflineBo request) {
        MedicalDocument document = requireDocument(id);
        if (!DocumentStatusEnum.PUBLISHED.matches(document.getStatus())) {
            throw new BusinessException(ResultCode.ILLEGAL_STATE_TRANSITION, "仅已发布文档可下线");
        }
        document.setStatus(DocumentStatusEnum.OFFLINE.name());
        document.setOfflineBy(AuthContext.operator());
        document.setOfflineTime(LocalDateTime.now());
        document.setOfflineReason(request == null ? null : request.getReason());
        documentMapper.updateById(document);
        auditService.record("DOCUMENT_OFFLINE", AuditTargetTypeEnum.DOCUMENT.name(), String.valueOf(id),
                "下线文档: " + (request == null ? "" : request.getReason()));
        // 下线：事务提交后删除该文档全部 ES 副本
        eventPublisher.publishEvent(ChunkIndexEvent.delete(id));
        return true;
    }

    // ---------------- 9~11. 文件替换 / 版本 ----------------

    @Transactional(rollbackFor = Exception.class)
    public UploadResultVO replaceFile(Long id, MultipartFile file, String changeNote) {
        MedicalDocument document = requireDocument(id);
        requireNotPublished(document, "替换文件");
        KnowledgeFileService.StoredFile stored = fileService.validateAndStore(file);
        cleanupStoredFileOnRollback(stored.storagePath);
        Long duplicate = fileMapper.selectCount(new LambdaQueryWrapper<MedicalDocumentFile>()
                .eq(MedicalDocumentFile::getFileHash, stored.sha256));
        if (duplicate != null && duplicate > 0) {
            throw new BusinessException(ResultCode.FILE_DUPLICATED);
        }
        LocalDateTime now = LocalDateTime.now();
        String newVersion = nextVersion(document.getVersion());
        MedicalDocumentFile fileRow = newFileRow(id, newVersion, stored, now);
        fileMapper.insert(fileRow);
        markOldVersionsNotCurrent(id);
        document.setVersion(newVersion);
        document.setFileHash(stored.sha256);
        document.setFileType(stored.fileType);
        document.setFileSize(stored.size);
        document.setParseStatus(ParseStatusEnum.PENDING.name());
        document.setReviewStatus(ReviewStatusEnum.PENDING.name());
        document.setParseError(null);
        document.setUpdatedBy(AuthContext.operator());
        documentMapper.updateById(document);
        createVersion(document, stored.sha256, changeNote, now, "");
        MedicalDocumentParseTask task = createParseTask(id, fileRow.getId(), now);
        document.setCurrentParseTaskId(task.getId());
        documentMapper.updateById(document);
        auditService.record("DOCUMENT_REPLACE_FILE", AuditTargetTypeEnum.DOCUMENT.name(), String.valueOf(id),
                "替换文件并生成版本 " + newVersion);
        triggerParse(task.getId());

        UploadResultVO vo = new UploadResultVO();
        vo.setDocumentId(String.valueOf(id));
        vo.setFileId(String.valueOf(fileRow.getId()));
        vo.setParseTaskId(String.valueOf(task.getId()));
        vo.setVersion(newVersion);
        vo.setParseStatus(ParseStatusEnum.PENDING.name());
        vo.setReviewStatus(ReviewStatusEnum.PENDING.name());
        vo.setStatus(document.getStatus());
        vo.setFileHash(stored.sha256);
        return vo;
    }

    public List<VersionVO> versions(Long id) {
        requireDocument(id);
        List<MedicalDocumentVersion> rows = versionMapper.selectList(new LambdaQueryWrapper<MedicalDocumentVersion>()
                .eq(MedicalDocumentVersion::getDocumentId, id)
                .orderByDesc(MedicalDocumentVersion::getCreateTime));
        return rows.stream().map(v -> {
            VersionVO vo = new VersionVO();
            vo.setVersionNo(v.getVersionNo());
            vo.setTitle(v.getTitle());
            vo.setFileHash(v.getFileHash());
            vo.setChunkCount(v.getChunkCount());
            vo.setChangeNote(v.getChangeNote());
            vo.setCreatedBy(v.getCreatedBy());
            vo.setCreateTime(TimeUtil.format(v.getCreateTime()));
            vo.setCurrent(Boolean.TRUE.equals(v.getIsCurrent()));
            return vo;
        }).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> rollback(Long id, String versionNo, RollbackBo request) {
        MedicalDocument document = requireDocument(id);
        requireNotPublished(document, "版本回滚");
        MedicalDocumentVersion target = versionMapper.selectOne(new LambdaQueryWrapper<MedicalDocumentVersion>()
                .eq(MedicalDocumentVersion::getDocumentId, id)
                .eq(MedicalDocumentVersion::getVersionNo, versionNo).last("LIMIT 1"));
        if (target == null) {
            throw new BusinessException(ResultCode.VERSION_ROLLBACK_FAILED, "版本不存在: " + versionNo);
        }
        // 定位目标版本对应的原始文件：回滚必须切回同一 SHA-256 的文件指针与真实正文
        MedicalDocumentFile targetFile = fileMapper.selectOne(new LambdaQueryWrapper<MedicalDocumentFile>()
                .eq(MedicalDocumentFile::getDocumentId, id)
                .eq(MedicalDocumentFile::getFileHash, target.getFileHash())
                .orderByDesc(MedicalDocumentFile::getCreateTime).last("LIMIT 1"));
        if (targetFile == null) {
            throw new BusinessException(ResultCode.VERSION_ROLLBACK_FAILED, "目标版本原始文件不存在: " + versionNo);
        }
        String text;
        try {
            text = TextCleaner.clean(fileService.extractText(targetFile.getFileType(), targetFile.getStoragePath()));
        } catch (Exception e) {
            if (StringUtils.hasText(target.getContentSnapshot())) {
                text = TextCleaner.clean(target.getContentSnapshot());
            } else {
                throw new BusinessException(ResultCode.VERSION_ROLLBACK_FAILED, "目标版本正文不可读取，无法回滚");
            }
        }
        if (!StringUtils.hasText(text)) {
            throw new BusinessException(ResultCode.VERSION_ROLLBACK_FAILED, "目标版本正文为空，无法回滚");
        }

        LocalDateTime now = LocalDateTime.now();
        if (StringUtils.hasText(target.getTitle())) document.setTitle(target.getTitle());
        document.setSource(target.getSource());
        document.setPublisher(target.getPublisher());
        document.setSourceUrl(target.getSourceUrl());
        document.setPublishDate(target.getPublishDate());
        document.setEffectiveDate(target.getEffectiveDate());
        document.setExpireDate(target.getExpireDate());
        document.setFileHash(targetFile.getFileHash());
        document.setFileType(targetFile.getFileType());
        document.setFileSize(targetFile.getFileSize());
        document.setVersion(nextVersion(document.getVersion()));
        document.setReviewStatus(ReviewStatusEnum.PENDING.name());
        document.setUpdatedBy(AuthContext.operator());
        documentMapper.updateById(document);

        int count = parseService.rebuildChunks(document, text, parseService.defaultParams());
        document.setChunkCount(count);
        document.setParseStatus(count > 0 ? ParseStatusEnum.PARSED.name() : ParseStatusEnum.FAILED.name());
        document.setParseError(count > 0 ? null : "回滚后无可用正文，无法重新切片");
        // 解析任务指向目标文件，使详情/列表展示的文件指针与正文保持一致
        MedicalDocumentParseTask task = createParseTask(id, targetFile.getId(), now);
        task.setStatus(document.getParseStatus());
        task.setStage(count > 0 ? "DONE" : "CHUNK");
        task.setProgress(count > 0 ? 100 : 75);
        task.setChunkCount(count);
        task.setTokenTotal(text.length());
        task.setFinishTime(now);
        if (count <= 0) {
            task.setErrorMessage(document.getParseError());
        }
        taskMapper.updateById(task);
        document.setCurrentParseTaskId(task.getId());
        documentMapper.updateById(document);

        markOldVersionsNotCurrent(id);
        String note = request != null && StringUtils.hasText(request.getChangeNote())
                ? request.getChangeNote() : "回滚自 " + versionNo;
        createVersion(document, targetFile.getFileHash(), note, now, text);

        auditService.record("DOCUMENT_ROLLBACK", AuditTargetTypeEnum.DOCUMENT.name(), String.valueOf(id),
                "回滚自 " + versionNo + "，恢复文件 " + targetFile.getFileName()
                        + "，生成新版本 " + document.getVersion());
        // 回滚后按恢复的合规切片刷新 ES 检索副本
        eventPublisher.publishEvent(ChunkIndexEvent.refresh(id));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("documentId", String.valueOf(id));
        result.put("versionNo", document.getVersion());
        result.put("fromVersion", versionNo);
        result.put("chunkCount", count);
        result.put("parseStatus", document.getParseStatus());
        result.put("reviewStatus", document.getReviewStatus());
        return result;
    }

    // ---------------- 19~20 / 29. 审核列表、审核记录、标签关联 ----------------

    public PageResult<DocumentVO> reviewTodo(int pageNum, int pageSize, String categoryId) {
        int pn = Math.max(1, pageNum);
        int ps = Math.min(100, Math.max(1, pageSize));
        LambdaQueryWrapper<MedicalDocument> wrapper = new LambdaQueryWrapper<MedicalDocument>()
                .eq(MedicalDocument::getParseStatus, ParseStatusEnum.PARSED.name())
                .eq(MedicalDocument::getReviewStatus, ReviewStatusEnum.PENDING.name())
                .ne(MedicalDocument::getStatus, DocumentStatusEnum.PUBLISHED.name())
                .gt(MedicalDocument::getChunkCount, 0);
        if (StringUtils.hasText(categoryId)) {
            Long id = parseLong(categoryId);
            if (id != null) wrapper.eq(MedicalDocument::getCategoryId, id);
        }
        wrapper.orderByDesc(MedicalDocument::getCreateTime);
        IPage<MedicalDocument> result = documentMapper.selectPage(new Page<>(pn, ps), wrapper);
        return PageResult.of(toVOList(result.getRecords()), result.getTotal(), pn, ps);
    }

    public List<ReviewRecordVO> reviewRecords(Long id) {
        requireDocument(id);
        return reviewMapper.selectList(new LambdaQueryWrapper<MedicalDocumentReview>()
                        .eq(MedicalDocumentReview::getDocumentId, id)
                        .orderByDesc(MedicalDocumentReview::getCreateTime))
                .stream().map(r -> {
                    ReviewRecordVO vo = new ReviewRecordVO();
                    vo.setVersionNo(r.getVersionNo());
                    vo.setResult(r.getResult());
                    vo.setOpinion(r.getOpinion());
                    vo.setReviewer(r.getReviewer());
                    vo.setReviewTime(TimeUtil.format(r.getReviewedAt()));
                    return vo;
                }).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean setTags(Long id, DocumentTagsBo request) {
        requireDocument(id);
        List<Long> tagIds = request.getTagIds() == null ? List.of()
                : request.getTagIds().stream().map(this::parseLong).filter(java.util.Objects::nonNull)
                        .distinct().toList();
        int max = Math.max(1, properties.getTagGovernance().getMaxDocumentTags());
        if (tagIds.size() > max) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR,
                    "单篇文档标签数不能超过 " + max + " 个（当前 " + tagIds.size() + " 个）");
        }
        replaceTags(id, tagIds);
        auditService.record("DOCUMENT_SET_TAGS", AuditTargetTypeEnum.DOCUMENT.name(), String.valueOf(id),
                "设置文档标签：" + tagIds.size() + " 个");
        return true;
    }

    // ---------------- 内部辅助 ----------------

    public MedicalDocument requireDocument(Long id) {
        MedicalDocument document = id == null ? null : documentMapper.selectById(id);
        if (document == null) {
            throw new BusinessException(ResultCode.DOCUMENT_NOT_FOUND);
        }
        return document;
    }

    private void requireNotPublished(MedicalDocument document, String operation) {
        if (DocumentStatusEnum.PUBLISHED.matches(document.getStatus())) {
            throw new BusinessException(ResultCode.PUBLISHED_LOCKED, "已发布文档禁止" + operation + "，请先下线");
        }
    }

    private LambdaQueryWrapper<MedicalDocument> buildWrapper(DocumentQueryBo q) {
        LambdaQueryWrapper<MedicalDocument> w = new LambdaQueryWrapper<>();
        w.like(StringUtils.hasText(q.getTitle()), MedicalDocument::getTitle, q.getTitle());
        w.eq(StringUtils.hasText(q.getCategoryId()), MedicalDocument::getCategoryId, parseLong(q.getCategoryId()));
        w.eq(StringUtils.hasText(q.getReviewStatus()), MedicalDocument::getReviewStatus, q.getReviewStatus());
        w.eq(StringUtils.hasText(q.getStatus()), MedicalDocument::getStatus, q.getStatus());
        w.eq(StringUtils.hasText(q.getParseStatus()), MedicalDocument::getParseStatus, q.getParseStatus());
        w.like(StringUtils.hasText(q.getSource()), MedicalDocument::getSource, q.getSource());
        w.like(StringUtils.hasText(q.getPublisher()), MedicalDocument::getPublisher, q.getPublisher());
        if (StringUtils.hasText(q.getCategoryType())) {
            List<Long> ids = categoryMapper.selectList(new LambdaQueryWrapper<MedicalCategory>()
                            .eq(MedicalCategory::getCategoryType, q.getCategoryType()))
                    .stream().map(MedicalCategory::getId).toList();
            if (ids.isEmpty()) {
                w.eq(MedicalDocument::getId, -1L);
            } else {
                w.in(MedicalDocument::getCategoryId, ids);
            }
        }
        if (StringUtils.hasText(q.getTagId())) {
            Long tagId = parseLong(q.getTagId());
            List<Long> ids = documentTagMapper.selectList(new LambdaQueryWrapper<MedicalDocumentTag>()
                            .eq(MedicalDocumentTag::getTagId, tagId))
                    .stream().map(MedicalDocumentTag::getDocumentId).distinct().toList();
            if (ids.isEmpty()) {
                w.eq(MedicalDocument::getId, -1L);
            } else {
                w.in(MedicalDocument::getId, ids);
            }
        }
        if (q.isExpireSoon()) {
            LocalDate today = LocalDate.now();
            w.isNotNull(MedicalDocument::getExpireDate)
                    .ge(MedicalDocument::getExpireDate, today)
                    .le(MedicalDocument::getExpireDate, today.plusDays(properties.getExpiringSoonDays()));
        }
        LocalDateTime start = parseDateTime(q.getCreateTimeStart());
        LocalDateTime end = parseDateTime(q.getCreateTimeEnd());
        if (start != null) w.ge(MedicalDocument::getCreateTime, start);
        if (end != null) w.le(MedicalDocument::getCreateTime, end);
        return w;
    }

    private List<DocumentVO> toVOList(List<MedicalDocument> documents) {
        if (documents.isEmpty()) {
            return List.of();
        }
        Map<Long, String> categoryNames = categoryNameCache.names();
        Map<Long, MedicalDocumentFile> files = currentFiles(documents);
        List<Long> ids = documents.stream().map(MedicalDocument::getId).toList();
        for (MedicalDocumentFile f : fileMapper.selectList(new LambdaQueryWrapper<MedicalDocumentFile>()
                .in(MedicalDocumentFile::getDocumentId, ids)
                .orderByDesc(MedicalDocumentFile::getCreateTime))) {
            files.putIfAbsent(f.getDocumentId(), f);
        }
        return documents.stream().map(d -> toVO(d, categoryNames, files)).toList();
    }

    private DocumentVO toVO(MedicalDocument document) {
        Map<Long, MedicalDocumentFile> files = currentFiles(List.of(document));
        if (!files.containsKey(document.getId())) {
            MedicalDocumentFile file = fileMapper.selectOne(new LambdaQueryWrapper<MedicalDocumentFile>()
                    .eq(MedicalDocumentFile::getDocumentId, document.getId())
                    .orderByDesc(MedicalDocumentFile::getCreateTime).last("LIMIT 1"));
            if (file != null) files.put(document.getId(), file);
        }
        return toVO(document, categoryNameCache.names(), files);
    }

    /** 按当前解析任务关联的 fileId 定位真实生效文件（回滚切回旧文件后仍准确） */
    private Map<Long, MedicalDocumentFile> currentFiles(List<MedicalDocument> documents) {
        List<Long> taskIds = documents.stream().map(MedicalDocument::getCurrentParseTaskId)
                .filter(java.util.Objects::nonNull).distinct().toList();
        if (taskIds.isEmpty()) {
            return new HashMap<>();
        }
        Map<Long, Long> fileIdByTask = taskMapper.selectBatchIds(taskIds).stream()
                .filter(t -> t != null && t.getFileId() != null)
                .collect(Collectors.toMap(MedicalDocumentParseTask::getId,
                        MedicalDocumentParseTask::getFileId, (a, b) -> a));
        List<Long> fileIds = fileIdByTask.values().stream().distinct().toList();
        if (fileIds.isEmpty()) {
            return new HashMap<>();
        }
        Map<Long, MedicalDocumentFile> byId = fileMapper.selectBatchIds(fileIds).stream()
                .filter(f -> f != null && f.getId() != null)
                .collect(Collectors.toMap(MedicalDocumentFile::getId, f -> f, (a, b) -> a));
        Map<Long, MedicalDocumentFile> result = new HashMap<>();
        for (MedicalDocument d : documents) {
            Long fileId = fileIdByTask.get(d.getCurrentParseTaskId());
            if (fileId != null && byId.containsKey(fileId)) {
                result.put(d.getId(), byId.get(fileId));
            }
        }
        return result;
    }

    private DocumentVO toVO(MedicalDocument d, Map<Long, String> categoryNames,
                            Map<Long, MedicalDocumentFile> files) {
        DocumentVO vo = new DocumentVO();
        vo.setId(String.valueOf(d.getId()));
        vo.setTitle(d.getTitle());
        vo.setCategoryId(d.getCategoryId() == null ? null : String.valueOf(d.getCategoryId()));
        vo.setCategoryName(categoryNames.get(d.getCategoryId()));
        vo.setSource(d.getSource());
        vo.setPublisher(d.getPublisher());
        vo.setSourceUrl(d.getSourceUrl());
        vo.setVersion(d.getVersion());
        vo.setPublishDate(TimeUtil.format(d.getPublishDate()));
        vo.setEffectiveDate(TimeUtil.format(d.getEffectiveDate()));
        vo.setExpireDate(TimeUtil.format(d.getExpireDate()));
        vo.setReviewStatus(d.getReviewStatus());
        vo.setStatus(d.getStatus());
        vo.setParseStatus(d.getParseStatus());
        vo.setChunkCount(d.getChunkCount());
        vo.setFileSize(d.getFileSize());
        vo.setFileType(d.getFileType());
        MedicalDocumentFile file = files.get(d.getId());
        vo.setFileName(file == null ? null : file.getFileName());
        vo.setCreatedBy(d.getCreatedBy());
        vo.setCreateTime(TimeUtil.format(d.getCreateTime()));
        vo.setUpdateTime(TimeUtil.format(d.getUpdateTime()));
        vo.setReviewBy(d.getReviewBy());
        vo.setReviewTime(TimeUtil.format(d.getReviewTime()));
        return vo;
    }

    private MedicalDocumentFile newFileRow(Long documentId, String versionNo,
                                          KnowledgeFileService.StoredFile stored, LocalDateTime now) {
        MedicalDocumentFile row = new MedicalDocumentFile();
        row.setDocumentId(documentId);
        row.setVersionNo(versionNo);
        row.setFileName(stored.originalName);
        row.setFileType(stored.fileType);
        row.setMimeType(stored.mimeType);
        row.setFileSize(stored.size);
        row.setFileHash(stored.sha256);
        row.setStorageType(properties.getUpload().getStorage().equalsIgnoreCase("minio") ? "MINIO" : "LOCAL");
        row.setStoragePath(stored.storagePath);
        row.setParseStatus(ParseStatusEnum.PENDING.name());
        row.setUploadedBy(AuthContext.operator());
        row.setCreateTime(now);
        row.setUpdateTime(now);
        return row;
    }

    private void createVersion(MedicalDocument document, String fileHash, String changeNote,
                               LocalDateTime now, String contentSnapshot) {
        MedicalDocumentVersion version = new MedicalDocumentVersion();
        version.setDocumentId(document.getId());
        version.setVersionNo(document.getVersion());
        version.setTitle(document.getTitle());
        version.setContentSnapshot(contentSnapshot == null ? "" : contentSnapshot);
        version.setSource(document.getSource());
        version.setPublisher(document.getPublisher());
        version.setSourceUrl(document.getSourceUrl());
        version.setPublishDate(document.getPublishDate());
        version.setEffectiveDate(document.getEffectiveDate());
        version.setExpireDate(document.getExpireDate());
        version.setChangeNote(changeNote);
        version.setCreatedBy(AuthContext.operator());
        version.setFileHash(fileHash);
        version.setChunkCount(document.getChunkCount());
        version.setIsCurrent(true);
        version.setCreateTime(now);
        version.setUpdateTime(now);
        versionMapper.insert(version);
    }

    private void markOldVersionsNotCurrent(Long documentId) {
        MedicalDocumentVersion patch = new MedicalDocumentVersion();
        patch.setIsCurrent(false);
        versionMapper.update(patch, new LambdaUpdateWrapper<MedicalDocumentVersion>()
                .eq(MedicalDocumentVersion::getDocumentId, documentId)
                .eq(MedicalDocumentVersion::getIsCurrent, true));
    }

    private MedicalDocumentParseTask createParseTask(Long documentId, Long fileId, LocalDateTime now) {
        MedicalDocumentParseTask task = new MedicalDocumentParseTask();
        task.setDocumentId(documentId);
        task.setFileId(fileId);
        task.setStatus(ParseStatusEnum.PENDING.name());
        task.setStage("UPLOADED");
        task.setProgress(0);
        task.setRetryCount(0);
        task.setMaxRetry(properties.getParse().getMaxRetry());
        task.setChunkCount(0);
        task.setTokenTotal(0);
        task.setCreateTime(now);
        task.setUpdateTime(now);
        taskMapper.insert(task);
        return task;
    }

    private void replaceTags(Long documentId, List<Long> tagIds) {
        documentTagMapper.delete(new LambdaUpdateWrapper<MedicalDocumentTag>()
                .eq(MedicalDocumentTag::getDocumentId, documentId));
        for (Long tagId : tagIds) {
            if (tagMapper.selectById(tagId) == null) {
                continue;
            }
            MedicalDocumentTag relation = new MedicalDocumentTag();
            relation.setDocumentId(documentId);
            relation.setTagId(tagId);
            relation.setCreateTime(LocalDateTime.now());
            documentTagMapper.insert(relation);
        }
    }

    /**
     * 事务回滚时清理本次已落盘的原始文件（CR-012）。
     * store() 按内容 hash 去重，因此回滚后先查 storage_path 是否仍被既有文档引用，避免误删共享对象。
     */
    private void cleanupStoredFileOnRollback(String storagePath) {
        if (!StringUtils.hasText(storagePath)
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != TransactionSynchronization.STATUS_ROLLED_BACK) {
                    return;
                }
                try {
                    Long refs = fileMapper.selectCount(new LambdaQueryWrapper<MedicalDocumentFile>()
                            .eq(MedicalDocumentFile::getStoragePath, storagePath));
                    if (refs != null && refs > 0) {
                        return;
                    }
                    String storageType = storagePath.startsWith("minio://") ? "MINIO" : "LOCAL";
                    if (!fileService.deleteStoredFile(storageType, storagePath)) {
                        log.warn("事务回滚后清理文件失败，需运维处理: {}", storagePath);
                    }
                } catch (Exception e) {
                    log.warn("事务回滚后清理文件 {} 出错: {}", storagePath, e.getMessage());
                }
            }
        });
    }

    private void triggerParse(Long taskId) {
        Runnable action = () -> {
            try {
                if (properties.getParse().isAsync()) {
                    parseService.runAsync(taskId);
                } else {
                    parseService.execute(taskId);
                }
            } catch (Exception e) {
                // afterCommit 阶段事务已提交：不能让异常冒泡成接口 500，且必须标记任务失败以便重试（CR-015）
                log.error("触发解析任务 {} 失败: {}", taskId, e.getMessage());
                markParseTaskFailed(taskId, "触发解析失败: " + e.getMessage());
            }
        };
        // 异步解析线程必须在当前事务提交后启动，否则可能先于 INSERT 提交读到空任务而永久 PENDING
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    /** 触发失败时把任务置为 FAILED，避免任务停在 PENDING 且没有任何重试入口。 */
    private void markParseTaskFailed(Long taskId, String message) {
        try {
            MedicalDocumentParseTask patch = new MedicalDocumentParseTask();
            patch.setId(taskId);
            patch.setStatus(ParseStatusEnum.FAILED.name());
            patch.setStage("UPLOADED");
            patch.setErrorMessage(message == null ? null : message.substring(0, Math.min(message.length(), 500)));
            patch.setFinishTime(LocalDateTime.now());
            patch.setUpdateTime(LocalDateTime.now());
            taskMapper.updateById(patch);
        } catch (Exception e) {
            log.error("标记解析任务 {} 失败状态时出错: {}", taskId, e.getMessage());
        }
    }

    private String concatChunks(Long documentId) {
        return chunkMapper.selectList(new LambdaQueryWrapper<MedicalChunk>()
                        .eq(MedicalChunk::getDocumentId, documentId)
                        .orderByAsc(MedicalChunk::getChunkIndex))
                .stream().map(c -> c.getContent() == null ? "" : c.getContent())
                .collect(Collectors.joining("\n"));
    }

    private String nextVersion(String current) {
        if (current == null || !current.matches("v\\d+\\.\\d+")) {
            return "v1.1";
        }
        String[] parts = current.substring(1).split("\\.");
        return "v" + parts[0] + "." + (Integer.parseInt(parts[1]) + 1);
    }

    private void validateDates(MedicalDocument document) {
        LocalDate effective = document.getEffectiveDate();
        LocalDate expire = document.getExpireDate();
        if (effective != null && expire != null && expire.isBefore(effective)) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "失效日期不得早于生效日期");
        }
    }

    private List<Long> parseTagIds(String csv) {
        if (!StringUtils.hasText(csv)) {
            return List.of();
        }
        return Arrays.stream(csv.split(",")).map(this::parseLong)
                .filter(java.util.Objects::nonNull).toList();
    }

    private Long parseLong(String value) {
        try {
            return value == null || value.isBlank() ? null : Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private LocalDateTime parseDateTime(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.trim(), TimeUtil.DATETIME);
        } catch (Exception e) {
            try {
                return TimeUtil.parseDate(value.trim()).atStartOfDay();
            } catch (Exception ignored) {
                return null;
            }
        }
    }
}
