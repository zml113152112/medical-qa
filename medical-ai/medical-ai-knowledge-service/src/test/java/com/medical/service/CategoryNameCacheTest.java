package com.medical.service;

import com.medical.entity.MedicalCategory;
import com.medical.mapper.MedicalCategoryMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 分类字典本地缓存单测：命中缓存不重复查库、失效后重新加载。 */
class CategoryNameCacheTest {

    @Test
    void cachesCategoriesAndReloadsAfterInvalidate() {
        MedicalCategoryMapper mapper = Mockito.mock(MedicalCategoryMapper.class);
        MedicalCategory c = new MedicalCategory();
        c.setId(100L);
        c.setCategoryName("疾病百科");
        when(mapper.selectList(null)).thenReturn(List.of(c));

        CategoryNameCache cache = new CategoryNameCache();
        cache.categoryMapper = mapper;
        assertEquals(Map.of(100L, "疾病百科"), cache.names());
        assertEquals(Map.of(100L, "疾病百科"), cache.names());
        verify(mapper, times(1)).selectList(null);

        cache.invalidate();
        assertEquals(Map.of(100L, "疾病百科"), cache.names());
        verify(mapper, times(2)).selectList(null);
    }
}
