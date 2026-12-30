@echo off
chcp 65001 >nul
setlocal EnableExtensions

rem ============================================================
rem 将 Docker 已发布端口在 Windows 防火墙放行给局域网访问
rem 覆盖：业务入口 5173/5174/8088、中间件 5432/6379/8090/8848/9848/8849/9000/9001/9200/5601、
rem       CI 3000/2222/8095/50000
rem 仅放行同网段（local subnet）；需要管理员权限，会通过 UAC 弹窗提权
rem 用法：双击运行；无人值守可传参 --no-pause（不等待按键）
rem ============================================================

net session >nul 2>&1
if errorlevel 1 (
  echo 需要管理员权限，正在请求提权，请在弹窗中点“是”...
  powershell -NoProfile -Command "Start-Process -FilePath '%~f0' -Verb RunAs -ArgumentList '%~1'"
  exit /b
)

set "RULE=medical-qa Docker LAN (TCP)"
set "PORTS=5173,5174,8088,8848,9848,8849,5432,6379,8090,9000,9001,9200,5601,3000,2222,8095,50000"

echo [1/2] 写入防火墙入站规则: %RULE%
netsh advfirewall firewall delete rule name="%RULE%" >nul 2>&1
netsh advfirewall firewall add rule name="%RULE%" dir=in action=allow protocol=TCP localport=%PORTS% profile=any remoteip=localsubnet enable=yes
if errorlevel 1 (
  echo 写入防火墙规则失败。
  if /i not "%~1"=="--no-pause" pause
  exit /b 1
)

echo [2/2] 获取本机局域网 IPv4 地址...
set "LANIP="
powershell -NoProfile -Command "(Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254*' -and $_.InterfaceAlias -notmatch 'vEthernet|VMware|Loopback' } | Sort-Object InterfaceMetric | Select-Object -First 1).IPAddress" > "%TEMP%\medical_lan_ip.txt" 2>nul
if exist "%TEMP%\medical_lan_ip.txt" set /p LANIP=<"%TEMP%\medical_lan_ip.txt"
del "%TEMP%\medical_lan_ip.txt" >nul 2>&1
if not defined LANIP set "LANIP=<本机局域网IP>"

echo.
echo ============================================================
echo  Docker 端口已对局域网放行（仅同网段），本机局域网 IP: %LANIP%
echo.
echo   管理端        http://%LANIP%:5173
echo   H5 问答       http://%LANIP%:5174
echo   网关健康      http://%LANIP%:8088/api/v1/system/health
echo   Nacos 控制台  http://%LANIP%:8849
echo   Kibana        http://%LANIP%:5601
echo   MinIO 控制台  http://%LANIP%:9001
echo   Elasticsearch http://%LANIP%:9200
echo   Gitea         http://%LANIP%:3000
echo   Jenkins       http://%LANIP%:8095
echo   PostgreSQL    %LANIP%:5432   Redis %LANIP%:6379（无密码，注意同网段风险）
echo ============================================================
echo.
echo  收回放行：netsh advfirewall firewall delete rule name="%RULE%"
echo.
if /i not "%~1"=="--no-pause" pause
