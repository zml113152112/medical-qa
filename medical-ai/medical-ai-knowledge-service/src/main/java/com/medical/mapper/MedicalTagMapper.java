package com.medical.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.medical.entity.MedicalTag;
import com.medical.vo.TagHotVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** medical_tag */
@Mapper
public interface MedicalTagMapper extends BaseMapper<MedicalTag> {

    /** 热度 Top N：按文档引用次数降序，不分页、不扫全表返回 */
    @Select("""
            SELECT t.id AS "tagId", t.tag_name AS "tagName", t.tag_code AS "tagCode",
                   COUNT(*) AS "refCount"
            FROM medical_document_tag dt
            JOIN medical_tag t ON t.id = dt.tag_id
            GROUP BY t.id, t.tag_name, t.tag_code
            ORDER BY "refCount" DESC, t.id ASC
            LIMIT #{limit}
            """)
    List<TagHotVO> selectHotTags(@Param("limit") int limit);
}
