package com.medical.rag.es;

import com.medical.vo.RagEsReindexVO;
import com.medical.vo.RagEsSyncStatusVO;

/**
 * ES 索引同步编排：写路径事务提交后的事件同步 + 定时补偿 + 全量重建 + 状态查询。
 *
 * <p>ES 是检索副本而非真源：事件同步失败只记日志（{@code lastResult=FAIL: ...}），
 * 不影响知识库写操作；漏掉的差异由定时补偿（默认 5 分钟）自动修复。</p>
 */
public interface EsSyncService {

    void onChunkIndexEvent(ChunkIndexEvent event);

    void scheduledCompensate();

    EsIndexService.CompensateResult compensate();

    RagEsReindexVO reindex();

    RagEsSyncStatusVO status();

}
