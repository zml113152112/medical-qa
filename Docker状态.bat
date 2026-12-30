@echo off
setlocal
title [Docker 全栈状态] 医疗健康知识问答系统
cd /d "%~dp0"

echo ====================================================================
echo   [Docker 全栈状态] 医疗健康知识问答系统
echo ====================================================================
echo.

set "COMPOSE_DIR=%~dp0deploy\docker"
cd /d "%COMPOSE_DIR%"
docker compose ps
echo.
echo 访问入口: 管理后台 http://localhost:5173/#/login  ^|  H5 http://localhost:5174  ^|  Nacos http://localhost:8849  ^|  语义模型 http://localhost:8090/health  ^|  MinIO http://localhost:9001  ^|  ES http://localhost:9200  ^|  Kibana http://localhost:5601
echo 网关入口: 接口文档 http://localhost:8088/swagger-ui.html  ^|  网关健康 http://localhost:8088/actuator/health  （后端 8081/8082/8083 仅容器内访问）
echo 查看日志: docker compose logs -f --tail=100
echo.
pause
exit /b 0
