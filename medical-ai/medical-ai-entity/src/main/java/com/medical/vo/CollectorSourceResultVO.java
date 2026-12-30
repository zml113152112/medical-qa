package com.medical.vo;

import lombok.Data;

/** 单个采集源在一次运行中的结果。 */
@Data
public class CollectorSourceResultVO {

    private String source;
    private String type;
    private int fetched;
    private int inserted;
    private int skipped;
    private int failed;
    private int chunks;
    private long durationMs;
    private String error;
}
