package com.medical.knowledge;

import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.config.KnowledgeProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;

import com.medical.utils.TimeUtil;
import jakarta.annotation.Resource;
/** 本地磁盘对象存储（默认实现，零外部依赖；亦可读取历史本地路径） */
@Component
@ConditionalOnProperty(prefix = "medical.knowledge.upload", name = "storage",
        havingValue = "local", matchIfMissing = true)
public class LocalObjectStorage implements KnowledgeObjectStorage {

    @Resource
    public KnowledgeProperties properties;

    @Override
    public String store(byte[] bytes, String ext, String sha256) {
        String month = LocalDate.now().format(TimeUtil.YEAR_MONTH);
        Path path = Paths.get(properties.getUpload().getLocalDir(), month, sha256 + "." + ext)
                .toAbsolutePath().normalize();
        try {
            Files.createDirectories(path.getParent());
            if (!Files.exists(path)) {
                Files.write(path, bytes);
            }
        } catch (IOException e) {
            throw new BusinessException(ResultCode.FILE_STORAGE_UNAVAILABLE, "本地文件存储写入失败");
        }
        return path.toString();
    }

    @Override
    public byte[] read(String storagePath) throws IOException {
        return Files.readAllBytes(Paths.get(storagePath));
    }

    @Override
    public boolean delete(String storagePath) {
        if (storagePath == null || storagePath.isBlank() || storagePath.startsWith("minio://")) {
            // MinIO 定位符不是本地路径，交由 MinIO 后端处理，避免误删/吞异常（CR-013）
            return false;
        }
        try {
            return Files.deleteIfExists(Paths.get(storagePath));
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public String backend() {
        return "local";
    }
}
