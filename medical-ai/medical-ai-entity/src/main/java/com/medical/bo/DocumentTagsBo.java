package com.medical.bo;

import java.util.List;
import lombok.Data;

/** PUT /api/v1/knowledge/document/{id}/tags：全量覆盖关联 */
@Data
public class DocumentTagsBo {

    private List<String> tagIds;
}
