package com.medical;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.common.JsonbStringTypeHandler;
import com.medical.entity.MedicalCategory;
import com.medical.entity.MedicalChunk;
import com.medical.entity.MedicalDocument;
import com.medical.entity.MedicalDocumentFile;
import com.medical.entity.MedicalDocumentParseTask;
import com.medical.entity.MedicalDocumentReview;
import com.medical.entity.MedicalDocumentTag;
import com.medical.entity.MedicalDocumentVersion;
import com.medical.entity.MedicalTag;
import com.medical.entity.RagEligibleChunk;
import com.medical.entity.SysAuditLog;
import org.apache.ibatis.annotations.Mapper;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 知识库服务数据表映射核对：知识库域 10 张基表（含 sys_audit_log）与 1 个检索白名单视图。
 * 管理后台表（sys_user / sys_role）归 admin-service，问答表（qa_*）归 mini-service。
 */
class KnowledgeTableMappingTest {

    private static final List<Class<?>> ENTITIES = Arrays.asList(
            SysAuditLog.class,
            MedicalCategory.class, MedicalDocument.class, MedicalDocumentVersion.class,
            MedicalChunk.class, MedicalTag.class, MedicalDocumentTag.class,
            MedicalDocumentFile.class, MedicalDocumentParseTask.class, MedicalDocumentReview.class
    );

    private static final Set<String> EXPECTED_TABLES = new LinkedHashSet<>(Arrays.asList(
            "sys_audit_log",
            "medical_category", "medical_document", "medical_document_version", "medical_chunk",
            "medical_tag", "medical_document_tag",
            "medical_document_file", "medical_document_parse_task", "medical_document_review"
    ));

    private static final List<String> MAPPERS = Arrays.asList(
            "SysAuditLogMapper",
            "MedicalCategoryMapper", "MedicalDocumentMapper", "MedicalDocumentVersionMapper",
            "MedicalChunkMapper", "MedicalTagMapper", "MedicalDocumentTagMapper",
            "MedicalDocumentFileMapper", "MedicalDocumentParseTaskMapper", "MedicalDocumentReviewMapper",
            "RagEligibleChunkMapper"
    );

    /** 非 BaseMapper 的专用 SQL Mapper（纯 @Select/@Update 注解，仅标注 @Mapper） */
    private static final List<String> CUSTOM_SQL_MAPPERS = Arrays.asList(
            "RagSearchMapper", "VectorizationMapper"
    );

    @Test
    void allBaseTablesHaveEntity() {
        Set<String> actual = ENTITIES.stream()
                .map(c -> c.getAnnotation(TableName.class))
                .filter(Objects::nonNull)
                .map(TableName::value)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        assertEquals(10, ENTITIES.size(), "知识库服务应映射 10 张基表");
        assertEquals(EXPECTED_TABLES, actual, "实体 @TableName 必须与知识库域 10 张基表一一对应");
    }

    @Test
    void ragWhiteListViewIsMapped() {
        assertEquals("v_rag_eligible_chunks", RagEligibleChunk.class.getAnnotation(TableName.class).value());
        assertFields(RagEligibleChunk.class,
                "chunkId", "documentId", "chunkIndex", "chunkTitle", "content", "sourcePage",
                "documentTitle", "source", "publisher", "sourceUrl", "version", "publishDate",
                "effectiveDate", "expireDate", "categoryId",
                "tokenCount", "overlapTokenCount", "sectionPath", "contextMeta", "embeddingStatus",
                "contentHash", "chunkCount", "reviewStatus", "status");
    }

    @Test
    void allMappersExistAndExtendBaseMapper() throws ClassNotFoundException {
        for (String name : MAPPERS) {
            Class<?> clazz = Class.forName("com.medical.mapper." + name);
            assertTrue(BaseMapper.class.isAssignableFrom(clazz), name + " 必须继承 BaseMapper");
            assertNotNull(clazz.getAnnotation(Mapper.class), name + " 必须标注 @Mapper");
        }
        assertEquals(11, MAPPERS.size(), "10 张基表 + 1 个视图共 11 个 BaseMapper");
        for (String name : CUSTOM_SQL_MAPPERS) {
            Class<?> clazz = Class.forName("com.medical.mapper." + name);
            assertNotNull(clazz.getAnnotation(Mapper.class), name + " 必须标注 @Mapper");
        }
    }

    @Test
    void v2ColumnsAreMappedInExistingEntities() {
        assertFields(MedicalDocument.class,
                "parseStatus", "chunkCount", "currentParseTaskId", "fileHash", "fileType", "fileSize",
                "reviewBy", "reviewTime", "reviewOpinion", "publishBy", "publishTime",
                "offlineBy", "offlineTime", "offlineReason", "createdBy", "updatedBy", "parseError");
        assertFields(MedicalChunk.class,
                "tokenCount", "overlapTokenCount", "sectionPath", "contextMeta",
                "contentHash", "embeddingStatus", "indexedTime");
        assertFields(MedicalDocumentVersion.class, "fileHash", "chunkCount", "isCurrent", "updateTime");
        assertFields(MedicalTag.class, "updateTime");
    }

    @Test
    void jsonbColumnUsesTypeHandler() throws NoSuchFieldException {
        TableField field = MedicalChunk.class.getDeclaredField("contextMeta").getAnnotation(TableField.class);
        assertNotNull(field, "context_meta 为 JSONB，必须指定 TypeHandler");
        assertEquals(JsonbStringTypeHandler.class, field.typeHandler());
        assertTrue(MedicalChunk.class.getAnnotation(TableName.class).autoResultMap(),
                "带 TypeHandler 的实体需开启 autoResultMap 以支持查询映射");
    }

    @Test
    void paginationPluginIsConfigured() throws ClassNotFoundException {
        assertNotNull(Class.forName("com.medical.config.MybatisPlusConfig"));
    }

    private static void assertFields(Class<?> clazz, String... names) {
        for (String name : names) {
            Field field;
            try {
                field = clazz.getDeclaredField(name);
            } catch (NoSuchFieldException e) {
                throw new AssertionError(clazz.getSimpleName() + " 缺少字段 " + name, e);
            }
            assertNotNull(field, clazz.getSimpleName() + "." + name);
        }
    }
}
