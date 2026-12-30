package com.medical.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.medical.common.PageResult;
import com.medical.config.KnowledgeProperties;
import com.medical.entity.MedicalCategory;
import com.medical.entity.MedicalChunk;
import com.medical.entity.MedicalDocument;
import com.medical.entity.MedicalTag;
import com.medical.entity.SysAuditLog;
import com.medical.mapper.MedicalCategoryMapper;
import com.medical.mapper.MedicalChunkMapper;
import com.medical.mapper.MedicalDocumentMapper;
import com.medical.mapper.MedicalTagMapper;
import com.medical.mapper.SysAuditLogMapper;
import com.medical.utils.SensitiveInfoMasker;
import com.medical.utils.TimeUtil;
import com.medical.vo.AuditLogVO;
import com.medical.vo.DashboardVO;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import com.medical.service.DashboardService;

import jakarta.annotation.Resource;
/** 统计看板与审计日志（接口设计 2.15）。 */
@Service
public class DashboardServiceImpl implements DashboardService {

    @Resource
    public MedicalDocumentMapper documentMapper;
    @Resource
    public MedicalChunkMapper chunkMapper;
    @Resource
    public MedicalCategoryMapper categoryMapper;
    @Resource
    public MedicalTagMapper tagMapper;
    @Resource
    public SysAuditLogMapper auditLogMapper;
    @Resource
    public KnowledgeProperties properties;

    public DashboardVO overview() {
        DashboardVO vo = new DashboardVO();
        LocalDate today = LocalDate.now();
        com.medical.mapper.MedicalDocumentMapper.DashboardStats stats = documentMapper.dashboardStats(
                today, today.plusDays(properties.getExpiringSoonDays()));
        vo.setDocumentTotal(stats.getDocumentTotal());
        vo.setPublishedTotal(stats.getPublishedTotal());
        vo.setPendingReviewTotal(stats.getPendingReviewTotal());
        vo.setParsingTotal(stats.getParsingTotal());
        vo.setParseFailedTotal(stats.getParseFailedTotal());
        vo.setExpiringSoonTotal(stats.getExpiringSoonTotal());
        vo.setChunkTotal(countChunks());
        vo.setCategoryTotal(countCategories());
        vo.setTagTotal(countTags());
        IPage<MedicalDocument> recent = documentMapper.selectPage(new Page<>(1, 10),
                new LambdaQueryWrapper<MedicalDocument>().orderByDesc(MedicalDocument::getCreateTime));
        vo.setRecentDocuments(recent.getRecords().stream().map(d -> {
            DashboardVO.RecentDocument item = new DashboardVO.RecentDocument();
            item.setId(String.valueOf(d.getId()));
            item.setTitle(d.getTitle());
            item.setStatus(d.getStatus());
            item.setCreateTime(TimeUtil.format(d.getCreateTime()));
            return item;
        }).toList());
        return vo;
    }

    public PageResult<AuditLogVO> auditLogPage(String operator, String operation, String targetType,
                                               String startTime, String endTime,
                                               int pageNum, int pageSize) {
        int pn = Math.max(1, pageNum);
        int ps = Math.min(100, Math.max(1, pageSize));
        LambdaQueryWrapper<SysAuditLog> wrapper = new LambdaQueryWrapper<SysAuditLog>()
                .eq(StringUtils.hasText(operator), SysAuditLog::getOperator, operator)
                .eq(StringUtils.hasText(operation), SysAuditLog::getOperation, operation)
                .eq(StringUtils.hasText(targetType), SysAuditLog::getTargetType, targetType)
                .ge(parseTime(startTime) != null, SysAuditLog::getCreateTime, parseTime(startTime))
                .le(parseTime(endTime) != null, SysAuditLog::getCreateTime, parseTime(endTime))
                .orderByDesc(SysAuditLog::getCreateTime);
        IPage<SysAuditLog> result = auditLogMapper.selectPage(new Page<>(pn, ps), wrapper);
        return PageResult.of(result.getRecords().stream().map(row -> {
            AuditLogVO vo = new AuditLogVO();
            vo.setOperator(row.getOperator());
            vo.setOperation(row.getOperation());
            vo.setTargetType(row.getTargetType());
            vo.setTargetId(row.getTargetId());
            vo.setDetail(SensitiveInfoMasker.mask(row.getDetail()));
            vo.setIp(row.getIp());
            vo.setCreateTime(TimeUtil.format(row.getCreateTime()));
            return vo;
        }).toList(), result.getTotal(), pn, ps);
    }

    private long countChunks() {
        Long value = chunkMapper.selectCount(new LambdaQueryWrapper<MedicalChunk>());
        return value == null ? 0 : value;
    }

    private long countCategories() {
        Long value = categoryMapper.selectCount(new LambdaQueryWrapper<MedicalCategory>());
        return value == null ? 0 : value;
    }

    private long countTags() {
        Long value = tagMapper.selectCount(new LambdaQueryWrapper<MedicalTag>());
        return value == null ? 0 : value;
    }

    private LocalDateTime parseTime(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.trim(), TimeUtil.DATETIME);
        } catch (Exception e) {
            try {
                return LocalDate.parse(value.trim(), TimeUtil.DATE).atStartOfDay();
            } catch (Exception ignored) {
                return null;
            }
        }
    }
}
