package com.medical.vo;

import lombok.Data;

/** GET /knowledge/rag/es/sync-status：ES 索引同步与补偿状态。 */
@Data
public class RagEsSyncStatusVO {

    /** 当前生效的召回引擎：pgvector | es */
    private String retriever;
    /** 索引同步开关（medical.rag.es.sync.enabled） */
    private boolean syncEnabled;
    /** 定时补偿 cron */
    private String compensateCron;
    /** 同步任务是否正在执行 */
    private boolean running;
    /** 最近一次同步结果：NONE | OK | FAIL: 原因 */
    private String lastResult;
    /** 最近一次补偿/重建完成时间 */
    private String lastCompensateTime;
    /** 最近一次补偿/重建写入条数 */
    private int lastUpserted;
    /** 最近一次补偿删除条数 */
    private long lastDeleted;
    /** 最近一次补偿/重建耗时（毫秒） */
    private long lastDurationMs;
}
