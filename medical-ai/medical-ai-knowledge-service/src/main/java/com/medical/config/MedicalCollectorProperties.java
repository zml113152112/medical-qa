package com.medical.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 医疗数据采集配置（medical.collector.*）。
 *
 * <p>后台采集服务把内置权威科普语料、本地投稿箱与可配置的 HTTP JSON 源采集为知识文档，
 * 经现有「文档 → 切片 → 审核/发布 → 向量化 → ES 同步」链路进入检索白名单。
 * 默认 auto-publish=true（仅对配置的数据源生效，采集入库会写 COLLECTOR_INGEST 审计与自动审核记录）；
 * 设为 false 时采集结果落为待审核草稿，由人工在管理后台审核发布。</p>
 */
@ConfigurationProperties(prefix = "medical.collector")
@Getter
@Setter
public class MedicalCollectorProperties {

    /** 采集总开关（关闭后定时任务与手动触发接口均拒绝执行） */
    private boolean enabled = true;
    /** 采集入库后是否自动审核通过并发布进入检索白名单（false 时手动触发落 DRAFT/PENDING 待人工审核） */
    private boolean autoPublish = true;
    /** 定时采集是否自动发布（默认 true）：为 true 时定时任务无视 autoPublish=false，直接审核通过并发布；手动接口仍按 autoPublish（或请求体 autoPublish 覆盖） */
    private boolean scheduledAutoPublish = true;
    /** 定时采集 cron（默认每小时整点） */
    private String cron = "0 0 * * * *";
    /** 应用启动完成后是否立即采集一次（默认关闭，避免每次重启都跑） */
    private boolean runOnStartup = false;
    /** 采集创建/审核/发布使用的操作人标识（写入 created_by / reviewer / publish_by） */
    private String operator = "collector";
    /** 单次采集最多入库条数 */
    private int maxItemsPerRun = 50;
    /** 采集入库后是否立即触发一次向量化回填（使新切片尽快可被 ES 向量路检索） */
    private boolean triggerVectorization = true;
    /** HTTP JSON 数据源连接/读取超时（毫秒） */
    private int httpTimeoutMs = 5000;
    /** 每条采集内容追加的合规说明，避免被视为个体化诊疗建议 */
    private String disclaimer = "【说明】本内容为面向公众的健康科普整理，不构成个体化诊断或用药建议；如有不适请及时就医。";
    /** 采集数据源列表 */
    private List<SourceConfig> sources = new ArrayList<>();

    /** 单个采集源配置：type 决定由哪个 CollectorSource 处理（catalog | inbox | http） */
    @Getter
    @Setter
    public static class SourceConfig {
        /** 唯一名称，手动触发时可按名称指定 */
        private String name;
        /** catalog（内置语料）| inbox（本地目录）| http（JSON 接口） */
        private String type;
        private boolean enabled = true;

        // ---- catalog ----
        /** classpath 资源路径 */
        private String resource = "collector/medical-catalog.json";

        // ---- inbox ----
        /** 本地投稿箱目录（相对工作目录或绝对路径） */
        private String dir = "./data/collector/inbox";

        // ---- inbox / http 共用 ----
        /** 分类编码（CategoryCode，如 DISEASE_CARDIO / DRUG / EXAMINATION / ARTICLE），缺省或无法匹配时回落 ARTICLE */
        private String categoryCode = "ARTICLE";

        // ---- http ----
        /** JSON 接口地址（GET） */
        private String url;
        /** 条目数组在响应 JSON 中的路径（点号分隔，如 data.items；空则取根） */
        private String itemsPath = "items";
        /** 自定义请求头 */
        private Map<String, String> headers = new LinkedHashMap<>();
        private String idField = "id";
        private String titleField = "title";
        private String contentField = "content";
        private String categoryField;
        private String sourceField;
        private String publisherField;
        private String sourceUrlField;
        private String publishDateField;
        private String tagsField;

    }
}
