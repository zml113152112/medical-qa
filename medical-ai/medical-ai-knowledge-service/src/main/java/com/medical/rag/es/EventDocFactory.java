package com.medical.rag.es;

import com.medical.security.AuthContext;
import com.medical.utils.HashUtil;
import com.medical.utils.SensitiveInfoMasker;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 构造写入 ES 的搜索事件与平台操作日志文档。
 * 关键词与详情统一脱敏；用户与 IP 仅保存不可逆短哈希，不存 openid / 令牌 / 明文 IP。
 */
@Component
public class EventDocFactory {

    /** 搜索事件文档：与 medical_search_events_template.json 字段严格一致 */
    public Map<String, Object> searchEvent(String keyword, String categoryType,
                                           int pageNum, int pageSize, int hitCount,
                                           int returnedCount, long latencyMs) {
        String masked = SensitiveInfoMasker.mask(keyword == null ? "" : keyword.trim());
        String clean = masked.toLowerCase().replaceAll("\\s+", " ");
        Map<String, Object> doc = base();
        doc.put("event_type", "public_search");
        doc.put("keyword", masked);
        doc.put("keyword_clean", clean);
        doc.put("category_type", categoryType);
        doc.put("page_num", pageNum);
        doc.put("page_size", pageSize);
        doc.put("hit_count", hitCount);
        doc.put("returned_count", returnedCount);
        doc.put("zero_hit", hitCount == 0);
        doc.put("low_hit", hitCount <= 2);
        doc.put("latency_ms", (int) Math.min(Integer.MAX_VALUE, Math.max(0, latencyMs)));
        return doc;
    }

    /** 平台操作日志文档：与 medical_audit_events_template.json 字段严格一致 */
    public Map<String, Object> auditEvent(String operator, String operation, String targetType,
                                          String targetId, String detail, String ip) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("@timestamp", Instant.now().toString());
        doc.put("event_id", UUID.randomUUID().toString());
        doc.put("operator", safe(operator, 64));
        doc.put("operation", safe(operation, 64));
        doc.put("target_type", safe(targetType, 64));
        doc.put("target_id", safe(targetId, 64));
        doc.put("detail_masked", SensitiveInfoMasker.mask(detail));
        doc.put("service", "medical-qa-knowledge-service");
        doc.put("role_code", safe(AuthContext.roleCode(), 32));
        HttpServletRequest request = currentRequest();
        if (request != null) {
            doc.put("http_method", safe(request.getMethod(), 16));
            doc.put("request_path", safe(request.getRequestURI(), 256));
            doc.put("status_code", 200);
        }
        doc.put("result", "SUCCESS");
        doc.put("ip", safe(ip, 64));
        doc.put("trace_id", traceId(request));
        return doc;
    }

    private Map<String, Object> base() {
        HttpServletRequest request = currentRequest();
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("@timestamp", Instant.now().toString());
        doc.put("event_id", UUID.randomUUID().toString());
        doc.put("source", source(request));
        doc.put("user_key", userKey(request));
        doc.put("client_ip_hash", hash16(clientIp(request)));
        doc.put("trace_id", traceId(request));
        return doc;
    }

    private HttpServletRequest currentRequest() {
        try {
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
                return attrs.getRequest();
            }
        } catch (Exception ignored) {
            // 非 Web 上下文
        }
        return null;
    }

    private String source(HttpServletRequest request) {
        if (request == null) return "api";
        String explicit = request.getHeader("X-Client-Source");
        if (explicit != null && !explicit.isBlank()) return safe(explicit, 32);
        String ua = request.getHeader("User-Agent");
        if (ua == null) return "api";
        if (ua.contains("MicroMessenger")) return "mp-weixin";
        if (ua.contains("Mozilla")) return "h5";
        return "api";
    }

    private String userKey(HttpServletRequest request) {
        String operator = AuthContext.operator();
        if (!"anonymous".equals(operator) && operator != null && !operator.isBlank()) {
            return hash16("user:" + operator);
        }
        if (request == null) return "anonymous";
        String auth = request.getHeader("Authorization");
        if (auth != null && !auth.isBlank()) return hash16("token:" + auth);
        return hash16("anon:" + clientIp(request) + ":" + request.getHeader("User-Agent"));
    }

    private String traceId(HttpServletRequest request) {
        if (request == null) return null;
        return safe(request.getHeader("X-Trace-Id"), 64);
    }

    private String clientIp(HttpServletRequest request) {
        if (request == null) return "";
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) return forwarded.split(",")[0].trim();
        String real = request.getHeader("X-Real-IP");
        return real != null && !real.isBlank() ? real.trim() : request.getRemoteAddr();
    }

    private String hash16(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return HashUtil.sha256(raw).substring(0, 16);
    }

    private String safe(String value, int max) {
        if (value == null) return null;
        return value.length() > max ? value.substring(0, max) : value;
    }
}
