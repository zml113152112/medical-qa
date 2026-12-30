package com.medical.vo;

import java.util.List;
import lombok.Data;

/**
 * 单条问答消息。
 */
@Data
public class MessageVO {

    private String messageId;
    private String role;
    private String content;
    private String createTime;
    private List<ReferenceVO> references;
}
