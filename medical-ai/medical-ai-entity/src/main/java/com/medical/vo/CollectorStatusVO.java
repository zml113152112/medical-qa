package com.medical.vo;

import java.util.ArrayList;
import java.util.List;
import lombok.Data;

/** GET /api/v1/knowledge/collector/status：医疗数据采集服务状态与最近一次运行结果。 */
@Data
public class CollectorStatusVO {

    private boolean enabled;
    private boolean autoPublish;
    /** 定时采集是否自动发布（true 时定时任务忽略 autoPublish=false，入库直接审核通过并发布） */
    private boolean scheduledAutoPublish;
    private String cron;
    private boolean runOnStartup;
    private String operator;
    private int maxItemsPerRun;
    private boolean triggerVectorization;
    /** 采集入库创建的文档总数（created_by = operator） */
    private long collectedDocuments;
    private boolean running;
    /** NONE / OK / PARTIAL / FAIL: 原因 */
    private String lastResult;
    private String lastRunTime;
    private String lastSource;
    private int lastFetched;
    private int lastInserted;
    private int lastSkipped;
    private int lastFailed;
    private int lastChunks;
    private int lastPublished;
    private int lastVectorized;
    private boolean lastVectorizeDeferred;
    private long lastDurationMs;
    private String lastError;
    private List<SourceInfo> sources = new ArrayList<>();
    private List<CollectorSourceResultVO> lastSources = new ArrayList<>();

    /** 已配置的数据源概要 */
    @Data
    public static class SourceInfo {
        private String name;
        private String type;
        private boolean enabled;

        public SourceInfo() {
        }

        public SourceInfo(String name, String type, boolean enabled) {
            this.name = name;
            this.type = type;
            this.enabled = enabled;
        }

    }
}
