package com.medical.service.impl;


import com.medical.service.AuditService;
import com.medical.service.CategoryNameCache;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.bo.CategoryBo;
import com.medical.bo.CategoryStatusBo;
import com.medical.entity.MedicalCategory;
import com.medical.entity.MedicalDocument;
import com.medical.mapper.MedicalCategoryMapper;
import com.medical.mapper.MedicalDocumentMapper;
import com.medical.mapper.MedicalDocumentTagMapper;
import com.medical.vo.CategoryTreeVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.medical.service.CategoryService;

import com.medical.common.enums.EnableStatusEnum;
import com.medical.common.enums.CategoryTypeEnum;
import com.medical.common.enums.AuditTargetTypeEnum;
import jakarta.annotation.Resource;
/** 知识分类业务（接口设计 2.14）：分类树、增删改、启停。 */
@Service
public class CategoryServiceImpl implements CategoryService {

    @Resource
    public MedicalCategoryMapper categoryMapper;
    @Resource
    public MedicalDocumentMapper documentMapper;
    @Resource
    public MedicalDocumentTagMapper documentTagMapper;
    @Resource
    public AuditService auditService;
    @Resource
    public CategoryNameCache categoryNameCache;

    /** publicOnly=true 时只返回启用分类，文档数只统计已发布且审核通过的知识 */
    public List<CategoryTreeVO> tree(String categoryType, boolean publicOnly) {
        LambdaQueryWrapper<MedicalCategory> wrapper = new LambdaQueryWrapper<MedicalCategory>()
                .eq(StringUtils.hasText(categoryType), MedicalCategory::getCategoryType, categoryType)
                .eq(publicOnly, MedicalCategory::getStatus, EnableStatusEnum.ENABLED.name())
                .orderByAsc(MedicalCategory::getSortOrder).orderByAsc(MedicalCategory::getId);
        List<MedicalCategory> rows = categoryMapper.selectList(wrapper);
        Map<Long, Long> counts = countDocumentsByCategory(publicOnly);
        Map<Long, CategoryTreeVO> nodes = new LinkedHashMap<>();
        for (MedicalCategory row : rows) {
            nodes.put(row.getId(), toVO(row, counts.getOrDefault(row.getId(), 0L)));
        }
        List<CategoryTreeVO> roots = new ArrayList<>();
        for (CategoryTreeVO node : nodes.values()) {
            Long parentId = parseLong(node.getParentId());
            CategoryTreeVO parent = parentId == null ? null : nodes.get(parentId);
            if (parent == null || parent == node) {
                roots.add(node);
            } else {
                parent.getChildren().add(node);
            }
        }
        return roots;
    }

    @Transactional(rollbackFor = Exception.class)
    public CategoryTreeVO create(CategoryBo request) {
        validateType(request.getCategoryType());
        Long exists = categoryMapper.selectCount(new LambdaQueryWrapper<MedicalCategory>()
                .eq(MedicalCategory::getCategoryCode, request.getCategoryCode()));
        if (exists != null && exists > 0) {
            throw new BusinessException(ResultCode.BUSINESS_ERROR, "分类编码已存在: " + request.getCategoryCode());
        }
        Long parentId = parseLong(request.getParentId());
        if (parentId == null) parentId = 0L;
        if (parentId != 0 && categoryMapper.selectById(parentId) == null) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "父分类不存在");
        }
        MedicalCategory row = new MedicalCategory();
        row.setParentId(parentId);
        row.setCategoryCode(request.getCategoryCode());
        row.setCategoryName(request.getCategoryName());
        row.setCategoryType(request.getCategoryType());
        row.setSortOrder(request.getSortOrder() == null ? 0 : request.getSortOrder());
        row.setStatus(EnableStatusEnum.ENABLED.name());
        categoryMapper.insert(row);
        categoryNameCache.invalidate();
        auditService.record("CATEGORY_CREATE", AuditTargetTypeEnum.CATEGORY.name(), String.valueOf(row.getId()),
                "新增分类 " + row.getCategoryCode());
        return toVO(row, 0);
    }

    @Transactional(rollbackFor = Exception.class)
    public CategoryTreeVO update(Long id, CategoryBo request) {
        MedicalCategory row = requireCategory(id);
        validateType(request.getCategoryType());
        if (StringUtils.hasText(request.getCategoryCode())
                && !request.getCategoryCode().equals(row.getCategoryCode())) {
            Long exists = categoryMapper.selectCount(new LambdaQueryWrapper<MedicalCategory>()
                    .eq(MedicalCategory::getCategoryCode, request.getCategoryCode()));
            if (exists != null && exists > 0) {
                throw new BusinessException(ResultCode.BUSINESS_ERROR, "分类编码已存在");
            }
            row.setCategoryCode(request.getCategoryCode());
        }
        row.setCategoryName(request.getCategoryName());
        row.setCategoryType(request.getCategoryType());
        if (request.getSortOrder() != null) row.setSortOrder(request.getSortOrder());
        if (StringUtils.hasText(request.getParentId())) {
            Long parentId = parseLong(request.getParentId());
            if (parentId != null && parentId != 0 && !parentId.equals(id)
                    && categoryMapper.selectById(parentId) != null) {
                row.setParentId(parentId);
            }
        }
        categoryMapper.updateById(row);
        categoryNameCache.invalidate();
        auditService.record("CATEGORY_UPDATE", AuditTargetTypeEnum.CATEGORY.name(), String.valueOf(id), "修改分类");
        Long count = documentMapper.selectCount(new LambdaQueryWrapper<MedicalDocument>()
                .eq(MedicalDocument::getCategoryId, id));
        return toVO(row, count == null ? 0L : count);
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Long id) {
        requireCategory(id);
        Long children = categoryMapper.selectCount(new LambdaQueryWrapper<MedicalCategory>()
                .eq(MedicalCategory::getParentId, id));
        Long documents = documentMapper.selectCount(new LambdaQueryWrapper<MedicalDocument>()
                .eq(MedicalDocument::getCategoryId, id));
        if ((children != null && children > 0) || (documents != null && documents > 0)) {
            throw new BusinessException(ResultCode.CATEGORY_IN_USE);
        }
        categoryMapper.deleteById(id);
        categoryNameCache.invalidate();
        auditService.record("CATEGORY_DELETE", AuditTargetTypeEnum.CATEGORY.name(), String.valueOf(id), "删除分类");
        return true;
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean changeStatus(Long id, CategoryStatusBo request) {
        MedicalCategory row = requireCategory(id);
        String status = request == null ? null : request.getStatus();
        if (!EnableStatusEnum.ENABLED.matches(status) && !EnableStatusEnum.DISABLED.matches(status)) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "status 只能是 ENABLED 或 DISABLED");
        }
        row.setStatus(status);
        categoryMapper.updateById(row);
        categoryNameCache.invalidate();
        auditService.record("CATEGORY_STATUS", AuditTargetTypeEnum.CATEGORY.name(), String.valueOf(id), "分类状态 -> " + status);
        return true;
    }

    private MedicalCategory requireCategory(Long id) {
        MedicalCategory row = id == null ? null : categoryMapper.selectById(id);
        if (row == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "分类不存在");
        }
        return row;
    }

    private void validateType(String type) {
        if (!CategoryTypeEnum.isValid(type)) {
            throw new BusinessException(ResultCode.PARAM_INVALID,
                    "categoryType 只能是 DISEASE / DRUG / EXAMINATION / ARTICLE / OTHER");
        }
    }

    /** 一次查询按分类汇总文档数，替代分类树逐节点 count（N+1）。 */
    private Map<Long, Long> countDocumentsByCategory(boolean publicOnly) {
        Map<Long, Long> counts = new java.util.HashMap<>();
        for (com.medical.mapper.MedicalDocumentMapper.CategoryCount row : documentMapper.countByCategory(publicOnly)) {
            if (row.getCategoryId() != null) {
                counts.put(row.getCategoryId(), row.getDocumentCount() == null ? 0L : row.getDocumentCount());
            }
        }
        return counts;
    }

    private CategoryTreeVO toVO(MedicalCategory row, long documentCount) {
        CategoryTreeVO vo = new CategoryTreeVO();
        vo.setId(String.valueOf(row.getId()));
        vo.setParentId(String.valueOf(row.getParentId() == null ? 0L : row.getParentId()));
        vo.setCategoryCode(row.getCategoryCode());
        vo.setCategoryName(row.getCategoryName());
        vo.setCategoryType(row.getCategoryType());
        vo.setSortOrder(row.getSortOrder());
        vo.setStatus(row.getStatus());
        vo.setDocumentCount(documentCount);
        vo.setChildren(new ArrayList<>());
        return vo;
    }

    private Long parseLong(String value) {
        try {
            return value == null || value.isBlank() ? null : Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
