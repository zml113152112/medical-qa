package com.medical.vo;

import lombok.Data;

/** POST /api/v1/system/token/count 返回：文本 Token 估算明细。 */
@Data
public class TokenCountVO {

    /** 原文长度（Java String.length，UTF-16 单元） */
    private Integer textLength;
    /** 字符数（Unicode 码点） */
    private Integer characters;
    /** 中文/日韩字符及全角标点数 */
    private Integer cjkCharacters;
    /** 其他非空白字符数（英文/数字/半角符号） */
    private Integer otherCharacters;
    /** 估算 Token 数 */
    private Integer estimatedTokens;
    /** 回显目标模型（可选） */
    private String model;
    /** 估算规则说明 */
    private String rule;
}
