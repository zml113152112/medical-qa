package com.medical.bo;

import java.util.Map;
import lombok.Data;

/** PUT /api/v1/knowledge/chunk/{id} */
@Data
public class ChunkUpdateBo {

    private String title;
    private String content;
    /** scope / contraindication / evidenceLevel / keywords */
    private Map<String, Object> contextMeta;
    private String sourcePage;
}
