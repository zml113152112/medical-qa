package com.medical.knowledge;

import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.config.KnowledgeProperties;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDate;

import com.medical.utils.TimeUtil;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
/**
 * MinIO（S3 兼容）对象存储实现。
 * - 对象键沿用「yyyyMM/sha256.ext」内容寻址，天然去重；
 * - storage_path 形如 minio://medical-knowledge/yyyyMM/sha256.ext；
 * - read() 兼容历史 local 绝对路径，支持从本地磁盘平滑迁移到 MinIO；
 * - 桶在创建时才按需检查/创建，避免 MinIO 尚未就绪时阻塞后端启动。
 */
@Component
@ConditionalOnProperty(prefix = "medical.knowledge.upload", name = "storage", havingValue = "minio")
public class MinioObjectStorage implements KnowledgeObjectStorage {

    private static final String PREFIX = "minio://";

    @Resource
    public KnowledgeProperties properties;

    private MinioClient client;
    private volatile boolean bucketEnsured;

    @PostConstruct
    public void init() {
        KnowledgeProperties.Minio cfg = properties.getMinio();
        this.client = MinioClient.builder()
                .endpoint(cfg.getEndpoint())
                .credentials(cfg.getAccessKey(), cfg.getSecretKey())
                .region(cfg.getRegion())
                .build();
    }

    @Override
    public String store(byte[] bytes, String ext, String sha256) {
        KnowledgeProperties.Minio cfg = properties.getMinio();
        String bucket = cfg.getBucket();
        String month = LocalDate.now().format(TimeUtil.YEAR_MONTH);
        String key = month + "/" + sha256 + "." + ext;
        try {
            ensureBucket(bucket, cfg.getRegion());
            try {
                client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build());
            } catch (Exception notFound) {
                client.putObject(PutObjectArgs.builder()
                        .bucket(bucket)
                        .object(key)
                        .stream(new ByteArrayInputStream(bytes), bytes.length, -1)
                        .contentType("application/octet-stream")
                        .build());
            }
        } catch (Exception e) {
            throw new BusinessException(ResultCode.FILE_STORAGE_UNAVAILABLE,
                    "MinIO 对象存储写入失败: " + e.getMessage());
        }
        return PREFIX + bucket + "/" + key;
    }

    @Override
    public byte[] read(String storagePath) throws IOException {
        if (storagePath == null || storagePath.isBlank()) {
            throw new IOException("原始文件定位符为空");
        }
        if (!storagePath.startsWith(PREFIX)) {
            // 兼容历史本地磁盘路径
            return Files.readAllBytes(Paths.get(storagePath));
        }
        String rest = storagePath.substring(PREFIX.length());
        int slash = rest.indexOf('/');
        if (slash <= 0 || slash == rest.length() - 1) {
            throw new IOException("无效的 MinIO 定位符: " + storagePath);
        }
        String bucket = rest.substring(0, slash);
        String key = rest.substring(slash + 1);
        try (InputStream in = client.getObject(
                GetObjectArgs.builder().bucket(bucket).object(key).build())) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("MinIO 读取失败: " + storagePath + " (" + e.getMessage() + ")", e);
        }
    }

    @Override
    public boolean delete(String storagePath) {
        if (storagePath == null || storagePath.isBlank()) {
            return false;
        }
        if (!storagePath.startsWith(PREFIX)) {
            // 兼容历史本地磁盘路径
            try {
                return Files.deleteIfExists(Paths.get(storagePath));
            } catch (IOException e) {
                return false;
            }
        }
        String rest = storagePath.substring(PREFIX.length());
        int slash = rest.indexOf('/');
        if (slash <= 0 || slash == rest.length() - 1) {
            return false;
        }
        try {
            client.removeObject(RemoveObjectArgs.builder()
                    .bucket(rest.substring(0, slash))
                    .object(rest.substring(slash + 1))
                    .build());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public String backend() {
        return "minio";
    }

    private void ensureBucket(String bucket, String region) throws Exception {
        if (bucketEnsured) {
            return;
        }
        synchronized (this) {
            if (!bucketEnsured) {
                boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
                if (!exists) {
                    client.makeBucket(MakeBucketArgs.builder().bucket(bucket).region(region).build());
                }
                bucketEnsured = true;
            }
        }
    }
}
