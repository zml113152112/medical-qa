package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 由零命中搜索词生成采集建议草稿（仅写入 suggestions 目录，不自动采集发布） */
@Data
public class SearchGapDraftBo {
    @NotBlank(message = "keyword 不能为空")
    private String keyword;
    private String categoryType;
}
