package com.medical.vo;

import lombok.Data;

/** GET /knowledge/vectorization/status 响应。 */
@Data
public class VectorizationStatusVO {

    private long total;
    private long indexed;
    private long pending;
    private long failed;
    /** 当前 RAG 白名单视图中的切片数 */
    private long eligible;
    /** 覆盖率 0~100 */
    private double coverage;
    private String provider;
    private int dimension;
    /** pgvector 列实际类型，如 vector(512)，用于核对模型维度与库结构是否一致 */
    private String dbVectorType;
    private String retriever;
    private boolean running;
    private BackfillResultVO lastResult;
}
