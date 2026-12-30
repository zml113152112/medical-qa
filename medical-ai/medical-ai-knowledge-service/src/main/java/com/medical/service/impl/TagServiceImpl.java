package com.medical.service.impl;


import com.medical.service.AuditService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.medical.common.BusinessException;
import com.medical.common.PageResult;
import com.medical.common.ResultCode;
import com.medical.bo.TagBo;
import com.medical.bo.TagListQueryBo;
import com.medical.entity.MedicalDocumentTag;
import com.medical.entity.MedicalTag;
import com.medical.mapper.MedicalDocumentTagMapper;
import com.medical.mapper.MedicalTagMapper;
import com.medical.config.KnowledgeProperties;
import com.medical.utils.TagNameNormalizer;
import com.medical.utils.TimeUtil;
import com.medical.vo.TagHotVO;
import com.medical.vo.TagStatsVO;
import com.medical.vo.TagVO;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import com.medical.service.TagService;

import com.medical.common.enums.AuditTargetTypeEnum;
import jakarta.annotation.Resource;
/** 标签管理（接口设计 2.14）：列表、新增、修改、删除。 */
@Service
public class TagServiceImpl implements TagService {

    @Resource
    public MedicalTagMapper tagMapper;
    @Resource
    public MedicalDocumentTagMapper documentTagMapper;
    @Resource
    public AuditService auditService;
    @Resource
    public KnowledgeProperties knowledgeProperties;

    public PageResult<TagVO> page(TagListQueryBo query) {
        int pageNum = query == null || query.getPageNum() == null ? 1 : Math.max(1, query.getPageNum());
        int pageSize = query == null || query.getPageSize() == null ? 20 : Math.min(200, Math.max(1, query.getPageSize()));
        String keyword = query == null ? null : query.getKeyword();
        Page<MedicalTag> page = tagMapper.selectPage(new Page<>(pageNum, pageSize), prefixWrapper(keyword));
        List<TagVO> records = page.getRecords().stream().map(this::toVO).toList();
        return PageResult.of(records, page.getTotal(), pageNum, pageSize);
    }

    public List<TagVO> options(String keyword, Integer limit) {
        int size = limit == null ? 20 : Math.min(50, Math.max(1, limit));
        // 远程搜索下拉：不分页、不统计总数，最多返回 size 条
        Page<MedicalTag> page = tagMapper.selectPage(new Page<>(1, size, false), prefixWrapper(keyword));
        return page.getRecords().stream().map(this::toVO).toList();
    }

    /** 名称/编码前缀匹配（可命中唯一索引），按 id 升序；编码统一按大写前缀匹配 */
    private LambdaQueryWrapper<MedicalTag> prefixWrapper(String keyword) {
        LambdaQueryWrapper<MedicalTag> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            String code = kw.toUpperCase();
            wrapper.and(w -> w.likeRight(MedicalTag::getTagName, kw).or().likeRight(MedicalTag::getTagCode, code));
        }
        wrapper.orderByAsc(MedicalTag::getId);
        return wrapper;
    }

    @Transactional(rollbackFor = Exception.class)
    public TagVO create(TagBo request) {
        String name = normalizeManualName(request.getTagName());
        ensureUniqueName(name, null);
        String code = normalizeCode(request.getTagCode());
        Long exists = tagMapper.selectCount(new LambdaQueryWrapper<MedicalTag>()
                .eq(MedicalTag::getTagCode, code));
        if (exists != null && exists > 0) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "标签编码已存在");
        }
        MedicalTag tag = new MedicalTag();
        tag.setTagName(name);
        tag.setTagCode(code);
        tagMapper.insert(tag);
        auditService.record("TAG_CREATE", AuditTargetTypeEnum.TAG.name(), String.valueOf(tag.getId()), "新增标签 " + tag.getTagCode());
        return toVO(tag);
    }

    @Transactional(rollbackFor = Exception.class)
    public TagVO update(Long id, TagBo request) {
        MedicalTag tag = requireTag(id);
        String name = normalizeManualName(request.getTagName());
        ensureUniqueName(name, id);
        String code = normalizeCode(request.getTagCode());
        if (!tag.getTagCode().equals(code)) {
            Long exists = tagMapper.selectCount(new LambdaQueryWrapper<MedicalTag>()
                    .eq(MedicalTag::getTagCode, code).ne(MedicalTag::getId, id));
            if (exists != null && exists > 0) {
                throw new BusinessException(ResultCode.BUSINESS_ERROR, "标签编码已存在");
            }
            tag.setTagCode(code);
        }
        tag.setTagName(name);
        tagMapper.updateById(tag);
        auditService.record("TAG_UPDATE", AuditTargetTypeEnum.TAG.name(), String.valueOf(id), "修改标签");
        return toVO(tag);
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Long id) {
        requireTag(id);
        Long used = documentTagMapper.selectCount(new LambdaQueryWrapper<MedicalDocumentTag>()
                .eq(MedicalDocumentTag::getTagId, id));
        if (used != null && used > 0) {
            throw new BusinessException(ResultCode.TAG_IN_USE);
        }
        tagMapper.deleteById(id);
        auditService.record("TAG_DELETE", AuditTargetTypeEnum.TAG.name(), String.valueOf(id), "删除标签");
        return true;
    }

    @Override
    public TagStatsVO stats(Integer hotLimit) {
        KnowledgeProperties.TagGovernance gov = knowledgeProperties.getTagGovernance();
        int maxHot = Math.max(1, gov.getHotLimitMax());
        int limit = hotLimit == null ? Math.max(1, Math.min(maxHot, gov.getHotLimitDefault()))
                : Math.max(1, Math.min(maxHot, hotLimit));

        long total = nvl(tagMapper.selectCount(null));
        long auto = nvl(tagMapper.selectCount(new LambdaQueryWrapper<MedicalTag>()
                .likeRight(MedicalTag::getTagCode, AUTO_TAG_CODE_PREFIX)));
        long orphan = nvl(tagMapper.selectCount(new LambdaQueryWrapper<MedicalTag>()
                .likeRight(MedicalTag::getTagCode, AUTO_TAG_CODE_PREFIX)
                .apply("NOT EXISTS (SELECT 1 FROM medical_document_tag dt WHERE dt.tag_id = medical_tag.id)")));

        TagStatsVO vo = new TagStatsVO();
        vo.setTotalTags(total);
        vo.setAutoTags(auto);
        vo.setManualTags(Math.max(0, total - auto));
        vo.setOrphanAutoTags(orphan);
        vo.setTaggedDocuments(documentTagMapper.countDistinctDocuments());
        vo.setTotalRelations(nvl(documentTagMapper.selectCount(null)));
        vo.setMaxTagsPerDocument(documentTagMapper.maxTagsPerDocument());
        vo.setMaxDocumentTags(Math.max(1, gov.getMaxDocumentTags()));

        List<String> alerts = new ArrayList<>();
        String level = "NORMAL";
        int warn = Math.max(1, gov.getWarningTagCount());
        int critical = Math.max(warn, gov.getCriticalTagCount());
        if (total >= critical) {
            level = "CRITICAL";
            alerts.add("标签总量 " + total + " 达到严重阈值 " + critical + "，请立即清理/归并");
        } else if (total >= warn) {
            level = "WARNING";
            alerts.add("标签总量 " + total + " 达到预警阈值 " + warn + "，请复核白名单与孤儿标签");
        }
        int orphanWarn = Math.max(1, gov.getOrphanWarningCount());
        if (orphan >= orphanWarn) {
            if ("NORMAL".equals(level)) {
                level = "WARNING";
            }
            alerts.add("无引用自动标签 " + orphan + " 个，可执行定时/手动清理");
        }
        vo.setCapacityLevel(level);
        vo.setAlerts(alerts);
        List<TagHotVO> hot = tagMapper.selectHotTags(limit);
        vo.setHotTags(hot == null ? List.of() : hot);
        vo.setGeneratedAt(TimeUtil.format(LocalDateTime.now()));
        return vo;
    }

    private static long nvl(Long value) {
        return value == null ? 0L : value;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> cleanupOrphanAutoTags(Integer graceDays, boolean dryRun) {
        KnowledgeProperties.TagCleanup cfg = knowledgeProperties.getTagCleanup();
        int days = graceDays == null ? cfg.getGraceDays() : Math.max(0, Math.min(365, graceDays));
        int max = Math.max(1, cfg.getMaxPerRun());
        LocalDateTime cutoff = LocalDateTime.now().minusDays(days);
        LambdaQueryWrapper<MedicalTag> wrapper = new LambdaQueryWrapper<MedicalTag>()
                .likeRight(MedicalTag::getTagCode, AUTO_TAG_CODE_PREFIX)
                .lt(MedicalTag::getCreateTime, cutoff)
                .apply("NOT EXISTS (SELECT 1 FROM medical_document_tag dt WHERE dt.tag_id = medical_tag.id)")
                .orderByAsc(MedicalTag::getId);
        List<MedicalTag> candidates = tagMapper.selectPage(new Page<>(1, max, false), wrapper).getRecords();
        int deleted = 0;
        if (!dryRun) {
            for (MedicalTag tag : candidates) {
                // 逐条带引用保护删除：期间若被采集重新绑定（存在关联）则跳过
                deleted += tagMapper.delete(new LambdaQueryWrapper<MedicalTag>()
                        .eq(MedicalTag::getId, tag.getId())
                        .apply("NOT EXISTS (SELECT 1 FROM medical_document_tag dt WHERE dt.tag_id = medical_tag.id)"));
            }
            if (deleted > 0) {
                auditService.record("TAG_CLEANUP", AuditTargetTypeEnum.TAG.name(), null,
                        "清理无引用自动标签 " + deleted + " 个（宽限 " + days + " 天）");
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("graceDays", days);
        result.put("dryRun", dryRun);
        result.put("candidates", candidates.size());
        result.put("deleted", deleted);
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> merge(Long sourceId, Long targetId, boolean dryRun) {
        if (sourceId == null || targetId == null) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "源标签和目标标签不能为空");
        }
        if (sourceId.equals(targetId)) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "源标签与目标标签不能相同");
        }
        MedicalTag source = requireTag(sourceId);
        MedicalTag target = requireTag(targetId);

        List<MedicalDocumentTag> sourceRelations = documentTagMapper.selectList(
                new LambdaQueryWrapper<MedicalDocumentTag>().eq(MedicalDocumentTag::getTagId, sourceId));
        Set<Long> targetDocIds = documentTagMapper.selectList(
                        new LambdaQueryWrapper<MedicalDocumentTag>().eq(MedicalDocumentTag::getTagId, targetId))
                .stream().map(MedicalDocumentTag::getDocumentId).collect(Collectors.toSet());

        int duplicates = 0;
        List<MedicalDocumentTag> toInsert = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        for (MedicalDocumentTag rel : sourceRelations) {
            if (targetDocIds.contains(rel.getDocumentId())) {
                duplicates++;
                continue;
            }
            MedicalDocumentTag moved = new MedicalDocumentTag();
            moved.setDocumentId(rel.getDocumentId());
            moved.setTagId(targetId);
            moved.setCreateTime(now);
            toInsert.add(moved);
        }

        int moved = toInsert.size();
        int deletedRelations = 0;
        boolean sourceDeleted = false;
        if (!dryRun) {
            int inserted = 0;
            for (MedicalDocumentTag rel : toInsert) {
                try {
                    documentTagMapper.insert(rel);
                    inserted++;
                } catch (DuplicateKeyException e) {
                    // 并发下目标关联已存在：按重复处理
                    duplicates++;
                }
            }
            moved = inserted;
            if (!sourceRelations.isEmpty()) {
                deletedRelations = documentTagMapper.delete(new LambdaQueryWrapper<MedicalDocumentTag>()
                        .eq(MedicalDocumentTag::getTagId, sourceId));
            }
            tagMapper.deleteById(sourceId);
            sourceDeleted = true;
            auditService.record("TAG_MERGE", AuditTargetTypeEnum.TAG.name(), String.valueOf(targetId),
                    "合并标签「" + source.getTagName() + "」(" + source.getTagCode() + ") → 「"
                            + target.getTagName() + "」(" + target.getTagCode() + ")：迁移 "
                            + moved + " 条，去重 " + duplicates + " 条，删除源标签");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("dryRun", dryRun);
        result.put("sourceId", String.valueOf(sourceId));
        result.put("targetId", String.valueOf(targetId));
        result.put("sourceName", source.getTagName());
        result.put("sourceCode", source.getTagCode());
        result.put("targetName", target.getTagName());
        result.put("targetCode", target.getTagCode());
        result.put("sourceRelations", sourceRelations.size());
        result.put("moved", moved);
        result.put("duplicates", duplicates);
        result.put("deletedRelations", deletedRelations);
        result.put("sourceDeleted", sourceDeleted);
        return result;
    }

    private String normalizeManualName(String rawName) {
        KnowledgeProperties.TagGovernance gov = knowledgeProperties.getTagGovernance();
        int max = Math.max(8, gov.getMaxNameLength());
        int min = Math.max(1, gov.getMinNameLength());
        String name = TagNameNormalizer.normalize(rawName, max);
        if (!TagNameNormalizer.isValid(name, min)) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR,
                    "标签名称不合法（需 " + min + "～" + max + " 个字符且包含文字或数字）");
        }
        return name;
    }

    private String normalizeCode(String rawCode) {
        if (!StringUtils.hasText(rawCode)) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "标签编码不能为空");
        }
        return rawCode.trim();
    }

    private void ensureUniqueName(String name, Long excludeId) {
        LambdaQueryWrapper<MedicalTag> wrapper = new LambdaQueryWrapper<MedicalTag>()
                .apply("lower(tag_name) = {0}", TagNameNormalizer.key(name));
        if (excludeId != null) {
            wrapper.ne(MedicalTag::getId, excludeId);
        }
        Long count = tagMapper.selectCount(wrapper);
        if (count != null && count > 0) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "标签名称已存在");
        }
    }

    private MedicalTag requireTag(Long id) {
        MedicalTag tag = id == null ? null : tagMapper.selectById(id);
        if (tag == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "标签不存在");
        }
        return tag;
    }

    public TagVO toVO(MedicalTag tag) {
        TagVO vo = new TagVO();
        vo.setId(String.valueOf(tag.getId()));
        vo.setTagName(tag.getTagName());
        vo.setTagCode(tag.getTagCode());
        vo.setCreateTime(TimeUtil.format(tag.getCreateTime()));
        vo.setUpdateTime(TimeUtil.format(tag.getUpdateTime()));
        return vo;
    }
}
