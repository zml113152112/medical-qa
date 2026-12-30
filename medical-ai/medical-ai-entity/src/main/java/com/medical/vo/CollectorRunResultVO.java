package com.medical.vo;

import java.util.ArrayList;
import java.util.List;
import lombok.Data;

/** POST /api/v1/knowledge/collector/run：一次采集运行结果。 */
@Data
public class CollectorRunResultVO {

    /** 本次请求范围：ALL 或具体数据源名 */
    private String source;
    /** OK / PARTIAL / FAIL */
    private String result;
    private int fetched;
    private int inserted;
    private int skipped;
    private int failed;
    private int chunks;
    private int published;
    /** 采集后立即向量化回填成功的切片数 */
    private int vectorized;
    /** 向量化失败切片数 */
    private int vectorizeFailed;
    /** 向量化回填因已有任务在执行而顺延（由定时回填补齐） */
    private boolean vectorizeDeferred;
    private String vectorizeMessage;
    private long durationMs;
    private String finishTime;
    private List<CollectorSourceResultVO> sources = new ArrayList<>();
}
