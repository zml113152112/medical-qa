package com.medical.service.impl;

import com.medical.vo.HealthVO;
import com.medical.vo.SystemInfoVO;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import com.medical.service.SystemService;

import jakarta.annotation.Resource;
/**
 * 系统健康与信息服务。
 *
 * <p>应用自身状态始终为 UP（验收标准 8）；数据库、Redis 的连通性作为 components 明细输出，
 * 便于在未启动 Docker 的本地开发环境下也能通过健康检查接口验收。</p>
 */
@Service
public class SystemServiceImpl implements SystemService {

    private static final String APP_VERSION = "1.1.0";
    private static final String STAGE = "phase-5-microservice";
    private static final String API_PREFIX = "/api/v1";

    @Resource
    public ObjectProvider<DataSource> dataSourceProvider;
    @Resource
    public ObjectProvider<StringRedisTemplate> redisTemplateProvider;

    @Value("${spring.application.name:medical-qa-admin-service}")
    private String applicationName;

    /** 模型供应商配置值（问答链路的真实调用在 mini-service，这里仅展示配置项） */
    @Value("${medical.ai.provider:mock}")
    private String aiProvider;

    public HealthVO health() {
        Map<String, String> components = new LinkedHashMap<>();
        components.put("application", "UP");
        components.put("database", probeDatabase());
        components.put("redis", probeRedis());
        components.put("modelProvider", aiProvider);

        HealthVO vo = new HealthVO();
        vo.setStatus("UP");
        vo.setApplication(applicationName);
        vo.setVersion(APP_VERSION);
        vo.setStage(STAGE);
        vo.setProvider(aiProvider);
        vo.setComponents(components);
        vo.setTimestamp(System.currentTimeMillis());
        return vo;
    }

    public SystemInfoVO info() {
        SystemInfoVO vo = new SystemInfoVO();
        vo.setName(applicationName);
        vo.setVersion(APP_VERSION);
        vo.setStage(STAGE);
        vo.setDescription("医疗健康知识科普问答系统 · 管理后台服务（admin-service）");
        vo.setProvider(aiProvider);
        vo.setJavaVersion(System.getProperty("java.version"));
        vo.setApiPrefix(API_PREFIX);
        return vo;
    }

    /** 数据库连通性探测：SELECT 1，带 3 秒超时避免无数据库时阻塞健康检查接口 */
    private String probeDatabase() {
        DataSource dataSource = dataSourceProvider.getIfAvailable();
        if (dataSource == null) {
            return "NOT_CONFIGURED";
        }
        try {
            return CompletableFuture.supplyAsync(() -> {
                try (Connection connection = dataSource.getConnection();
                     Statement statement = connection.createStatement();
                     ResultSet resultSet = statement.executeQuery("SELECT 1")) {
                    return resultSet.next() && resultSet.getInt(1) == 1 ? "UP" : "DOWN";
                } catch (Exception e) {
                    return "UNAVAILABLE";
                }
            }).get(3, TimeUnit.SECONDS);
        } catch (Exception e) {
            return "UNAVAILABLE";
        }
    }

    /** Redis 连通性探测：PING，带 2 秒超时避免拖慢健康检查接口 */
    private String probeRedis() {
        StringRedisTemplate template = redisTemplateProvider.getIfAvailable();
        if (template == null) {
            return "NOT_CONFIGURED";
        }
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    String pong = template.execute((RedisCallback<String>) connection -> connection.ping());
                    return "PONG".equalsIgnoreCase(pong) ? "UP" : "DOWN";
                } catch (Exception e) {
                    return "UNAVAILABLE";
                }
            }).get(2, TimeUnit.SECONDS);
        } catch (Exception e) {
            return "UNAVAILABLE";
        }
    }
}
