package com.medical.vo;

import java.util.List;
import lombok.Data;

/**
 * 历史记录响应（GET /api/v1/ai/history）。
 */
@Data
public class HistoryVO {

    private int total;
    private List<SessionVO> sessions;
}
