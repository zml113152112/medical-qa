package com.medical.vo;

import java.util.List;
import lombok.Data;

/** GET /api/v1/knowledge/dashboard/overview 响应 */
@Data
public class DashboardVO {

    private long documentTotal;
    private long publishedTotal;
    private long pendingReviewTotal;
    private long parsingTotal;
    private long parseFailedTotal;
    private long chunkTotal;
    private long expiringSoonTotal;
    private long categoryTotal;
    private long tagTotal;
    private List<RecentDocument> recentDocuments;

    @Data
    public static class RecentDocument {
        private String id;
        private String title;
        private String status;
        private String createTime;

    }
}
