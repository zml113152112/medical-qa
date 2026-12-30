@echo off
setlocal
title [Docker 全栈启动脚本 / START HERE] 医疗健康知识问答系统
cd /d "%~dp0"

echo.
echo ====================================================================
echo   *** [Docker 全栈启动脚本 / START HERE] 医疗健康知识问答系统 ***
echo   部署目录: %~dp0
echo   一键构建并启动 13 个常驻容器 + 2 个初始化任务:
echo     Nacos 3(注册/配置中心) / PostgreSQL 16+pgvector / Redis 7 / MinIO 对象存储 / 本地 BGE 语义模型(512维)
echo     Spring Cloud Gateway 网关(8088) / 3 个后端微服务(admin 8081 / mini 8082 / knowledge 8083) / Vue3 管理后台 / uni-app H5 站
    Elasticsearch 8.17(9200, IK 分词+医疗词典) / Kibana 8.17(5601, Data View: medical_chunk_read)
echo ====================================================================
echo.

where docker >nul 2>nul
if errorlevel 1 goto :nodocker
docker info >nul 2>nul
if errorlevel 1 goto :nodocker

set "COMPOSE_DIR=%~dp0deploy\docker"
if not exist "%COMPOSE_DIR%\docker-compose.yml" goto :missing
cd /d "%COMPOSE_DIR%"

echo [1/3] 构建镜像并启动全栈服务（首次构建约需 3-8 分钟；Nacos 先就绪并自动导入配置）...
docker compose up -d --build
if errorlevel 1 goto :failed
echo.

echo [2/3] 容器状态（首次启动后端/语义模型需要 1-2 分钟完成健康检查）...
docker compose ps
echo.

echo [3/3] 访问入口（所有接口经 Spring Cloud Gateway 8088 统一入口，三个后端服务端口不对外暴露）:
echo   管理后台  : http://localhost:5173/#/login       (账号见 README)
echo   小程序H5  : http://localhost:5174/#/pages/index/index
echo   网关接口  : http://localhost:8088/swagger-ui.html
echo   网关健康  : http://localhost:8088/actuator/health
echo   Nacos控制台: http://localhost:8849  (服务列表 / 配置管理 medical-qa-*.yaml)
echo   语义模型  : http://localhost:8090/health
echo   MinIO控制台: http://localhost:9001  (账号见 deploy\docker\.env)
echo   ES/Kibana  : http://localhost:9200/_cluster/health  ^|  http://localhost:5601  (Discover 选 medical_chunk_read)
echo.
echo   查看日志  : docker compose logs -f --tail=100
echo   停止服务  : 双击 Docker停止.bat      查看状态 : 双击 Docker状态.bat
echo   数据卷    : postgres-data / redis-data / knowledge-data / nacos-data / es-data（停止不会删除）
echo.
echo   提示: 本脚本与「一键启动.bat」使用相同端口，请勿同时运行；
echo         需要并行时修改 deploy\docker\.env 中的 PORT_* 端口。
echo.
pause
exit /b 0

:nodocker
echo [错误] 未检测到可用的 Docker Desktop / Docker Engine。
echo        请先安装并启动 Docker Desktop（https://www.docker.com/products/docker-desktop/），
echo        或直接使用本目录的「一键启动.bat」本地运行。
echo.
pause
exit /b 1

:missing
echo [错误] 找不到 %COMPOSE_DIR%\docker-compose.yml，请确认部署目录完整。
echo.
pause
exit /b 1

:failed
echo [错误] docker compose up 执行失败，请查看上方输出或运行:
echo        cd /d "%COMPOSE_DIR%" ^&^& docker compose logs --tail=100
echo.
pause
exit /b 1
