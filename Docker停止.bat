@echo off
setlocal
title [Docker 全栈停止脚本] 医疗健康知识问答系统
cd /d "%~dp0"

echo ====================================================================
echo   [Docker 全栈停止脚本] 停止全部容器（保留 postgres-data 等数据卷）
echo ====================================================================
echo.

set "COMPOSE_DIR=%~dp0deploy\docker"
cd /d "%COMPOSE_DIR%"
docker compose down
if errorlevel 1 goto :failed

echo.
echo 已停止全部 Docker 服务，数据库挂载卷与上传文件均已保留。
echo 重新启动请双击「Docker启动.bat」。
echo.
pause
exit /b 0

:failed
echo [错误] docker compose down 执行失败。
pause
exit /b 1
