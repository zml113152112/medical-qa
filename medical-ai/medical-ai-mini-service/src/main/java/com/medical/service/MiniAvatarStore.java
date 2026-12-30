package com.medical.service;

import org.springframework.core.io.Resource;
import org.springframework.web.multipart.MultipartFile;

/**
 * 小程序用户头像存储（本地目录，容器内挂载独立数据卷 /app/data/mini，重建容器不丢失）。
 * 仅接受 png/jpg/jpeg/webp/gif 图片并限制大小；文件名由服务端生成（userId_时间戳.ext），
 * 读取时用严格正则校验，杜绝路径穿越。
 */
public interface MiniAvatarStore {

    record StoredAvatar(String filename, String url) {
    }

    StoredAvatar store(Long userId, MultipartFile file);

    Resource load(String filename);

    String contentTypeOf(String filename);

    /** 删除服务端生成的头像文件（事务回滚清理用），返回是否实际删除。 */
    boolean delete(String filename);

}
