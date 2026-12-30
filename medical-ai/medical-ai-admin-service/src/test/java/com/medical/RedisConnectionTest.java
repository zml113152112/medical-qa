package com.medical;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 任务五：Redis 连接测试（集成测试，验收标准要求返回 PONG）。
 *
 * <p>需先执行 docker compose up -d，再以 -Dmqa.integration=true 运行。</p>
 */
@EnabledIfSystemProperty(named = "mqa.integration", matches = "true")
@SpringBootTest
class RedisConnectionTest {

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Test
    void redisShouldReturnPong() {
        String pong = redisTemplate.execute((RedisCallback<String>) connection -> connection.ping());
        assertEquals("PONG", pong);
    }
}
