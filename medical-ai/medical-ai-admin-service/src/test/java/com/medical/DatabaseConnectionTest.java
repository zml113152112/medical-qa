package com.medical;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 任务五：数据库连接测试（集成测试）。
 *
 * <p>需先执行 docker compose up -d，再以 -Dmqa.integration=true 运行；
 * 普通 mvn test 会跳过本测试，保证无 Docker 环境下也能完成编译与单元测试。</p>
 */
@EnabledIfSystemProperty(named = "mqa.integration", matches = "true")
@SpringBootTest
class DatabaseConnectionTest {

    @Autowired
    private DataSource dataSource;

    @Test
    void shouldConnectToPostgresql() throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT 1")) {
            assertTrue(resultSet.next());
            assertEquals(1, resultSet.getInt(1));
        }
    }

    @Test
    void pgvectorExtensionShouldBeEnabled() throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(
                     "SELECT extname FROM pg_extension WHERE extname = 'vector'")) {
            assertTrue(resultSet.next(), "pgvector 扩展应已启用");
            assertEquals("vector", resultSet.getString(1));
        }
    }

    @Test
    void initSqlShouldCreateTables() throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(
                     "SELECT count(*) FROM information_schema.tables "
                             + "WHERE table_schema = 'public' AND table_type = 'BASE TABLE'")) {
            assertTrue(resultSet.next());
            assertTrue(resultSet.getInt(1) >= 13, "初始化脚本应创建至少 13 张业务表");
        }
    }
}
