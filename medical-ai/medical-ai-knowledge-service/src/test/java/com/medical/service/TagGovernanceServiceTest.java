package com.medical.service;

import com.medical.bo.TagBo;
import com.medical.common.BusinessException;
import com.medical.config.KnowledgeProperties;
import com.medical.entity.MedicalDocumentTag;
import com.medical.entity.MedicalTag;
import com.medical.mapper.MedicalDocumentTagMapper;
import com.medical.mapper.MedicalTagMapper;
import com.medical.service.impl.TagServiceImpl;
import com.medical.vo.TagHotVO;
import com.medical.vo.TagStatsVO;
import com.medical.vo.TagVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 标签规范治理单测：手工标签名称规范化/唯一性校验、标签合并（预演与执行）。 */
class TagGovernanceServiceTest {

    private MedicalTagMapper tagMapper;
    private MedicalDocumentTagMapper documentTagMapper;
    private AuditService auditService;
    private KnowledgeProperties props;
    private TagService service;

    @BeforeEach
    void setUp() {
        tagMapper = mock(MedicalTagMapper.class);
        documentTagMapper = mock(MedicalDocumentTagMapper.class);
        auditService = mock(AuditService.class);
        props = new KnowledgeProperties();
        TagServiceImpl impl = new TagServiceImpl();
        impl.tagMapper = tagMapper;
        impl.documentTagMapper = documentTagMapper;
        impl.auditService = auditService;
        impl.knowledgeProperties = props;
        service = impl;
    }

    private static MedicalTag tag(long id, String name, String code) {
        MedicalTag t = new MedicalTag();
        t.setId(id);
        t.setTagName(name);
        t.setTagCode(code);
        return t;
    }

    private static MedicalDocumentTag rel(long docId, long tagId) {
        MedicalDocumentTag r = new MedicalDocumentTag();
        r.setDocumentId(docId);
        r.setTagId(tagId);
        return r;
    }

    @Test
    void createNormalizesTagNameAndCode() {
        when(tagMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            MedicalTag t = inv.getArgument(0);
            t.setId(77L);
            return 1;
        }).when(tagMapper).insert(any(MedicalTag.class));
        TagBo bo = new TagBo();
        bo.setTagName("　用药安全　");
        bo.setTagCode(" MANUAL_001 ");

        TagVO vo = service.create(bo);

        assertEquals("用药安全", vo.getTagName());
        assertEquals("MANUAL_001", vo.getTagCode());
        ArgumentCaptor<MedicalTag> captor = ArgumentCaptor.forClass(MedicalTag.class);
        verify(tagMapper).insert(captor.capture());
        assertEquals("用药安全", captor.getValue().getTagName());
        verify(auditService).record(eq("TAG_CREATE"), eq("TAG"), eq("77"), contains("MANUAL_001"));
    }

    @Test
    void createRejectsInvalidOrDuplicateName() {
        TagBo invalid = new TagBo();
        invalid.setTagName("，。！");
        invalid.setTagCode("MANUAL_002");
        assertThrows(BusinessException.class, () -> service.create(invalid));
        verify(tagMapper, never()).insert(any(MedicalTag.class));

        when(tagMapper.selectCount(any())).thenReturn(1L);
        TagBo duplicate = new TagBo();
        duplicate.setTagName("儿童用药");
        duplicate.setTagCode("MANUAL_003");
        BusinessException e = assertThrows(BusinessException.class, () -> service.create(duplicate));
        assertTrue(e.getMessage().contains("已存在"), e.getMessage());
        verify(tagMapper, never()).insert(any(MedicalTag.class));
    }

    @Test
    void mergeMovesRelationsDeduplicatesAndDeletesSource() {
        when(tagMapper.selectById(1L)).thenReturn(tag(1L, "儿童药", "COLLECT_AAA"));
        when(tagMapper.selectById(2L)).thenReturn(tag(2L, "儿童用药", "COLLECT_BBB"));
        when(documentTagMapper.selectList(any()))
                .thenReturn(List.of(rel(10L, 1L), rel(20L, 1L), rel(30L, 1L)))
                .thenReturn(List.of(rel(20L, 2L)));
        when(documentTagMapper.delete(any())).thenReturn(3);

        Map<String, Object> result = service.merge(1L, 2L, false);

        assertEquals(false, result.get("dryRun"));
        assertEquals("儿童药", result.get("sourceName"));
        assertEquals("儿童用药", result.get("targetName"));
        assertEquals(3, result.get("sourceRelations"));
        assertEquals(2, result.get("moved"));
        assertEquals(1, result.get("duplicates"));
        assertEquals(3, result.get("deletedRelations"));
        assertEquals(true, result.get("sourceDeleted"));
        verify(documentTagMapper, times(2)).insert(any(MedicalDocumentTag.class));
        verify(documentTagMapper).delete(any());
        verify(tagMapper).deleteById(1L);
        verify(auditService).record(eq("TAG_MERGE"), eq("TAG"), eq("2"), contains("去重 1 条"));
    }

    @Test
    void mergeDryRunReportsPlanWithoutWritesOrAudit() {
        when(tagMapper.selectById(1L)).thenReturn(tag(1L, "儿童药", "COLLECT_AAA"));
        when(tagMapper.selectById(2L)).thenReturn(tag(2L, "儿童用药", "COLLECT_BBB"));
        when(documentTagMapper.selectList(any()))
                .thenReturn(List.of(rel(10L, 1L), rel(20L, 1L), rel(30L, 1L)))
                .thenReturn(List.of(rel(20L, 2L)));

        Map<String, Object> result = service.merge(1L, 2L, true);

        assertEquals(true, result.get("dryRun"));
        assertEquals(2, result.get("moved"));
        assertEquals(1, result.get("duplicates"));
        assertEquals(0, result.get("deletedRelations"));
        assertFalse((Boolean) result.get("sourceDeleted"));
        verify(documentTagMapper, never()).insert(any(MedicalDocumentTag.class));
        verify(documentTagMapper, never()).delete(any());
        verify(tagMapper, never()).deleteById(anyLong());
    }

    @Test
    void mergeRejectsSameOrMissingIds() {
        BusinessException same = assertThrows(BusinessException.class, () -> service.merge(1L, 1L, false));
        assertTrue(same.getMessage().contains("相同"), same.getMessage());

        BusinessException missing = assertThrows(BusinessException.class, () -> service.merge(null, 2L, false));
        assertTrue(missing.getMessage().contains("不能为空"), missing.getMessage());
    }

    @Test
    void statsReportsCapacityAndHotTagsWithHotLimitClamped() {
        props.getTagGovernance().setHotLimitMax(7);
        props.getTagGovernance().setOrphanWarningCount(5);
        when(tagMapper.selectCount(any())).thenReturn(120L, 100L, 10L);
        when(documentTagMapper.countDistinctDocuments()).thenReturn(45L);
        when(documentTagMapper.selectCount(any())).thenReturn(300L);
        when(documentTagMapper.maxTagsPerDocument()).thenReturn(9L);
        TagHotVO hot = new TagHotVO();
        hot.setTagName("儿童用药");
        hot.setRefCount(50L);
        when(tagMapper.selectHotTags(7)).thenReturn(List.of(hot));

        TagStatsVO vo = service.stats(999);

        assertEquals(120L, vo.getTotalTags());
        assertEquals(100L, vo.getAutoTags());
        assertEquals(20L, vo.getManualTags());
        assertEquals(10L, vo.getOrphanAutoTags());
        assertEquals(45L, vo.getTaggedDocuments());
        assertEquals(300L, vo.getTotalRelations());
        assertEquals(9L, vo.getMaxTagsPerDocument());
        assertEquals(20, vo.getMaxDocumentTags());
        assertEquals("WARNING", vo.getCapacityLevel());
        assertTrue(vo.getAlerts().stream().anyMatch(a -> a.contains("无引用自动标签")));
        assertEquals(1, vo.getHotTags().size());
        verify(tagMapper).selectHotTags(7);
    }

    @Test
    void statsMarksCriticalWhenTotalExceedsCriticalThreshold() {
        when(tagMapper.selectCount(any())).thenReturn(20000L, 100L, 0L);
        when(documentTagMapper.countDistinctDocuments()).thenReturn(100L);
        when(documentTagMapper.selectCount(any())).thenReturn(500L);
        when(documentTagMapper.maxTagsPerDocument()).thenReturn(5L);
        when(tagMapper.selectHotTags(10)).thenReturn(List.of());

        TagStatsVO vo = service.stats(null);

        assertEquals("CRITICAL", vo.getCapacityLevel());
        assertTrue(vo.getAlerts().stream().anyMatch(a -> a.contains("严重阈值")));
        verify(tagMapper).selectHotTags(10);
    }
}
