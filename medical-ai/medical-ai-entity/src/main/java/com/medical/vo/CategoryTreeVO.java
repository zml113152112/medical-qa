package com.medical.vo;

import java.util.List;
import lombok.Data;

/** GET /api/v1/knowledge/category/tree 与 /knowledge/public/categories 的树形节点 */
@Data
public class CategoryTreeVO {

    private String id;
    private String parentId;
    private String categoryCode;
    private String categoryName;
    private String categoryType;
    private Integer sortOrder;
    private String status;
    private long documentCount;
    private List<CategoryTreeVO> children;
}
