package com.medical.knowledge;

import com.medical.entity.MedicalDocument;

/**
 * 文档解析流水线（需求 8 章）：上传 → 类型检查 → 解析 → 清洗 → 结构化提取 → 知识切片。
 * 解析任务状态机 PENDING → PARSING → PARSED / FAILED；终态同步回写文档与文件。
 */
public interface DocumentParseService {

    /** 切片参数（与接口 2.11 的校验一致） */
    public static class ChunkParams {
        public int minTokens;
        public int maxTokens;
        public int overlapTokens;
        public boolean splitBySection;
    }

    void runAsync(Long taskId);

    void execute(Long taskId);

    int rebuildChunks(MedicalDocument document, String text, ChunkParams params);

    ChunkParams defaultParams();

}
