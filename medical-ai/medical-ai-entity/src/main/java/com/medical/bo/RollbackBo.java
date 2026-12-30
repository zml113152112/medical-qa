package com.medical.bo;

import jakarta.validation.constraints.Size;
import lombok.Data;

/** POST /api/v1/knowledge/document/{id}/version/{versionNo}/rollback */
@Data
public class RollbackBo {

    @Size(max = 1024, message = "变更说明不能超过 1024 字符")
    private String changeNote;
}
