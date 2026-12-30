package com.medical;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 管理后台服务启动类（medical-qa-admin-service，端口 8081）。
 *
 * <p>只提供管理后台所需能力：登录/登出/当前用户、系统健康与信息、管理员初始化、
 * 管理端反馈审核列表。知识库管理接口由 knowledge-service 提供，问答由 mini-service 提供。</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@MapperScan("com.medical.mapper")
public class MedicalAdminApplication {

    public static void main(String[] args) {
        SpringApplication.run(MedicalAdminApplication.class, args);
    }
}
