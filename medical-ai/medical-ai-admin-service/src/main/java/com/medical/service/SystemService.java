package com.medical.service;

import com.medical.vo.HealthVO;
import com.medical.vo.SystemInfoVO;

/**
 * 系统健康与信息服务。
 *
 * <p>应用自身状态始终为 UP（验收标准 8）；数据库、Redis 的连通性作为 components 明细输出，
 * 便于在未启动 Docker 的本地开发环境下也能通过健康检查接口验收。</p>
 */
public interface SystemService {

    HealthVO health();

    SystemInfoVO info();

}
