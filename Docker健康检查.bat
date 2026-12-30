@echo off
setlocal
title [Docker 全栈健康检查] 医疗健康知识问答系统
cd /d "%~dp0"

echo ====================================================================
echo   [Docker 全栈健康检查] 医疗健康知识问答系统
echo   对应报告: docs\health-check-2026-12-24.md
echo ====================================================================
echo.

set "COMPOSE_DIR=%~dp0deploy\docker"
set "BACKEND_HEALTH=http://127.0.0.1:8088/api/v1/system/health"

echo [1/4] Docker 引擎
docker info --format "  ServerVersion={{.ServerVersion}}  OSType={{.OSType}}"
if errorlevel 1 (
  echo   [FAIL] Docker 引擎未就绪，请先启动 Docker Desktop
  goto :end
)
echo.

echo [2/4] 容器运行状态
cd /d "%COMPOSE_DIR%"
docker compose ps
echo.
echo 逐容器健康检查:
call :check_container medical-qa-postgres
call :check_container medical-qa-redis
call :check_container medical-qa-minio
call :check_container medical-qa-embedding
call :check_container medical-qa-nacos
call :check_container medical-qa-knowledge-service
call :check_container medical-qa-mini-service
call :check_container medical-qa-admin-service
call :check_container medical-qa-gateway
call :check_container medical-qa-admin-web
call :check_container medical-qa-h5-web
call :check_container medical-qa-es
call :check_container medical-qa-kibana
echo.

echo [3/4] 经网关(8088)的后端健康检查接口 %BACKEND_HEALTH%
curl -s --max-time 8 "%BACKEND_HEALTH%"
echo.
curl -s --max-time 8 "%BACKEND_HEALTH%" | findstr /C:"\"status\":\"UP\"" >nul
if errorlevel 1 (
  echo   [WARN] 服务未返回 status=UP，请等待启动完成或查看日志
) else (
  echo   [PASS] 服务 status=UP
)
echo.

echo [4/4] 访问入口 HTTP 状态码
call :check_url "管理后台" "http://127.0.0.1:5173/"
call :check_url "H5 页面" "http://127.0.0.1:5174/"
call :check_url "Swagger 文档(网关)" "http://127.0.0.1:8088/swagger-ui.html"
call :check_url "网关健康" "http://127.0.0.1:8088/actuator/health"
call :check_url "Nacos 控制台" "http://127.0.0.1:8849/"
call :check_url "MinIO 控制台" "http://127.0.0.1:9001/"
call :check_url "语义模型" "http://127.0.0.1:8090/health"
call :check_url "Elasticsearch" "http://127.0.0.1:9200/_cluster/health"
call :check_url "Kibana" "http://127.0.0.1:5601/api/status"
echo.

echo 注意: 正式健康端点是 /api/v1/system/health（经网关 8088）；/api/v1/health 返回业务 404，请勿误用。
echo 排障: cd /d "%COMPOSE_DIR%" 后执行 docker compose logs -f --tail=100 medical-qa-mini-service ^(或 knowledge / admin^)
echo.
goto :end

:check_container
set "CNAME=%~1"
set "HEALTH="
for /f "delims=" %%H in ('docker inspect -f "{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}" %CNAME% 2^>nul') do set "HEALTH=%%H"
if "%HEALTH%"=="healthy" (
  echo   [PASS] %CNAME% : healthy
) else (
  echo   [WARN] %CNAME% : %HEALTH%  若为空请确认容器已创建
)
exit /b 0

:check_url
set "LABEL=%~1"
set "URL=%~2"
set "CODE="
for /f "delims=" %%C in ('curl -s -o nul --max-time 8 -w "%%{http_code}" "%URL%" 2^>nul') do set "CODE=%%C"
echo   [HTTP %CODE%] %LABEL% : %URL%
exit /b 0

:end
echo ====================================================================
pause
exit /b 0
