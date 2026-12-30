package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.MedicalDocument;
import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

/**
 * 知识文档 Mapper。简单 CRUD/分页走 MyBatis-Plus，统计聚合 SQL 维护在 mapper/MedicalDocumentMapper.xml。
 */
@Mapper
public interface MedicalDocumentMapper extends BaseMapper<MedicalDocument> {

    /** 按分类汇总文档数（publicOnly=true 仅统计已发布且审核通过的文档） */
    List<CategoryCount> countByCategory(@Param("publicOnly") boolean publicOnly);

    /** 统计看板聚合：文档总量、已发布、待审、解析中、解析失败、即将过期 */
    DashboardStats dashboardStats(@Param("today") LocalDate today,
                                  @Param("expiringUntil") LocalDate expiringUntil);

    @Getter
    @Setter
    class CategoryCount {
        private Long categoryId;
        private Long documentCount;
    }

    @Getter
    @Setter
    class DashboardStats {
        private long documentTotal;
        private long publishedTotal;
        private long pendingReviewTotal;
        private long parsingTotal;
        private long parseFailedTotal;
        private long expiringSoonTotal;
    }
}
