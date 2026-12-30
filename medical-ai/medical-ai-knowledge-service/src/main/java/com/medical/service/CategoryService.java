package com.medical.service;

import com.medical.bo.CategoryBo;
import com.medical.bo.CategoryStatusBo;
import com.medical.vo.CategoryTreeVO;
import java.util.List;

/** 知识分类业务（接口设计 2.14）：分类树、增删改、启停。 */
public interface CategoryService {

    List<CategoryTreeVO> tree(String categoryType, boolean publicOnly);

    CategoryTreeVO create(CategoryBo request);

    CategoryTreeVO update(Long id, CategoryBo request);

    boolean delete(Long id);

    boolean changeStatus(Long id, CategoryStatusBo request);

}
