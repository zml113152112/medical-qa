package com.medical.service.impl;

import com.medical.config.EventIndexProperties;
import com.medical.rag.es.EsEventClient;
import com.medical.rag.es.EventDocFactory;
import com.medical.security.AuthContext;
import com.medical.service.AuditService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.annotation.Resource;
/**
 * 平台操作日志写入：全部异步进入 ES 独立索引 medical_audit_event-*，不再写 PostgreSQL。
 * detail 统一脱敏，禁止写入密码、token 与患者身份信息；ES 故障不阻断主业务。
 */
@Service
@Slf4j
public class AuditServiceImpl implements AuditService {

    @Resource
    public EsEventClient eventClient;
    @Resource
    public EventDocFactory eventDocFactory;
    @Resource
    public EventIndexProperties eventProperties;

    public void record(String operation, String targetType, String targetId, String detail) {
        try {
            eventClient.publish(eventProperties.getAuditWriteAlias(),
                    eventDocFactory.auditEvent(AuthContext.operator(), operation,
                            targetType, targetId, detail, currentIp()));
        } catch (Exception e) {
            log.warn("操作日志 ES 写入跳过: {}", e.getMessage());
        }
    }

    private String currentIp() {
        try {
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
                return attrs.getRequest().getRemoteAddr();
            }
        } catch (Exception ignored) {
            // 非 Web 调用上下文
        }
        return null;
    }
}
