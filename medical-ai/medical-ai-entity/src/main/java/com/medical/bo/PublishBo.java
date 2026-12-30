package com.medical.bo;

import lombok.Data;

/** POST /api/v1/knowledge/document/{id}/publish */
@Data
public class PublishBo {

    private String effectiveDate;
    private String expireDate;
}
