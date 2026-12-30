package com.medical.knowledge.impl;


import com.medical.knowledge.KnowledgeFileService;
import com.medical.rag.es.ChunkIndexEvent;
import org.springframework.transaction.annotation.Transactional;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.config.KnowledgeProperties;
import com.medical.entity.MedicalChunk;
import com.medical.entity.MedicalDocument;
import com.medical.entity.MedicalDocumentFile;
import com.medical.entity.MedicalDocumentParseTask;
import com.medical.entity.MedicalDocumentVersion;
import com.medical.mapper.MedicalChunkMapper;
import com.medical.mapper.MedicalDocumentFileMapper;
import com.medical.mapper.MedicalDocumentMapper;
import com.medical.mapper.MedicalDocumentParseTaskMapper;
import com.medical.mapper.MedicalDocumentVersionMapper;
import com.medical.utils.HashUtil;
import com.medical.utils.TextCleaner;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import com.medical.knowledge.DocumentParseService;

import com.medical.common.enums.EnableStatusEnum;
import com.medical.common.enums.ParseStatusEnum;
import jakarta.annotation.Resource;
/**
 * 文档解析流水线（需求 8 章）：上传 → 类型检查 → 解析 → 清洗 → 结构化提取 → 知识切片。
 * 解析任务状态机 PENDING → PARSING → PARSED / FAILED；终态同步回写文档与文件。
 */
@Service
@Slf4j
public class DocumentParseServiceImpl implements DocumentParseService {

    private static final Pattern SECTION_TITLE = Pattern.compile(
            "^(第[一二三四五六七八九十百\\d]+[章节篇节]|\\d+(\\.\\d+){0,3}|[一二三四五六七八九十]+、).{0,60}$");

    @Resource
    public MedicalDocumentMapper documentMapper;
    @Resource
    public MedicalDocumentFileMapper fileMapper;
    @Resource
    public MedicalDocumentParseTaskMapper taskMapper;
    @Resource
    public MedicalChunkMapper chunkMapper;
    @Resource
    public MedicalDocumentVersionMapper versionMapper;
    @Resource
    public KnowledgeFileService fileService;
    @Resource
    public KnowledgeProperties properties;
    @Resource
    public ObjectMapper objectMapper;
    @Resource
    public ApplicationEventPublisher eventPublisher;

    /** 异步入口：由 DocumentService 调用，通过 Spring 代理进入 parseTaskExecutor */
    @Async("parseTaskExecutor")
    public void runAsync(Long taskId) {
        execute(taskId);
    }

    /** 解析主流程（同步执行体，retry 或 parse.async=false 时直接调用） */
    @Transactional(rollbackFor = Exception.class)
    public void execute(Long taskId) {
        MedicalDocumentParseTask task = taskMapper.selectById(taskId);
        if (task == null || ParseStatusEnum.PARSED.matches(task.getStatus())) {
            return;
        }
        MedicalDocument document = documentMapper.selectById(task.getDocumentId());
        MedicalDocumentFile file = fileMapper.selectById(task.getFileId());
        if (document == null || file == null) {
            fail(task, null, null, "关联的文档或文件不存在");
            return;
        }
        try {
            stage(task, "TYPE_CHECK", 10);
            String raw = fileService.extractText(file.getFileType(), file.getStoragePath());
            stage(task, "CLEAN", 35);
            String cleaned = TextCleaner.clean(raw);
            if (cleaned.isBlank()) {
                throw new IllegalStateException("解析结果为空，无法生成知识切片");
            }
            stage(task, "EXTRACT", 55);
            stage(task, "CHUNK", 75);
            int chunkCount = rebuildChunks(document, cleaned, defaultParams());
            int tokenTotal = chunkCount == 0 ? 0 : sumTokens(document.getId());

            task.setStatus(ParseStatusEnum.PARSED.name());
            task.setStage("DONE");
            task.setProgress(100);
            task.setChunkCount(chunkCount);
            task.setTokenTotal(tokenTotal);
            task.setErrorMessage(null);
            task.setFinishTime(LocalDateTime.now());
            taskMapper.updateById(task);

            document.setParseStatus(ParseStatusEnum.PARSED.name());
            document.setChunkCount(chunkCount);
            document.setParseError(null);
            document.setCurrentParseTaskId(task.getId());
            documentMapper.updateById(document);
            file.setParseStatus(ParseStatusEnum.PARSED.name());
            file.setParseError(null);
            fileMapper.updateById(file);
            updateCurrentVersion(document.getId(), chunkCount, cleaned);
            // 解析完成后按合规切片刷新 ES 副本，保证新文档/替换文件可被检索
            eventPublisher.publishEvent(ChunkIndexEvent.refresh(document.getId()));
        } catch (Exception e) {
            log.warn("解析任务 {} 失败: {}", taskId, e.getMessage());
            fail(task, document, file, safeMessage(e));
        }
    }

    /** 重新切片：删除旧切片（级联清理向量行），按章节优先生成新切片并重置 embedding_status */
    @Transactional(rollbackFor = Exception.class)
    public int rebuildChunks(MedicalDocument document, String text, ChunkParams params) {
        chunkMapper.delete(new LambdaQueryWrapper<MedicalChunk>()
                .eq(MedicalChunk::getDocumentId, document.getId()));
        List<Piece> pieces = split(text, params);
        LocalDateTime now = LocalDateTime.now();
        int index = 0;
        for (Piece piece : pieces) {
            MedicalChunk chunk = new MedicalChunk();
            chunk.setDocumentId(document.getId());
            chunk.setChunkIndex(index);
            chunk.setTitle(piece.section);
            chunk.setContent(piece.text);
            chunk.setTokenCount(piece.text.length());
            chunk.setOverlapTokenCount(piece.overlap);
            chunk.setSectionPath(piece.section);
            chunk.setContextMeta(contextMeta(document.getTitle(), piece.section));
            chunk.setContentHash(HashUtil.sha256(piece.text));
            chunk.setEmbeddingStatus("NOT_INDEXED");
            chunk.setSourcePage("P" + (index + 1));
            chunk.setStatus(EnableStatusEnum.ENABLED.name());
            chunk.setCreateTime(now);
            chunk.setUpdateTime(now);
            chunkMapper.insert(chunk);
            index++;
        }
        return index;
    }

    public ChunkParams defaultParams() {
        ChunkParams params = new ChunkParams();
        params.minTokens = properties.getChunk().getMinTokens();
        params.maxTokens = properties.getChunk().getMaxTokens();
        params.overlapTokens = properties.getChunk().getOverlapTokens();
        params.splitBySection = properties.getChunk().isSplitBySection();
        return params;
    }

    private void stage(MedicalDocumentParseTask task, String stage, int progress) {
        task.setStatus(ParseStatusEnum.PARSING.name());
        task.setStage(stage);
        task.setProgress(progress);
        if (task.getStartTime() == null) {
            task.setStartTime(LocalDateTime.now());
        }
        taskMapper.updateById(task);
    }

    private void fail(MedicalDocumentParseTask task, MedicalDocument document,
                      MedicalDocumentFile file, String message) {
        task.setStatus(ParseStatusEnum.FAILED.name());
        task.setErrorMessage(message);
        task.setFinishTime(LocalDateTime.now());
        taskMapper.updateById(task);
        if (document != null) {
            document.setParseStatus(ParseStatusEnum.FAILED.name());
            document.setParseError(message);
            documentMapper.updateById(document);
        }
        if (file != null) {
            file.setParseStatus(ParseStatusEnum.FAILED.name());
            file.setParseError(message);
            fileMapper.updateById(file);
        }
    }

    /** 回填当前版本的切片数与真实正文快照，供后续版本回滚还原 */
    private void updateCurrentVersion(Long documentId, int count, String contentSnapshot) {
        MedicalDocumentVersion current = versionMapper.selectOne(new LambdaQueryWrapper<MedicalDocumentVersion>()
                .eq(MedicalDocumentVersion::getDocumentId, documentId)
                .eq(MedicalDocumentVersion::getIsCurrent, true).last("LIMIT 1"));
        if (current != null) {
            current.setChunkCount(count);
            current.setContentSnapshot(contentSnapshot);
            versionMapper.updateById(current);
        }
    }

    private int sumTokens(Long documentId) {
        List<MedicalChunk> chunks = chunkMapper.selectList(new LambdaQueryWrapper<MedicalChunk>()
                .eq(MedicalChunk::getDocumentId, documentId));
        return chunks.stream().mapToInt(c -> c.getTokenCount() == null ? 0 : c.getTokenCount()).sum();
    }

    /** 按章节优先、段落聚合、句子边界切分，相邻切片保留重叠 */
    private List<Piece> split(String text, ChunkParams params) {
        List<Piece> pieces = new ArrayList<>();
        String section = "全文";
        StringBuilder buffer = new StringBuilder();
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (SECTION_TITLE.matcher(trimmed).matches()) {
                if (buffer.length() > 0) {
                    appendPieces(pieces, buffer.toString(), section, params);
                    buffer.setLength(0);
                }
                section = trimmed.length() > 120 ? trimmed.substring(0, 120) : trimmed;
                continue;
            }
            if (buffer.length() + trimmed.length() > params.maxTokens) {
                appendPieces(pieces, buffer.toString(), section, params);
                buffer.setLength(0);
            }
            buffer.append(trimmed).append('\n');
        }
        if (buffer.length() > 0) {
            appendPieces(pieces, buffer.toString(), section, params);
        }
        return pieces;
    }

    private void appendPieces(List<Piece> out, String content, String section, ChunkParams params) {
        String s = content.trim();
        if (s.isEmpty()) {
            return;
        }
        int start = 0;
        while (start < s.length()) {
            int end = Math.min(start + params.maxTokens, s.length());
            if (end < s.length()) {
                int cut = Math.max(s.lastIndexOf('。', end), s.lastIndexOf('；', end));
                if (cut > start + params.minTokens / 2) {
                    end = cut + 1;
                }
            }
            String piece = s.substring(start, end).trim();
            int overlap = 0;
            if (!out.isEmpty()) {
                overlap = Math.min(params.overlapTokens, Math.min(piece.length(), s.length() - start));
            }
            if (!piece.isEmpty()) {
                out.add(new Piece(piece, section, overlap));
            }
            if (end >= s.length()) {
                break;
            }
            start = Math.max(start + 1, end - params.overlapTokens);
        }
    }

    private String contextMeta(String documentTitle, String section) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("scope", documentTitle == null ? "健康科普" : documentTitle);
        meta.put("contraindication", "不适用于个体化诊疗、处方用药判断");
        meta.put("evidenceLevel", "科普资料");
        meta.put("keywords", List.of(section, documentTitle == null ? "健康科普" : documentTitle));
        try {
            return objectMapper.writeValueAsString(meta);
        } catch (Exception e) {
            return "{}";
        }
    }

    private String safeMessage(Exception e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return message.length() > 1000 ? message.substring(0, 1000) : message;
    }

    private static class Piece {
        final String text;
        final String section;
        final int overlap;

        Piece(String text, String section, int overlap) {
            this.text = text;
            this.section = section;
            this.overlap = overlap;
        }
    }
}
