package com.medical.bo;

import jakarta.validation.constraints.Size;

import java.util.List;
import lombok.Data;

/** PUT /api/v1/knowledge/document/{id}：仅允许修改元数据，日期格式 yyyy-MM-dd */
@Data
public class DocumentUpdateBo {

    @Size(max = 512, message = "标题不能超过 512 字符")
    private String title;
    private String categoryId;
    private String source;
    private String publisher;
    private String sourceUrl;
    private String publishDate;
    private String effectiveDate;
    private String expireDate;
    private List<String> tagIds;
    @Size(max = 1024, message = "变更说明不能超过 1024 字符")
    private String changeNote;
}
