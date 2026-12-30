package com.medical.service;

import com.medical.common.PageResult;
import com.medical.bo.ChunkRebuildBo;
import com.medical.bo.ChunkStatusBo;
import com.medical.bo.ChunkUpdateBo;
import com.medical.entity.MedicalChunk;
import com.medical.vo.ChunkVO;
import java.util.Map;

/** 知识切片业务（接口设计 2.11）：分页、重建、编辑、启停。 */
public interface ChunkService {

    PageResult<ChunkVO> page(Long documentId, String status, int pageNum, int pageSize);

    Map<String, Object> rebuild(Long documentId, ChunkRebuildBo request);

    ChunkVO update(Long chunkId, ChunkUpdateBo request);

    boolean changeStatus(Long chunkId, ChunkStatusBo request);

    ChunkVO toVO(MedicalChunk chunk);

}
