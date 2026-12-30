package com.medical.bo;

import lombok.Data;

/** POST /api/v1/knowledge/collector/run 请求体（可选）：不传时采集全部启用数据源。 */
@Data
public class CollectorRunBo {

    /** 只采集指定名称的数据源（对应 medical.collector.sources[].name），为空则全部启用源 */
    private String source;
    /** 本次最多入库条数，为空取 medical.collector.max-items-per-run */
    private Integer limit;
    /** 本次是否自动审核发布（可选）：为空取 medical.collector.auto-publish；true 直接发布，false 落待审核草稿 */
    private Boolean autoPublish;
}
