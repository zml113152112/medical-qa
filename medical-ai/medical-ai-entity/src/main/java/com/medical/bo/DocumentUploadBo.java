package com.medical.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** POST /api/v1/knowledge/document/upload 的 multipart 表单字段（file 单独接收） */
@Data
public class DocumentUploadBo {

    @Size(max = 512, message = "标题不能超过 512 字符")
    private String title;

    @NotBlank(message = "分类 ID 不能为空")
    private String categoryId;

    private String source;
    private String publisher;
    private String sourceUrl;
    private String version;
    private String publishDate;
    private String effectiveDate;
    private String expireDate;
    /** 逗号分隔的标签 ID */
    private String tagIds;
    @Size(max = 1024, message = "变更说明不能超过 1024 字符")
    private String changeNote;
}
