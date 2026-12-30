package com.medical.service;

import com.medical.bo.TagBo;
import com.medical.bo.TagListQueryBo;
import com.medical.common.PageResult;
import com.medical.entity.MedicalTag;
import com.medical.vo.TagStatsVO;
import com.medical.vo.TagVO;
import java.util.List;
import java.util.Map;

/** 标签管理（接口设计 2.14）：分页列表、选项、新增、修改、删除、无引用自动标签清理。 */
public interface TagService {

    /** 采集自动建标签的编码前缀（CollectorIngestServiceImpl 生成 COLLECT_<sha256 前 12 位>） */
    String AUTO_TAG_CODE_PREFIX = "COLLECT_";

    /** 标签分页（名称/编码前缀匹配，pageSize 上限 200） */
    PageResult<TagVO> page(TagListQueryBo query);

    /** 标签选项（远程搜索用，limit 上限 50） */
    List<TagVO> options(String keyword, Integer limit);

    /** 标签容量统计与热度 Top N（支持阈值预警） */
    TagStatsVO stats(Integer hotLimit);

    /**
     * 清理无引用的自动标签（tag_code 以 COLLECT_ 开头、创建时间早于宽限期、且无 medical_document_tag 关联）。
     * 手工创建的标签不清理。返回 {graceDays, dryRun, candidates, deleted}。
     */
    Map<String, Object> cleanupOrphanAutoTags(Integer graceDays, boolean dryRun);

    /**
     * 合并标签：把源标签的文档关联迁移到目标标签（已关联目标则去重），并删除源标签。
     * dryRun=true 只返回影响的关联数。返回 {dryRun, sourceId, targetId, sourceRelations, moved, duplicates, ...}。
     */
    Map<String, Object> merge(Long sourceId, Long targetId, boolean dryRun);

    TagVO create(TagBo request);

    TagVO update(Long id, TagBo request);

    boolean delete(Long id);

    TagVO toVO(MedicalTag tag);

}
