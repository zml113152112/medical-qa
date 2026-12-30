package com.medical.collector;

import com.medical.collector.impl.CollectorIngestServiceImpl;
import com.medical.config.KnowledgeProperties;
import com.medical.config.MedicalCollectorProperties;
import com.medical.entity.MedicalCategory;
import com.medical.entity.MedicalDocument;
import com.medical.entity.MedicalDocumentReview;
import com.medical.entity.MedicalDocumentTag;
import com.medical.entity.MedicalDocumentVersion;
import com.medical.entity.MedicalTag;
import com.medical.knowledge.DocumentParseService;
import com.medical.mapper.MedicalCategoryMapper;
import com.medical.mapper.MedicalDocumentMapper;
import com.medical.mapper.MedicalDocumentReviewMapper;
import com.medical.mapper.MedicalDocumentTagMapper;
import com.medical.mapper.MedicalDocumentVersionMapper;
import com.medical.mapper.MedicalTagMapper;
import com.medical.rag.es.ChunkIndexEvent;
import com.medical.service.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** CollectorIngestService 单测：自动发布、待审核草稿、幂等去重、分类回落、免责声明、标签与失败回滚。 */
class CollectorIngestServiceTest {

    private MedicalDocumentMapper documentMapper;
    private MedicalDocumentVersionMapper versionMapper;
    private MedicalCategoryMapper categoryMapper;
    private MedicalTagMapper tagMapper;
    private MedicalDocumentTagMapper documentTagMapper;
    private MedicalDocumentReviewMapper reviewMapper;
    private DocumentParseService parseService;
    private AuditService auditService;
    private org.springframework.context.ApplicationEventPublisher publisher;
    private MedicalCollectorProperties props;
    private KnowledgeProperties knowledgeProperties;
    private CollectorIngestService service;

    @BeforeEach
    void setUp() {
        documentMapper = mock(MedicalDocumentMapper.class);
        versionMapper = mock(MedicalDocumentVersionMapper.class);
        categoryMapper = mock(MedicalCategoryMapper.class);
        tagMapper = mock(MedicalTagMapper.class);
        documentTagMapper = mock(MedicalDocumentTagMapper.class);
        reviewMapper = mock(MedicalDocumentReviewMapper.class);
        parseService = mock(DocumentParseService.class);
        auditService = mock(AuditService.class);
        publisher = mock(org.springframework.context.ApplicationEventPublisher.class);
        props = new MedicalCollectorProperties();
        knowledgeProperties = new KnowledgeProperties();

        doAnswer(inv -> {
            MedicalDocument doc = inv.getArgument(0);
            doc.setId(12345L);
            return 1;
        }).when(documentMapper).insert(any(MedicalDocument.class));
        when(categoryMapper.selectOne(any())).thenReturn(category(101L, "DISEASE_CARDIO"));
        when(parseService.defaultParams()).thenReturn(new DocumentParseService.ChunkParams());
        when(parseService.rebuildChunks(any(MedicalDocument.class), anyString(), any())).thenReturn(3);
        when(tagMapper.selectOne(any())).thenReturn(null);
        doAnswer(inv -> {
            MedicalTag tag = inv.getArgument(0);
            tag.setId(88L);
            return 1;
        }).when(tagMapper).insert(any(MedicalTag.class));
        CollectorIngestServiceImpl impl = new CollectorIngestServiceImpl();
        impl.documentMapper = documentMapper;
        impl.versionMapper = versionMapper;
        impl.categoryMapper = categoryMapper;
        impl.tagMapper = tagMapper;
        impl.documentTagMapper = documentTagMapper;
        impl.reviewMapper = reviewMapper;
        impl.parseService = parseService;
        impl.auditService = auditService;
        impl.eventPublisher = publisher;
        impl.properties = props;
        impl.knowledgeProperties = knowledgeProperties;
        service = impl;
    }

    private static MedicalCategory category(Long id, String code) {
        MedicalCategory c = new MedicalCategory();
        c.setId(id);
        c.setCategoryCode(code);
        return c;
    }

    private static CollectedItem item(String sourceUrl, List<String> tags) {
        return new CollectedItem("builtin-medical-catalog", "hypertension",
                "高血压：诊断标准与日常管理",
                "一、什么是高血压\n" + "高血压是以体循环动脉血压持续升高为主要表现的慢性疾病，需要长期管理。".repeat(2),
                "DISEASE_CARDIO", "公开权威医学科普整理", "内置医学知识库",
                sourceUrl, LocalDate.of(2025, 1, 1), tags);
    }

    @Test
    void autoPublishCreatesPublishedDocumentWithReviewVersionTagsAndEvent() {
        CollectorIngestService.Outcome outcome = service.ingest(item("collector://catalog/hypertension", List.of("高血压", "限盐")), true, "collector");

        assertFalse(outcome.skipped());
        assertTrue(outcome.published());
        assertEquals(12345L, outcome.documentId());
        assertEquals(3, outcome.chunkCount());

        ArgumentCaptor<MedicalDocument> docCaptor = ArgumentCaptor.forClass(MedicalDocument.class);
        verify(documentMapper).updateById(docCaptor.capture());
        MedicalDocument doc = docCaptor.getValue();
        assertEquals("APPROVED", doc.getReviewStatus());
        assertEquals("PUBLISHED", doc.getStatus());
        assertEquals("PARSED", doc.getParseStatus());
        assertEquals(3, doc.getChunkCount());
        assertEquals(101L, doc.getCategoryId());
        assertEquals("collector", doc.getPublishBy());
        assertEquals("collector", doc.getReviewBy());
        assertEquals(LocalDate.now(), doc.getEffectiveDate());
        assertEquals("collector", doc.getCreatedBy());

        ArgumentCaptor<MedicalDocumentVersion> versionCaptor = ArgumentCaptor.forClass(MedicalDocumentVersion.class);
        verify(versionMapper).insert(versionCaptor.capture());
        MedicalDocumentVersion version = versionCaptor.getValue();
        assertEquals("v1.0", version.getVersionNo());
        assertEquals(3, version.getChunkCount());
        assertTrue(version.getIsCurrent());
        assertTrue(version.getContentSnapshot().contains("不构成个体化诊断或用药建议"), "入库正文应追加免责声明");
        assertEquals(64, version.getFileHash().length());

        ArgumentCaptor<MedicalDocumentReview> reviewCaptor = ArgumentCaptor.forClass(MedicalDocumentReview.class);
        verify(reviewMapper).insert(reviewCaptor.capture());
        MedicalDocumentReview review = reviewCaptor.getValue();
        assertEquals("APPROVE", review.getAction());
        assertEquals("APPROVED", review.getResult());
        assertEquals("collector", review.getReviewer());
        assertEquals(3, review.getChunkSnapshotCount());

        verify(documentTagMapper, times(2)).insert(any(MedicalDocumentTag.class));
        verify(publisher).publishEvent(any(ChunkIndexEvent.class));
        verify(auditService).record(eq("COLLECTOR_INGEST"), eq("DOCUMENT"), eq("12345"),
                contains("自动发布=true"));
    }

    @Test
    void autoPublishDisabledCreatesDraftPendingReviewWithoutEvent() {
        CollectorIngestService.Outcome outcome = service.ingest(item("collector://catalog/hypertension", List.of()), false, "collector");

        assertFalse(outcome.published());
        ArgumentCaptor<MedicalDocument> docCaptor = ArgumentCaptor.forClass(MedicalDocument.class);
        verify(documentMapper).updateById(docCaptor.capture());
        assertEquals("PENDING", docCaptor.getValue().getReviewStatus());
        assertEquals("DRAFT", docCaptor.getValue().getStatus());
        assertNull(docCaptor.getValue().getPublishBy());

        ArgumentCaptor<MedicalDocumentReview> reviewCaptor = ArgumentCaptor.forClass(MedicalDocumentReview.class);
        verify(reviewMapper).insert(reviewCaptor.capture());
        assertEquals("SUBMIT", reviewCaptor.getValue().getAction());
        assertEquals("PENDING", reviewCaptor.getValue().getResult());
        verify(publisher, never()).publishEvent(any());
    }

    @Test
    void skipsDuplicateBySourceUrlWithoutWriting() {
        MedicalDocument existing = new MedicalDocument();
        existing.setId(99L);
        existing.setChunkCount(2);
        existing.setStatus("PUBLISHED");
        when(documentMapper.selectOne(any())).thenReturn(existing);

        CollectorIngestService.Outcome outcome = service.ingest(item("collector://catalog/hypertension", List.of()), true, "collector");

        assertTrue(outcome.skipped());
        assertTrue(outcome.published());
        assertEquals(99L, outcome.documentId());
        assertEquals(2, outcome.chunkCount());
        verify(documentMapper, never()).insert(any(MedicalDocument.class));
        verifyNoInteractions(parseService, versionMapper, reviewMapper, publisher);
    }

    @Test
    void skipsDuplicateByTitleWhenSourceUrlMissing() {
        MedicalDocument existing = new MedicalDocument();
        existing.setId(77L);
        existing.setChunkCount(4);
        existing.setStatus("DRAFT");
        when(documentMapper.selectOne(any())).thenReturn(existing);

        CollectorIngestService.Outcome outcome = service.ingest(item(null, List.of()), true, "collector");

        assertTrue(outcome.skipped());
        assertFalse(outcome.published());
        assertEquals(4, outcome.chunkCount());
        verify(documentMapper, never()).insert(any(MedicalDocument.class));
    }

    @Test
    void fallsBackToArticleCategoryWhenRequestedCodeMissing() {
        MedicalCategory article = category(400L, "ARTICLE");
        when(categoryMapper.selectOne(any())).thenReturn(null, article);

        CollectedItem unknownCategory = new CollectedItem("inbox", "x", "未知分类条目",
                "一、章节\n" + "这是一段足够长的健康科普正文，用于验证分类回落逻辑。".repeat(2),
                "DISEASE_UNKNOWN", "来源", "机构", "collector://inbox/x", null, List.of());
        service.ingest(unknownCategory, true, "collector");

        ArgumentCaptor<MedicalDocument> captor = ArgumentCaptor.forClass(MedicalDocument.class);
        verify(documentMapper).insert(captor.capture());
        assertEquals(400L, captor.getValue().getCategoryId());
    }

    @Test
    void rejectsTooShortContentBeforeAnyWrite() {
        CollectedItem shortItem = new CollectedItem("inbox", "s", "标题", "太短", "ARTICLE",
                "来源", "机构", null, null, List.of());

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> service.ingest(shortItem, true, "collector"));
        assertTrue(e.getMessage().contains("过短"), e.getMessage());
        verify(documentMapper, never()).insert(any(MedicalDocument.class));
        verifyNoInteractions(parseService, auditService);
    }

    @Test
    void governanceNormalizesAliasesDropsUnknownAndCapsTagsPerDocument() {
        knowledgeProperties.getTagGovernance().setWhitelist(List.of("儿童用药", "抗真菌", "高血压", "限盐"));
        knowledgeProperties.getTagGovernance().setAliasRules(List.of("儿童药=儿童用药"));
        knowledgeProperties.getTagGovernance().setMaxPerDocument(3);

        service.ingest(item("collector://catalog/governance",
                        List.of("　儿童药　", "儿童用药", "抗真菌", "未收录药", "高血压", "限盐")),
                true, "collector");

        ArgumentCaptor<MedicalTag> tagCaptor = ArgumentCaptor.forClass(MedicalTag.class);
        verify(tagMapper, times(3)).insert(tagCaptor.capture());
        assertEquals(List.of("儿童用药", "抗真菌", "高血压"),
                tagCaptor.getAllValues().stream().map(MedicalTag::getTagName).toList());
        verify(documentTagMapper, times(3)).insert(any(MedicalDocumentTag.class));
        verify(auditService).record(eq("COLLECTOR_INGEST"), eq("DOCUMENT"), eq("12345"), contains("忽略标签=2"));
    }

    @Test
    void governanceDisabledKeepsNormalizationButAllowsAnyTag() {
        knowledgeProperties.getTagGovernance().setEnabled(false);
        knowledgeProperties.getTagGovernance().setWhitelist(List.of("儿童用药"));
        knowledgeProperties.getTagGovernance().setMaxPerDocument(1);

        service.ingest(item("collector://catalog/governance-off", List.of("抗真菌药 ", "抗结核")), true, "collector");

        ArgumentCaptor<MedicalTag> tagCaptor = ArgumentCaptor.forClass(MedicalTag.class);
        verify(tagMapper, times(2)).insert(tagCaptor.capture());
        assertEquals(List.of("抗真菌药", "抗结核"),
                tagCaptor.getAllValues().stream().map(MedicalTag::getTagName).toList());
    }

    @Test
    void reusesExistingTagAndDeduplicatesTagNames() {
        MedicalTag existing = new MedicalTag();
        existing.setId(11L);
        existing.setTagName("高血压");
        when(tagMapper.selectOne(any())).thenReturn(existing, (MedicalTag) null);

        service.ingest(item("collector://catalog/hypertension", List.of("高血压", " 高血压 ", "限盐")), true, "collector");

        verify(tagMapper, times(2)).selectOne(any());
        verify(tagMapper, times(1)).insert(any(MedicalTag.class));
        verify(documentTagMapper, times(2)).insert(any(MedicalDocumentTag.class));
    }

    @Test
    void throwsWhenChunkingProducesNoChunks() {
        when(parseService.rebuildChunks(any(MedicalDocument.class), anyString(), any())).thenReturn(0);

        assertThrows(IllegalStateException.class,
                () -> service.ingest(item("collector://catalog/hypertension", List.of()), true, "collector"));
        verify(versionMapper, never()).insert(any(MedicalDocumentVersion.class));
        verify(publisher, never()).publishEvent(any());
    }
}
