package com.medical.collector;

import java.time.LocalDate;
import java.util.List;

/**
 * 采集到的一条待入库医疗知识（数据源无关的中间模型）。
 *
 * @param sourceName  采集源名称（对应 medical.collector.sources[].name）
 * @param externalId  数据源内条目 ID（幂等/日志用，可空）
 * @param title       文档标题
 * @param content     正文（纯文本，可含「一、」等章节标题，由 DocumentParseService 切片）
 * @param categoryCode 分类编码（如 DISEASE_CARDIO / DRUG / EXAMINATION / ARTICLE）
 * @param source      来源（如 公开科普/指南整理）
 * @param publisher   发布机构
 * @param sourceUrl   原文/采集标识地址（去重键之一，可空）
 * @param publishDate 发布日期（可空）
 * @param tags        标签名称列表（可空）
 */
public record CollectedItem(String sourceName,
                            String externalId,
                            String title,
                            String content,
                            String categoryCode,
                            String source,
                            String publisher,
                            String sourceUrl,
                            LocalDate publishDate,
                            List<String> tags) {
}
