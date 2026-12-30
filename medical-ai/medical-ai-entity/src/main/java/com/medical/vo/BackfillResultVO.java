package com.medical.vo;

import java.time.LocalDateTime;
import lombok.Data;

/** 向量化回填一次执行的结果。 */
@Data
public class BackfillResultVO {

    private int scanned;
    private int indexed;
    private int failed;
    private int skipped;
    private boolean force;
    private String provider;
    private int dimension;
    private long durationMs;
    private LocalDateTime finishTime;
}
