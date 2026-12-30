package com.medical.service.impl;


import com.medical.service.CategoryService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.medical.common.BusinessException;
import com.medical.common.PageResult;
import com.medical.common.ResultCode;
import com.medical.config.EventIndexProperties;
import com.medical.config.QaProperties;
import com.medical.rag.es.EsEventClient;
import com.medical.rag.es.EventDocFactory;
import lombok.extern.slf4j.Slf4j;
import com.medical.entity.MedicalChunk;
import com.medical.entity.MedicalDocument;
import com.medical.entity.RagEligibleChunk;
import com.medical.mapper.MedicalCategoryMapper;
import com.medical.mapper.MedicalChunkMapper;
import com.medical.mapper.MedicalDocumentMapper;
import com.medical.mapper.RagEligibleChunkMapper;
import com.medical.utils.TimeUtil;
import com.medical.vo.CategoryTreeVO;
import com.medical.vo.PublicDocumentVO;
import com.medical.vo.PublicSearchVO;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import com.medical.service.PublicKnowledgeService;

import com.medical.common.enums.EnableStatusEnum;
import com.medical.common.enums.DocumentStatusEnum;
import com.medical.common.enums.ReviewStatusEnum;
import jakarta.annotation.Resource;
/**
 * C 端公开只读接口（接口设计 2.16）：只返回审核通过、已发布、有效期内且启用的知识。
 * 数据走 v_rag_eligible_chunks 白名单视图，不返回草稿/驳回/下线/过期内容与解析日志。
 */
@Service
@Slf4j
public class PublicKnowledgeServiceImpl implements PublicKnowledgeService {

    @Resource
    public MedicalDocumentMapper documentMapper;
    @Resource
    public MedicalChunkMapper chunkMapper;
    @Resource
    public MedicalCategoryMapper categoryMapper;
    @Resource
    public RagEligibleChunkMapper eligibleMapper;
    @Resource
    public CategoryService categoryService;
    @Resource
    public QaProperties qaProperties;
    @Resource
    public EsEventClient eventClient;
    @Resource
    public EventDocFactory eventDocFactory;
    @Resource
    public EventIndexProperties eventProperties;

    public List<CategoryTreeVO> categories(String categoryType) {
        return categoryService.tree(categoryType, true);
    }

    public PublicDocumentVO document(Long id) {
        MedicalDocument document = id == null ? null : documentMapper.selectById(id);
        if (document == null || !DocumentStatusEnum.PUBLISHED.matches(document.getStatus())
                || !ReviewStatusEnum.APPROVED.matches(document.getReviewStatus()) || !inEffectivePeriod(document)) {
            throw new BusinessException(ResultCode.DOCUMENT_NOT_FOUND);
        }
        PublicDocumentVO vo = new PublicDocumentVO();
        vo.setId(String.valueOf(document.getId()));
        vo.setTitle(document.getTitle());
        vo.setCategoryId(document.getCategoryId() == null ? null : String.valueOf(document.getCategoryId()));
        vo.setSource(document.getSource());
        vo.setPublisher(document.getPublisher());
        vo.setSourceUrl(document.getSourceUrl());
        vo.setVersion(document.getVersion());
        vo.setPublishDate(TimeUtil.format(document.getPublishDate()));
        vo.setEffectiveDate(TimeUtil.format(document.getEffectiveDate()));
        vo.setExpireDate(TimeUtil.format(document.getExpireDate()));
        vo.setDisclaimer(qaProperties.getDisclaimer());
        List<PublicDocumentVO.PublicChunk> chunks = new ArrayList<>();
        for (MedicalChunk chunk : chunkMapper.selectList(new LambdaQueryWrapper<MedicalChunk>()
                .eq(MedicalChunk::getDocumentId, id)
                .eq(MedicalChunk::getStatus, EnableStatusEnum.ENABLED.name())
                .orderByAsc(MedicalChunk::getChunkIndex))) {
            PublicDocumentVO.PublicChunk item = new PublicDocumentVO.PublicChunk();
            item.setId(String.valueOf(chunk.getId()));
            item.setChunkIndex(chunk.getChunkIndex());
            item.setTitle(chunk.getTitle());
            item.setContent(chunk.getContent());
            item.setSectionPath(chunk.getSectionPath());
            item.setSourcePage(chunk.getSourcePage());
            item.setTokenCount(chunk.getTokenCount());
            chunks.add(item);
        }
        vo.setChunks(chunks);
        return vo;
    }

    public PageResult<PublicSearchVO> search(String keyword, String categoryType,
                                             int pageNum, int pageSize) {
        long start = System.currentTimeMillis();
        int pn = Math.max(1, pageNum);
        int ps = Math.min(100, Math.max(1, pageSize));
        int hitTotal = 0;
        int returned = 0;
        try {
            if (!StringUtils.hasText(keyword)) {
                throw new BusinessException(ResultCode.PARAM_INVALID, "keyword 不能为空");
            }
            String kw = keyword.trim();
            String type = StringUtils.hasText(categoryType) ? categoryType.trim() : null;
            hitTotal = (int) Math.min(Integer.MAX_VALUE, eligibleMapper.countPublicSearch(kw, type));
            int from = Math.min((pn - 1) * ps, hitTotal);
            if (from >= hitTotal) {
                return PageResult.of(List.of(), hitTotal, pn, ps);
            }
            List<RagEligibleChunk> rows = eligibleMapper.searchPublicPage(kw, type, ps, from);
            List<PublicSearchVO> records = rows.stream().map(r -> {
                PublicSearchVO vo = new PublicSearchVO();
                vo.setId(String.valueOf(r.getChunkId()));
                vo.setDocumentId(String.valueOf(r.getDocumentId()));
                vo.setDocumentTitle(r.getDocumentTitle());
                vo.setChunkTitle(r.getChunkTitle());
                String content = r.getContent();
                vo.setContentPreview(content == null ? null : content.substring(0, Math.min(200, content.length())));
                vo.setSectionPath(r.getSectionPath());
                vo.setSourcePage(r.getSourcePage());
                vo.setPublisher(r.getPublisher());
                vo.setVersion(r.getVersion());
                vo.setSourceUrl(r.getSourceUrl());
                vo.setCategoryId(r.getCategoryId() == null ? null : String.valueOf(r.getCategoryId()));
                vo.setDisclaimer(qaProperties.getDisclaimer());
                return vo;
            }).toList();
            returned = records.size();
            return PageResult.of(records, hitTotal, pn, ps);
        } finally {
            // 全量搜索事件异步写入 ES（含零命中/低命中），为后台提供采集方向，不写 PostgreSQL
            try {
                eventClient.publish(eventProperties.getSearchWriteAlias(),
                        eventDocFactory.searchEvent(keyword, categoryType, pn, ps,
                                hitTotal, returned, System.currentTimeMillis() - start));
            } catch (Exception e) {
                log.warn("搜索事件 ES 埋点跳过: {}", e.getMessage());
            }
        }
    }

    private boolean inEffectivePeriod(MedicalDocument document) {
        LocalDate today = LocalDate.now();
        LocalDate effective = document.getEffectiveDate();
        LocalDate expire = document.getExpireDate();
        return (effective == null || !effective.isAfter(today))
                && (expire == null || !expire.isBefore(today));
    }
}
