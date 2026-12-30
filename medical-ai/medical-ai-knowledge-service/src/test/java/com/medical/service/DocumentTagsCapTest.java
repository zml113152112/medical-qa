package com.medical.service;

import com.medical.bo.DocumentTagsBo;
import com.medical.common.BusinessException;
import com.medical.config.KnowledgeProperties;
import com.medical.entity.MedicalDocument;
import com.medical.entity.MedicalDocumentTag;
import com.medical.mapper.MedicalDocumentMapper;
import com.medical.mapper.MedicalDocumentTagMapper;
import com.medical.mapper.MedicalTagMapper;
import com.medical.service.impl.DocumentServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 单篇文档手工绑定标签数量上限与去重（P3 容量兜底） */
class DocumentTagsCapTest {

    private DocumentServiceImpl service;
    private MedicalDocumentTagMapper documentTagMapper;
    private MedicalTagMapper tagMapper;
    private AuditService auditService;
    private KnowledgeProperties props;

    @BeforeEach
    void setUp() {
        MedicalDocumentMapper documentMapper = mock(MedicalDocumentMapper.class);
        documentTagMapper = mock(MedicalDocumentTagMapper.class);
        tagMapper = mock(MedicalTagMapper.class);
        auditService = mock(AuditService.class);
        props = new KnowledgeProperties();
        MedicalDocument doc = new MedicalDocument();
        doc.setId(100L);
        when(documentMapper.selectById(100L)).thenReturn(doc);

        service = new DocumentServiceImpl();
        service.documentMapper = documentMapper;
        service.documentTagMapper = documentTagMapper;
        service.tagMapper = tagMapper;
        service.auditService = auditService;
        service.properties = props;
    }

    private static DocumentTagsBo bo(int count) {
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            ids.add(String.valueOf(1000 + i));
        }
        DocumentTagsBo bo = new DocumentTagsBo();
        bo.setTagIds(ids);
        return bo;
    }

    @Test
    void rejectsMoreThanConfiguredMaximum() {
        int max = props.getTagGovernance().getMaxDocumentTags();
        BusinessException e = assertThrows(BusinessException.class, () -> service.setTags(100L, bo(max + 1)));
        assertTrue(e.getMessage().contains("不能超过 " + max), e.getMessage());
        verify(documentTagMapper, never()).delete(any());
    }

    @Test
    void deduplicatesAndAllowsExactMaximum() {
        int max = props.getTagGovernance().getMaxDocumentTags();
        when(tagMapper.selectById(any())).thenReturn(new com.medical.entity.MedicalTag());
        DocumentTagsBo request = bo(max);
        request.getTagIds().add(request.getTagIds().get(0)); // 重复一个 ID，去重后仍为 max 个

        assertTrue(service.setTags(100L, request));
        verify(documentTagMapper, org.mockito.Mockito.times(max)).insert(any(MedicalDocumentTag.class));
    }
}
