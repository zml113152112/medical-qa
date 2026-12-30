package com.medical.controller;

import com.medical.bo.RagSearchBo;
import com.medical.common.ApiResponse;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.rag.HybridHit;
import com.medical.rag.HybridSearchEngine;
import com.medical.security.RequireRole;
import com.medical.vo.RagSearchHitVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.List;

import jakarta.annotation.Resource;
/** 混合检索调试接口（不调用大模型，用于核对白名单过滤与词法/向量打分；自动跟随当前召回引擎）。 */
@Tag(name = "RAG 检索调试", description = "混合检索命中与打分明细（retriever=pgvector|es）")
@Validated
@RequireRole({"ADMIN", "REVIEWER", "AI_REVIEWER"})
@Controller
@ResponseBody
@RequestMapping("/api/v1/knowledge/rag")
public class RagDebugController {

    @Resource
    public HybridSearchEngine hybridSearchEngine;

    @Operation(summary = "混合检索调试（仅白名单知识）")
    @GetMapping("/search")
    public ApiResponse search(@Valid @ModelAttribute RagSearchBo bo) {
        String question = bo.getQuestion();
        if (question == null || question.isBlank()) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "question 不能为空");
        }
        int k = Math.min(20, Math.max(1, bo.getTopK()));
        String retriever = hybridSearchEngine.name();
        List<RagSearchHitVO> result = hybridSearchEngine.search(question.trim(), k).stream()
                .map(hit -> toVO(hit, retriever))
                .toList();
        return ApiResponse.ok(result);
    }

    private static RagSearchHitVO toVO(HybridHit hit, String retriever) {
        RagSearchHitVO vo = new RagSearchHitVO();
        vo.setChunkId(hit.chunkId());
        vo.setDocumentId(hit.documentId());
        vo.setDocumentTitle(hit.documentTitle());
        vo.setChunkTitle(hit.title());
        String content = hit.content();
        vo.setContentPreview(content == null ? null : content.substring(0, Math.min(200, content.length())));
        vo.setSectionPath(hit.sectionPath());
        vo.setSourcePage(hit.sourcePage());
        vo.setPublisher(hit.publisher());
        vo.setVersion(hit.version());
        vo.setLexicalScore(round(hit.lexicalScore()));
        vo.setVectorScore(round(hit.vectorScore()));
        vo.setScore(round(hit.score()));
        vo.setRetriever(retriever);
        return vo;
    }

    private static double round(double value) {
        return Math.round(value * 10000.0d) / 10000.0d;
    }
}
