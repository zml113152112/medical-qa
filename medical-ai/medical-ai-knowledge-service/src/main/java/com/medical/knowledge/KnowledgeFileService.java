package com.medical.knowledge;

import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;

/**
 * 知识文件服务：类型/大小/魔数/SHA-256 校验、对象存储与多格式正文抽取。
 * 对应需求 8 章「文件类型检查、文档解析、内容清洗」与错误码 3001/3002/3011/4010/3004。
 * 二进制落地由 {@link KnowledgeObjectStorage} 负责，支持 local 与 minio 两种后端。
 */
public interface KnowledgeFileService {

    /** 校验并落地的文件元数据（内部数据载体） */
    public static class StoredFile {
        public String originalName;
        public String extension;
        public String fileType;
        public String mimeType;
        public long size;
        public String sha256;
        public String storagePath;
    }

    StoredFile validateAndStore(MultipartFile file);

    String extractText(String fileType, String storagePath) throws IOException;

    /**
     * 按定位符删除原始文件（删除文档或事务回滚清理用）。
     * 返回是否删除成功；后端与定位符不匹配时不删除并返回 false，由调用方记录告警。
     */
    boolean deleteStoredFile(String storageType, String storagePath);

}
