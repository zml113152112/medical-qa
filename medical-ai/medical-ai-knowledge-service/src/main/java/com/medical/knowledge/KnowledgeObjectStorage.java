package com.medical.knowledge;

import java.io.IOException;

/**
 * 知识库原始文档二进制存储抽象。
 * local：写入本地磁盘；minio：写入 S3 兼容对象存储。
 * storage_path 保存实现相关的定位符，解析层统一通过 read() 取回字节，
 * 因此历史本地路径与 MinIO 路径可以长期共存、平滑迁移。
 */
public interface KnowledgeObjectStorage {

    /** 按「月份/内容 SHA-256.扩展名」去重写入，返回可持久化到数据库的定位符 */
    String store(byte[] bytes, String ext, String sha256);

    /** 依据定位符读取原始文件字节；支持本后端历史遗留的本地绝对路径 */
    byte[] read(String storagePath) throws IOException;

    /** 依据定位符删除原始文件；返回是否实际删除，失败或不匹配返回 false */
    boolean delete(String storagePath);

    /** 存储后端标识，用于健康检查与运维展示 */
    String backend();
}
