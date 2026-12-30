package com.medical.rag;

import com.medical.ai.KnowledgeCandidate;
import com.medical.ai.ModelResponse;

import java.util.List;

/**
 * RAG 流程执行结果。
 *
 * @param answer     最终回答（已通过输出安全检测）
 * @param prompt     构建出的完整 Prompt（便于审计与后续接真实模型）
 * @param references 可追溯的参考资料
 * @param provider   实际使用的模型供应商
 * @param outputSafe 输出安全检测是否通过
 * @param usage      大模型真实 Token 用量（mock 或响应无 usage 时为 null）
 */
public record RagResult(
        String answer,
        String prompt,
        List<KnowledgeCandidate> references,
        String provider,
        boolean outputSafe,
        ModelResponse usage
) {
    public RagResult(String answer, String prompt, List<KnowledgeCandidate> references,
                     String provider, boolean outputSafe) {
        this(answer, prompt, references, provider, outputSafe, null);
    }
}
