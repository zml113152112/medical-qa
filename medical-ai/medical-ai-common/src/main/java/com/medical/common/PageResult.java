package com.medical.common;

import com.baomidou.mybatisplus.core.metadata.IPage;

import java.util.List;
import lombok.Getter;
import lombok.Setter;

/**
 * 统一分页结构（接口设计 0.2）：records / total / pageNum / pageSize / pages。
 */
@Getter
@Setter
public class PageResult<T> {

    private List<T> records;
    private long total;
    private long pageNum;
    private long pageSize;
    private long pages;

    public static <T> PageResult<T> of(IPage<T> page) {
        PageResult<T> result = new PageResult<>();
        result.records = page.getRecords();
        result.total = page.getTotal();
        result.pageNum = page.getCurrent();
        result.pageSize = page.getSize();
        result.pages = page.getPages();
        return result;
    }

    public static <T> PageResult<T> of(List<T> records, long total, long pageNum, long pageSize) {
        PageResult<T> result = new PageResult<>();
        result.records = records;
        result.total = total;
        result.pageNum = pageNum;
        result.pageSize = pageSize;
        result.pages = pageSize <= 0 ? 0 : (total + pageSize - 1) / pageSize;
        return result;
    }
}
