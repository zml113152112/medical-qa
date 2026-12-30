package com.medical.controller;

import com.medical.bo.DocumentQueryBo;
import com.medical.bo.DocumentReplaceBo;
import com.medical.bo.DocumentTagsBo;
import com.medical.bo.DocumentUpdateBo;
import com.medical.bo.DocumentUploadBo;
import com.medical.bo.OfflineBo;
import com.medical.bo.PublishBo;
import com.medical.bo.ReviewBo;
import com.medical.bo.RollbackBo;
import com.medical.common.ApiResponse;
import com.medical.security.RequireRole;
import com.medical.service.DocumentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;

import jakarta.annotation.Resource;
/** 知识文档接口（需求 7.3 的 1~8 + 版本管理 9~11、标签关联 29）。 */
@Tag(name = "知识文档管理", description = "上传、分页、详情、修改、删除、审核、发布、下线、版本、标签")
@Validated
@RequireRole({"ADMIN", "REVIEWER", "AI_REVIEWER"})
@Controller
@ResponseBody
@RequestMapping("/api/v1/knowledge/document")
public class DocumentController {

    @Resource
    public DocumentService documentService;

    @Operation(summary = "1. 上传文档（multipart，返回 documentId / parseTaskId）")
    @RequireRole("ADMIN")
    @PostMapping("/upload")
    public ApiResponse upload(@RequestParam("file") MultipartFile file,
                              @Valid @ModelAttribute DocumentUploadBo bo) {
        return ApiResponse.ok(documentService.upload(file, bo));
    }

    @Operation(summary = "2. 文档分页")
    @GetMapping("/page")
    public ApiResponse page(@Valid @ModelAttribute DocumentQueryBo bo) {
        return ApiResponse.ok(documentService.page(bo));
    }

    @Operation(summary = "3. 文档详情")
    @GetMapping("/{id}")
    public ApiResponse detail(@PathVariable("id") Long id) {
        return ApiResponse.ok(documentService.detail(id));
    }

    @Operation(summary = "4. 修改文档元数据（生成新版本）")
    @RequireRole("ADMIN")
    @PutMapping("/{id}")
    public ApiResponse update(@PathVariable("id") Long id,
                              @Valid @RequestBody DocumentUpdateBo bo) {
        return ApiResponse.ok(documentService.update(id, bo));
    }

    @Operation(summary = "5. 删除文档（级联清理切片与向量行）")
    @RequireRole("ADMIN")
    @DeleteMapping("/{id}")
    public ApiResponse delete(@PathVariable("id") Long id) {
        return ApiResponse.ok(documentService.delete(id));
    }

    @Operation(summary = "6. 审核文档")
    @RequireRole({"ADMIN", "REVIEWER", "AI_REVIEWER"})
    @PostMapping("/{id}/review")
    public ApiResponse review(@PathVariable("id") Long id,
                              @Valid @RequestBody ReviewBo bo) {
        return ApiResponse.ok(documentService.review(id, bo));
    }

    @Operation(summary = "7. 发布文档（需审核通过）")
    @RequireRole("ADMIN")
    @PostMapping("/{id}/publish")
    public ApiResponse publish(@PathVariable("id") Long id,
                               @RequestBody(required = false) PublishBo bo) {
        return ApiResponse.ok(documentService.publish(id, bo));
    }

    @Operation(summary = "8. 下线文档")
    @RequireRole("ADMIN")
    @PostMapping("/{id}/offline")
    public ApiResponse offline(@PathVariable("id") Long id,
                               @RequestBody(required = false) OfflineBo bo) {
        return ApiResponse.ok(documentService.offline(id, bo));
    }

    @Operation(summary = "9. 替换文件（新版本 + 重新解析）")
    @RequireRole("ADMIN")
    @PostMapping("/{id}/file")
    public ApiResponse replaceFile(@PathVariable("id") Long id,
                                   @RequestParam("file") MultipartFile file,
                                   @Valid @ModelAttribute DocumentReplaceBo bo) {
        return ApiResponse.ok(documentService.replaceFile(id, file, bo.getChangeNote()));
    }

    @Operation(summary = "10. 版本列表")
    @GetMapping("/{id}/versions")
    public ApiResponse versions(@PathVariable("id") Long id) {
        return ApiResponse.ok(documentService.versions(id));
    }

    @Operation(summary = "11. 版本回滚（生成新版本号，不覆盖历史）")
    @RequireRole("ADMIN")
    @PostMapping("/{id}/version/{versionNo}/rollback")
    public ApiResponse rollback(@PathVariable("id") Long id,
                                @PathVariable("versionNo") String versionNo,
                                @RequestBody(required = false) RollbackBo bo) {
        return ApiResponse.ok(documentService.rollback(id, versionNo, bo));
    }

    @Operation(summary = "29. 设置文档标签（全量覆盖）")
    @RequireRole("ADMIN")
    @PutMapping("/{id}/tags")
    public ApiResponse setTags(@PathVariable("id") Long id,
                               @RequestBody DocumentTagsBo bo) {
        return ApiResponse.ok(documentService.setTags(id, bo == null ? new DocumentTagsBo() : bo));
    }
}
