package com.medical.bo;

import lombok.Data;

/** POST /api/v1/knowledge/document/{id}/chunk/rebuild（需求 8 章：500~800 Token / 80~120 重叠） */
@Data
public class ChunkRebuildBo {

    private Integer minTokens;
    private Integer maxTokens;
    private Integer overlapTokens;
    private Boolean splitBySection;
}
