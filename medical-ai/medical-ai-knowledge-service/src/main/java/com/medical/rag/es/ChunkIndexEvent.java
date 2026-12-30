package com.medical.rag.es;

/**
 * 知识切片索引同步事件：业务事务提交后由 {@link EsSyncService} 消费，刷新或删除该文档在 ES 中的检索副本。
 *
 * @param documentId 文档 ID
 * @param type       REFRESH（按当前合规切片重灌该文档）| DELETE（删除该文档全部副本）
 */
public record ChunkIndexEvent(Long documentId, Type type) {

    public enum Type {
        REFRESH,
        DELETE
    }

    public static ChunkIndexEvent refresh(Long documentId) {
        return new ChunkIndexEvent(documentId, Type.REFRESH);
    }

    public static ChunkIndexEvent delete(Long documentId) {
        return new ChunkIndexEvent(documentId, Type.DELETE);
    }
}
