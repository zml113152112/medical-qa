package com.medical.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.medical.common.enums.RoleCodeEnum;
/**
 * 知识库管理配置（medical.knowledge.*），见接口设计第 5 节。
 */
@ConfigurationProperties(prefix = "medical.knowledge")
@Getter
@Setter
public class KnowledgeProperties {

    private final Upload upload = new Upload();
    private final Minio minio = new Minio();
    private final Chunk chunk = new Chunk();
    private final Parse parse = new Parse();
    private final Review review = new Review();
    private final Auth auth = new Auth();
    private final TagCleanup tagCleanup = new TagCleanup();
    private final TagGovernance tagGovernance = new TagGovernance();

    /** 30 天内到期统计阈值 */
    private int expiringSoonDays = 30;

    @Getter
    @Setter
    public static class Upload {
        private List<String> allowedTypes = Arrays.asList(
                "pdf", "doc", "docx", "txt", "html", "htm", "xls", "xlsx");
        /** 与 spring.servlet.multipart.max-file-size 一致 */
        private String maxFileSize = "50MB";
        /** local | minio（MinIO 后续接入） */
        private String storage = "local";
        private String localDir = "./data/knowledge";

        /** 把 50MB / 512KB / 1024 之类的配置解析为字节数 */
        public long maxFileSizeBytes() {
            String s = maxFileSize.trim().toUpperCase();
            long unit = 1L;
            if (s.endsWith("MB")) { unit = 1024L * 1024L; s = s.substring(0, s.length() - 2); }
            else if (s.endsWith("KB")) { unit = 1024L; s = s.substring(0, s.length() - 2); }
            else if (s.endsWith("GB")) { unit = 1024L * 1024L * 1024L; s = s.substring(0, s.length() - 2); }
            try {
                return (long) (Double.parseDouble(s.trim()) * unit);
            } catch (NumberFormatException e) {
                return 50L * 1024L * 1024L;
            }
        }
    }

    /** MinIO / S3 兼容对象存储配置（storage=minio 时生效） */
    @Getter
    @Setter
    public static class Minio {
        /** S3 兼容服务地址，如 http://127.0.0.1:9000 */
        private String endpoint = "http://127.0.0.1:9000";
        private String accessKey = "CHANGE_ME_MINIO_ACCESS_KEY";
        private String secretKey = "";
        private String bucket = "medical-knowledge";
        private String region = "us-east-1";

    }

    @Getter
    @Setter
    public static class Chunk {
        private int minTokens = 500;
        private int maxTokens = 800;
        private int overlapTokens = 100;
        private boolean splitBySection = true;

    }

    @Getter
    @Setter
    public static class Parse {
        private boolean async = true;
        private int maxRetry = 3;

    }

    @Getter
    @Setter
    public static class Review {
        private boolean requireParsed = true;

    }

    /** 定时清理无引用自动标签（tag_code 前缀 COLLECT_，且创建时间早于宽限期） */
    @Getter
    @Setter
    public static class TagCleanup {
        private boolean enabled = true;
        /** 每日清理 cron，默认 03:50（采集整点之后） */
        private String cron = "0 50 3 * * *";
        /** 宽限期（天）：创建不足该天数的标签不清理，避免与进行中的采集绑定竞争 */
        private int graceDays = 7;
        /** 单次最多处理条数 */
        private int maxPerRun = 1000;
    }

    /**
     * 标签规范治理（采集自动标签）：名称规范化、别名映射、白名单、单篇数量上限。
     * 基础规范化（全半角/空白/首尾符号/长度）始终生效；enabled=false 仅关闭白名单、别名与上限限制。
     */
    @Getter
    @Setter
    public static class TagGovernance {
        private boolean enabled = true;
        /** true：自动建标签必须命中 whitelist（白名单为空时不做限制，避免配置缺失导致标签全部丢失） */
        private boolean whitelistEnabled = true;
        /** 单篇最多自动绑定标签数 */
        private int maxPerDocument = 8;
        /** 标签名最大长度（规范化时截断） */
        private int maxNameLength = 40;
        /** 标签名最小长度（小于视为无效输入丢弃） */
        private int minNameLength = 2;
        /** 自动标签白名单（规范展示名）；可用 Nacos medical.knowledge.tag-governance.whitelist 覆盖 */
        private List<String> whitelist = new ArrayList<>();
        /**
         * 别名规则，格式 "别名=规范名"（别名与规范名均按大小写不敏感匹配）。
         * 使用字符串列表而非 Map：Spring Boot 绑定 Map 时会剔除中文键，列表元素的中文可正常绑定。
         */
        private List<String> aliasRules = new ArrayList<>();
        /** 手工绑定单篇文档的标签数量上限（PUT /knowledge/document/{id}/tags） */
        private int maxDocumentTags = 20;
        /** 标签总量预警阈值 */
        private int warningTagCount = 5000;
        /** 标签总量严重阈值 */
        private int criticalTagCount = 20000;
        /** 无引用自动标签数预警阈值 */
        private int orphanWarningCount = 100;
        /** 热度 Top N 默认返回条数 */
        private int hotLimitDefault = 10;
        /** 热度 Top N 上限 */
        private int hotLimitMax = 50;
    }

    @Getter
    @Setter
    public static class Auth {
        /** token 有效期（秒） */
        private long tokenTtlSeconds = 7200;
        /** 首次启动且 sys_user 无用户时创建的管理员密码（由环境变量注入，BCrypt 加盐存储；为空时禁止初始化） */
        private String defaultAdminPassword = "";
        /** 默认关闭，避免未配置口令的环境出现弱口令账号 */
        private boolean initAdmin = false;
        /** 启动时确保 AI 审核专用账号存在（默认关闭，且必须提供口令） */
        private boolean initReviewer = false;
        private String defaultReviewerUsername = "ai_reviewer";
        private String defaultReviewerPassword = "";
        private String defaultReviewerRole = RoleCodeEnum.AI_REVIEWER.name();

    }
}
