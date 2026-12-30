package com.medical.bo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** POST /api/v1/knowledge/tag/merge：合并源标签到目标标签 */
@Data
public class TagMergeBo {

    @NotNull(message = "源标签不能为空")
    private Long sourceId;

    @NotNull(message = "目标标签不能为空")
    private Long targetId;

    /** true 只预演统计，不迁移也不删除 */
    private Boolean dryRun = Boolean.FALSE;
}
