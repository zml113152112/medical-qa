package com.medical.vo;

import lombok.Data;
import java.util.List;

/** 搜索空白/低命中词聚合项（来自 ES 搜索事件索引） */
@Data
public class SearchGapWordVO {
    private String keyword;
    private long count;
    private String firstSeen;
    private String lastSeen;
    private List<String> sources;
}
