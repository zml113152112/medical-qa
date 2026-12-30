package com.medical.service;

import com.medical.common.PageResult;
import com.medical.bo.DocumentQueryBo;
import com.medical.bo.DocumentTagsBo;
import com.medical.bo.DocumentUpdateBo;
import com.medical.bo.DocumentUploadBo;
import com.medical.bo.OfflineBo;
import com.medical.bo.PublishBo;
import com.medical.bo.ReviewBo;
import com.medical.bo.RollbackBo;
import com.medical.entity.MedicalDocument;
import com.medical.vo.DocumentDetailVO;
import com.medical.vo.DocumentVO;
import com.medical.vo.PublishResultVO;
import com.medical.vo.ReviewRecordVO;
import com.medical.vo.ReviewResultVO;
import com.medical.vo.UploadResultVO;
import com.medical.vo.VersionVO;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;
import java.util.Map;

/**
 * 知识文档业务（接口设计 2.2~2.10、2.13、2.14 标签关联）。
 * 落实三态状态机与 3.2 前置条件矩阵；所有写操作落审计日志。
 */
public interface DocumentService {

    UploadResultVO upload(MultipartFile file, DocumentUploadBo form);

    PageResult<DocumentVO> page(DocumentQueryBo query);

    DocumentDetailVO detail(Long id);

    DocumentVO update(Long id, DocumentUpdateBo request);

    boolean delete(Long id);

    ReviewResultVO review(Long id, ReviewBo request);

    PublishResultVO publish(Long id, PublishBo request);

    boolean offline(Long id, OfflineBo request);

    UploadResultVO replaceFile(Long id, MultipartFile file, String changeNote);

    Map<String, Object> rollback(Long id, String versionNo, RollbackBo request);

    List<VersionVO> versions(Long id);

    PageResult<DocumentVO> reviewTodo(int pageNum, int pageSize, String categoryId);

    List<ReviewRecordVO> reviewRecords(Long id);

    boolean setTags(Long id, DocumentTagsBo request);

    MedicalDocument requireDocument(Long id);

}
