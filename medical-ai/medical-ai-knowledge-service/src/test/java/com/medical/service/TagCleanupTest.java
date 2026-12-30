package com.medical.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.medical.config.KnowledgeProperties;
import com.medical.entity.MedicalTag;
import com.medical.mapper.MedicalDocumentTagMapper;
import com.medical.mapper.MedicalTagMapper;
import com.medical.service.impl.TagServiceImpl;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 无引用自动标签清理单测：仅删除候选、dryRun 不删除、宽限期默认取配置。 */
class TagCleanupTest {

    private static MedicalTag tag(long id, String code) {
        MedicalTag t = new MedicalTag();
        t.setId(id);
        t.setTagCode(code);
        t.setTagName("标签" + id);
        return t;
    }

    @Test
    void deletesCandidatesAndAudits() {
        MedicalTagMapper tagMapper = Mockito.mock(MedicalTagMapper.class);
        MedicalDocumentTagMapper relationMapper = Mockito.mock(MedicalDocumentTagMapper.class);
        AuditService audit = Mockito.mock(AuditService.class);
        KnowledgeProperties props = new KnowledgeProperties();
        Page<MedicalTag> page = new Page<>(1, 1000, false);
        page.setRecords(List.of(tag(1L, "COLLECT_AAA"), tag(2L, "COLLECT_BBB")));
        when(tagMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(tagMapper.delete(any())).thenReturn(1, 0); // 第二个候选期间被重新引用 → 保护跳过

        TagServiceImpl service = new TagServiceImpl();
        service.tagMapper = tagMapper;
        service.documentTagMapper = relationMapper;
        service.auditService = audit;
        service.knowledgeProperties = props;
        Map<String, Object> r = service.cleanupOrphanAutoTags(null, false);

        assertEquals(7, r.get("graceDays"));
        assertEquals(false, r.get("dryRun"));
        assertEquals(2, r.get("candidates"));
        assertEquals(1, r.get("deleted"));
        verify(tagMapper, times(2)).delete(any());
        verify(audit, times(1)).record(anyString(), anyString(), any(), anyString());
    }

    @Test
    void dryRunOnlyCounts() {
        MedicalTagMapper tagMapper = Mockito.mock(MedicalTagMapper.class);
        KnowledgeProperties props = new KnowledgeProperties();
        Page<MedicalTag> page = new Page<>(1, 1000, false);
        page.setRecords(List.of(tag(3L, "COLLECT_CCC")));
        when(tagMapper.selectPage(any(Page.class), any())).thenReturn(page);

        TagServiceImpl service = new TagServiceImpl();
        service.tagMapper = tagMapper;
        service.documentTagMapper = Mockito.mock(MedicalDocumentTagMapper.class);
        service.auditService = Mockito.mock(AuditService.class);
        service.knowledgeProperties = props;
        Map<String, Object> r = service.cleanupOrphanAutoTags(30, true);

        assertEquals(30, r.get("graceDays"));
        assertEquals(true, r.get("dryRun"));
        assertEquals(1, r.get("candidates"));
        assertEquals(0, r.get("deleted"));
        verify(tagMapper, never()).delete(any());
    }
}
