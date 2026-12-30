package com.medical.vo;

import java.util.List;
import lombok.Data;

/** GET /api/v1/knowledge/document/{id} 详情（接口设计 2.4） */
@Data
public class DocumentDetailVO extends DocumentVO {

    private String contentPreview;
    private List<TagVO> tags;
    private List<VersionVO> versions;
    private String parseError;
}
