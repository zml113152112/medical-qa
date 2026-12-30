package com.medical.service;

import com.medical.entity.MedicalCategory;
import com.medical.mapper.MedicalCategoryMapper;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import jakarta.annotation.Resource;
/**
 * 分类名称本地只读缓存（管理端分页 VO 装配热路径优化）。
 *
 * <p>分类表体量小、变更低频，用 60 秒 TTL 的全量字典替代每页一次 selectBatchIds，
 * 分类增删改时由 {@link CategoryService} 主动失效；DB 异常时返回空字典而不阻塞分页。</p>
 */
@Component
public class CategoryNameCache {

    private static final long TTL_MILLIS = 60_000L;

    @Resource
    public MedicalCategoryMapper categoryMapper;
    private volatile Map<Long, String> names = Collections.emptyMap();
    private volatile long loadedAt = 0L;

    public Map<Long, String> names() {
        long now = System.currentTimeMillis();
        if (now - loadedAt < TTL_MILLIS && !names.isEmpty()) {
            return names;
        }
        synchronized (this) {
            if (now - loadedAt < TTL_MILLIS && !names.isEmpty()) {
                return names;
            }
            try {
                Map<Long, String> fresh = categoryMapper.selectList(null).stream()
                        .filter(c -> c != null && c.getId() != null)
                        .collect(Collectors.toMap(MedicalCategory::getId,
                                c -> c.getCategoryName() == null ? "" : c.getCategoryName(),
                                (a, b) -> a));
                names = fresh.isEmpty() ? Collections.emptyMap() : new ConcurrentHashMap<>(fresh);
                loadedAt = System.currentTimeMillis();
            } catch (Exception ignored) {
                loadedAt = now;
            }
            return names;
        }
    }

    public void invalidate() {
        loadedAt = 0L;
        names = Collections.emptyMap();
    }
}
