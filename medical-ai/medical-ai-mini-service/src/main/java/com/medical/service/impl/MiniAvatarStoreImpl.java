package com.medical.service.impl;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import com.medical.service.MiniAvatarStore;

import jakarta.annotation.Resource;
/**
 * 小程序用户头像存储（本地目录，容器内挂载独立数据卷 /app/data/mini，重建容器不丢失）。
 * 仅接受 png/jpg/jpeg/webp/gif 图片并限制大小；文件名由服务端生成（userId_时间戳.ext），
 * 读取时用严格正则校验，杜绝路径穿越。
 */
@Component
@Slf4j
public class MiniAvatarStoreImpl implements MiniAvatarStore {

    private static final Set<String> ALLOWED_EXT = Set.of("png", "jpg", "jpeg", "webp", "gif");
    private static final String URL_PREFIX = "/api/v1/mini/user/avatar/";

    @Resource
    public com.medical.wechat.WeChatProperties properties;

    /** 保存头像文件，返回可访问的 URL 路径 */
    public StoredAvatar store(Long userId, org.springframework.web.multipart.MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new com.medical.common.BusinessException(com.medical.common.ResultCode.PARAM_INVALID, "请选择头像文件");
        }
        if (file.getSize() > properties.getAvatarMaxBytes()) {
            throw new com.medical.common.BusinessException(com.medical.common.ResultCode.PARAM_INVALID,
                    "头像文件不能超过 " + (properties.getAvatarMaxBytes() / 1024 / 1024) + "MB");
        }
        String ext = extensionOf(file);
        if (ext == null) {
            throw new com.medical.common.BusinessException(com.medical.common.ResultCode.PARAM_INVALID,
                    "头像仅支持 png / jpg / jpeg / webp / gif 图片");
        }
        // 扩展名/Content-Type 可被伪造，必须按文件魔数校验真实图片格式（CR-017）
        validateMagic(file, ext);
        try {
            Path dir = avatarDir();
            Files.createDirectories(dir);
            String filename = userId + "_" + System.currentTimeMillis() + "." + ext;
            Path target = dir.resolve(filename).normalize();
            if (!target.startsWith(dir)) {
                throw new com.medical.common.BusinessException(com.medical.common.ResultCode.PARAM_INVALID, "文件名非法");
            }
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            log.info("小程序头像已保存: user={} file={} size={}B", userId, filename, file.getSize());
            return new StoredAvatar(filename, URL_PREFIX + filename);
        } catch (com.medical.common.BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("保存小程序头像失败: {}", e.getMessage());
            throw new com.medical.common.BusinessException(com.medical.common.ResultCode.INTERNAL_ERROR, "头像保存失败");
        }
    }

    /** 按文件名读取头像；非法名称或不存在抛出业务异常 */
    public org.springframework.core.io.Resource load(String filename) {
        if (filename == null || !filename.matches("^\\d+_\\d+\\.(png|jpg|jpeg|webp|gif)$")) {
            throw new com.medical.common.BusinessException(com.medical.common.ResultCode.NOT_FOUND, "头像不存在");
        }
        Path dir = avatarDir();
        Path target = dir.resolve(filename).normalize();
        if (!target.startsWith(dir) || !Files.isRegularFile(target)) {
            throw new com.medical.common.BusinessException(com.medical.common.ResultCode.NOT_FOUND, "头像不存在");
        }
        return new org.springframework.core.io.FileSystemResource(target);
    }

    /** 删除服务端生成的头像文件；文件名格式与 load() 保持一致，杜绝路径穿越。 */
    public boolean delete(String filename) {
        if (filename == null || !filename.matches("^\\d+_\\d+\\.(png|jpg|jpeg|webp|gif)$")) {
            return false;
        }
        Path dir = avatarDir();
        Path target = dir.resolve(filename).normalize();
        if (!target.startsWith(dir)) {
            return false;
        }
        try {
            return Files.deleteIfExists(target);
        } catch (IOException e) {
            log.warn("删除头像文件 {} 失败: {}", filename, e.getMessage());
            return false;
        }
    }

    public String contentTypeOf(String filename) {
        String lower = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        if (lower.endsWith(".gif")) {
            return "image/gif";
        }
        return "image/jpeg";
    }

    private Path avatarDir() {
        return Paths.get(properties.getAvatarDir()).toAbsolutePath().normalize();
    }

    /** 按文件头魔数校验真实图片格式，防止伪装成图片的脚本/可执行文件被存储与回显（CR-017）。 */
    private void validateMagic(org.springframework.web.multipart.MultipartFile file, String ext) {
        byte[] head;
        try (InputStream in = file.getInputStream()) {
            head = in.readNBytes(16);
        } catch (IOException e) {
            throw new com.medical.common.BusinessException(com.medical.common.ResultCode.PARAM_INVALID,
                    "无法读取头像文件");
        }
        boolean ok = switch (ext) {
            case "png" -> startsWith(head, new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
            case "jpg", "jpeg" -> startsWith(head, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});
            case "gif" -> startsWith(head, "GIF87a".getBytes(StandardCharsets.US_ASCII))
                    || startsWith(head, "GIF89a".getBytes(StandardCharsets.US_ASCII));
            case "webp" -> head.length >= 12
                    && startsWith(head, "RIFF".getBytes(StandardCharsets.US_ASCII))
                    && startsWith(Arrays.copyOfRange(head, 8, 12), "WEBP".getBytes(StandardCharsets.US_ASCII));
            default -> false;
        };
        if (!ok) {
            throw new com.medical.common.BusinessException(com.medical.common.ResultCode.PARAM_INVALID,
                    "头像文件内容与声明的图片类型不符");
        }
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        if (bytes == null || bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private String extensionOf(org.springframework.web.multipart.MultipartFile file) {
        String contentType = file.getContentType();
        if (contentType != null) {
            switch (contentType.toLowerCase(Locale.ROOT)) {
                case "image/png":
                    return "png";
                case "image/jpeg":
                case "image/jpg":
                    return "jpg";
                case "image/webp":
                    return "webp";
                case "image/gif":
                    return "gif";
                default:
                    break;
            }
        }
        String original = file.getOriginalFilename();
        if (original != null) {
            int dot = original.lastIndexOf('.');
            if (dot >= 0) {
                String ext = original.substring(dot + 1).toLowerCase(Locale.ROOT);
                if (ALLOWED_EXT.contains(ext)) {
                    return ext;
                }
            }
        }
        return null;
    }
}
