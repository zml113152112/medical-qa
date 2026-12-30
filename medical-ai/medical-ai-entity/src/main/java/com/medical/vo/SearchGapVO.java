package com.medical.vo;

import lombok.Data;
import java.util.List;

/** 搜索空白分析结果：给后台提供采集方向 */
@Data
public class SearchGapVO {
    private int days;
    private long totalSearches;
    private long zeroHitSearches;
    private long lowHitSearches;
    private List<SearchGapWordVO> zeroHitWords;
    private List<SearchGapWordVO> lowHitWords;
}
