package com.medical.service.impl;


import com.medical.service.AuditService;
import com.medical.service.DocumentService;
import com.medical.utils.HashUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.common.BusinessException;
import com.medical.common.PageResult;
import com.medical.common.ResultCode;
import com.medical.config.KnowledgeProperties;
import com.medical.bo.ChunkRebuildBo;
import com.medical.bo.ChunkStatusBo;
import com.medical.bo.ChunkUpdateBo;
import com.medical.entity.MedicalChunk;
import com.medical.entity.MedicalDocument;
import com.medical.entity.MedicalDocumentFile;
import com.medical.knowledge.DocumentParseService;
import com.medical.knowledge.KnowledgeFileService;
import com.medical.mapper.MedicalChunkMapper;
import com.medical.mapper.MedicalDocumentFileMapper;
import com.medical.mapper.MedicalDocumentMapper;
import com.medical.rag.es.ChunkIndexEvent;
import com.medical.utils.TextCleaner;
import com.medical.utils.TimeUtil;
import com.medical.vo.ChunkVO;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import com.medical.service.ChunkService;

import com.medical.common.enums.EnableStatusEnum;
import com.medical.common.enums.DocumentStatusEnum;
import com.medical.common.enums.ParseStatusEnum;
import com.medical.common.enums.AuditTargetTypeEnum;
import jakarta.annotation.Resource;
/** 知识切片业务（接口设计 2.11）：分页、重建、编辑、启停。 */
@Service
public class ChunkServiceImpl implements ChunkService {

    @Resource
    public MedicalChunkMapper chunkMapper;
    @Resource
    public MedicalDocumentMapper documentMapper;
    @Resource
    public MedicalDocumentFileMapper fileMapper;
    @Resource
    public DocumentService documentService;
    @Resource
    public DocumentParseService parseService;
    @Resource
    public KnowledgeFileService fileService;
    @Resource
    public AuditService auditService;
    @Resource
    public KnowledgeProperties properties;
    @Resource
    public ObjectMapper objectMapper;
    /** 索引同步事件发布器：事务提交后由 EsSyncService 刷新 ES 副本 */
    @Resource
    public ApplicationEventPublisher eventPublisher;

    public PageResult<ChunkVO> page(Long documentId, String status, int pageNum, int pageSize) {
        documentService.requireDocument(documentId);
        int pn = Math.max(1, pageNum);
        int ps = Math.min(100, Math.max(1, pageSize));
        LambdaQueryWrapper<MedicalChunk> wrapper = new LambdaQueryWrapper<MedicalChunk>()
                .eq(MedicalChunk::getDocumentId, documentId)
                .eq(StringUtils.hasText(status), MedicalChunk::getStatus, status)
                .orderByAsc(MedicalChunk::getChunkIndex);
        IPage<MedicalChunk> result = chunkMapper.selectPage(new Page<>(pn, ps), wrapper);
        return PageResult.of(result.getRecords().stream().map(this::toVO).toList(),
                result.getTotal(), pn, ps);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> rebuild(Long documentId, ChunkRebuildBo request) {
        MedicalDocument document = documentService.requireDocument(documentId);
        requireNotPublished(document, "重新切片");
        DocumentParseService.ChunkParams params = parseService.defaultParams();
        if (request != null && request.getMinTokens() != null) params.minTokens = request.getMinTokens();
        if (request != null && request.getMaxTokens() != null) params.maxTokens = request.getMaxTokens();
        if (request != null && request.getOverlapTokens() != null) params.overlapTokens = request.getOverlapTokens();
        if (request != null && request.getSplitBySection() != null) params.splitBySection = request.getSplitBySection();
        validateParams(params);
        String text = sourceText(document);
        if (!StringUtils.hasText(text)) {
            throw new BusinessException(ResultCode.DOCUMENT_PARSE_FAILED, "无可切片的正文内容");
        }
        int count = parseService.rebuildChunks(document, TextCleaner.clean(text), params);
        document.setChunkCount(count);
        document.setParseStatus(count > 0 ? ParseStatusEnum.PARSED.name() : ParseStatusEnum.FAILED.name());
        document.setParseError(count > 0 ? null : "重新切片未产生有效切片");
        documentMapper.updateById(document);
        auditService.record("CHUNK_REBUILD", AuditTargetTypeEnum.DOCUMENT.name(), String.valueOf(documentId),
                "重建切片 " + count + " 条，参数 " + params.minTokens + "/" + params.maxTokens + "/" + params.overlapTokens);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("documentId", String.valueOf(documentId));
        result.put("chunkCount", count);
        result.put("minTokens", params.minTokens);
        result.put("maxTokens", params.maxTokens);
        result.put("overlapTokens", params.overlapTokens);
        result.put("splitBySection", params.splitBySection);
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public ChunkVO update(Long chunkId, ChunkUpdateBo request) {
        MedicalChunk chunk = requireChunk(chunkId);
        MedicalDocument document = documentService.requireDocument(chunk.getDocumentId());
        requireNotPublished(document, "编辑切片");
        if (request.getTitle() != null) chunk.setTitle(request.getTitle());
        if (request.getContent() != null) chunk.setContent(request.getContent());
        if (request.getContextMeta() != null) {
            try {
                chunk.setContextMeta(objectMapper.writeValueAsString(request.getContextMeta()));
            } catch (Exception e) {
                throw new BusinessException(ResultCode.PARAM_INVALID, "contextMeta 不是合法对象");
            }
        }
        if (request.getSourcePage() != null) chunk.setSourcePage(request.getSourcePage());
        if (StringUtils.hasText(chunk.getContent())) {
            chunk.setTokenCount(chunk.getContent().length());
            chunk.setContentHash(HashUtil.sha256(chunk.getContent()));
        }
        chunk.setEmbeddingStatus("NOT_INDEXED");
        chunk.setIndexedTime(null);
        chunkMapper.updateById(chunk);
        auditService.record("CHUNK_UPDATE", AuditTargetTypeEnum.CHUNK.name(), String.valueOf(chunkId), "编辑切片并重算 content_hash");
        eventPublisher.publishEvent(ChunkIndexEvent.refresh(chunk.getDocumentId()));
        return toVO(chunk);
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean changeStatus(Long chunkId, ChunkStatusBo request) {
        MedicalChunk chunk = requireChunk(chunkId);
        String status = request == null ? null : request.getStatus();
        if (!EnableStatusEnum.ENABLED.matches(status) && !EnableStatusEnum.DISABLED.matches(status)) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "status 只能是 ENABLED 或 DISABLED");
        }
        chunk.setStatus(status);
        chunkMapper.updateById(chunk);
        auditService.record("CHUNK_STATUS", AuditTargetTypeEnum.CHUNK.name(), String.valueOf(chunkId), "切片状态 -> " + status);
        // 切片启停会影响白名单（DISABLED 不在 v_rag_eligible_chunks 内）：提交后刷新该文档 ES 副本
        eventPublisher.publishEvent(ChunkIndexEvent.refresh(chunk.getDocumentId()));
        return true;
    }

    public ChunkVO toVO(MedicalChunk chunk) {
        ChunkVO vo = new ChunkVO();
        vo.setId(String.valueOf(chunk.getId()));
        vo.setChunkIndex(chunk.getChunkIndex());
        vo.setTitle(chunk.getTitle());
        vo.setContent(chunk.getContent());
        String content = chunk.getContent();
        vo.setContentPreview(content == null ? null : content.substring(0, Math.min(200, content.length())));
        vo.setTokenCount(chunk.getTokenCount());
        vo.setOverlapTokenCount(chunk.getOverlapTokenCount());
        vo.setSectionPath(chunk.getSectionPath());
        vo.setContextMeta(parseMeta(chunk.getContextMeta()));
        vo.setSourcePage(chunk.getSourcePage());
        vo.setStatus(chunk.getStatus());
        vo.setContentHash(chunk.getContentHash());
        vo.setEmbeddingStatus(chunk.getEmbeddingStatus());
        vo.setCreateTime(TimeUtil.format(chunk.getCreateTime()));
        return vo;
    }

    private Map<String, Object> parseMeta(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (IOException e) {
            return null;
        }
    }

    private MedicalChunk requireChunk(Long id) {
        MedicalChunk chunk = id == null ? null : chunkMapper.selectById(id);
        if (chunk == null) {
            throw new BusinessException(ResultCode.CHUNK_NOT_FOUND);
        }
        return chunk;
    }

    private void requireNotPublished(MedicalDocument document, String operation) {
        if (DocumentStatusEnum.PUBLISHED.matches(document.getStatus())) {
            throw new BusinessException(ResultCode.PUBLISHED_LOCKED, "已发布文档禁止" + operation + "，请先下线");
        }
    }

    private void validateParams(DocumentParseService.ChunkParams p) {
        if (p.minTokens < 500 || p.minTokens > 800 || p.maxTokens < 500 || p.maxTokens > 800
                || p.maxTokens < p.minTokens || p.overlapTokens < 80 || p.overlapTokens > 120) {
            throw new BusinessException(ResultCode.CHUNK_PARAM_INVALID,
                    "切片参数需满足 500<=min<=max<=800、80<=overlap<=120");
        }
    }

    /** 优先用现有切片拼接正文，无切片时回退到原始文件解析 */
    private String sourceText(MedicalDocument document) {
        String text = chunkMapper.selectList(new LambdaQueryWrapper<MedicalChunk>()
                        .eq(MedicalChunk::getDocumentId, document.getId())
                        .orderByAsc(MedicalChunk::getChunkIndex))
                .stream().map(c -> c.getContent() == null ? "" : c.getContent())
                .collect(Collectors.joining("\n"));
        if (StringUtils.hasText(text)) {
            return text;
        }
        MedicalDocumentFile file = fileMapper.selectOne(new LambdaQueryWrapper<MedicalDocumentFile>()
                .eq(MedicalDocumentFile::getDocumentId, document.getId())
                .orderByDesc(MedicalDocumentFile::getCreateTime).last("LIMIT 1"));
        if (file == null) {
            return "";
        }
        try {
            return fileService.extractText(file.getFileType(), file.getStoragePath());
        } catch (IOException e) {
            return "";
        }
    }
}
