package com.medical.bo;

import lombok.Data;

/** GET /api/v1/knowledge/document/{id}/chunks 查询参数。 */
@Data
public class ChunkPageBo {

    /** ENABLED / DISABLED，可空 */
    private String status;
    private int pageNum = 1;
    private int pageSize = 20;
}
