@echo off
chcp 65001 >nul
setlocal EnableExtensions

rem ============================================================
rem 一键安装并开启 Tailscale 组网访问（管理端 5173 / H5 5174 / 网关 8088）
rem 需要管理员权限，会通过 UAC 弹出提权确认
rem ============================================================

net session >nul 2>&1
if errorlevel 1 (
  echo 需要管理员权限，正在请求提权，请在弹窗中点“是”...
  powershell -NoProfile -Command "Start-Process -FilePath '%~f0' -Verb RunAs"
  exit /b
)

set "TS=%ProgramFiles%\Tailscale\tailscale.exe"

if not exist "%TS%" (
  echo [1/3] 未检测到 Tailscale，正在通过 winget 安装...
  winget install --exact --id Tailscale.Tailscale --silent --accept-package-agreements --accept-source-agreements
  if errorlevel 1 (
    echo.
    echo 安装失败。可手动下载并安装：https://tailscale.com/download/windows
    echo 安装完成后重新运行本脚本即可。
    pause
    exit /b 1
  )
) else (
  echo [1/3] 已安装 Tailscale: %TS%
)

echo.
echo [2/3] 正在启动 Tailscale 并登录（浏览器会打开登录页面，登录完成后本窗口自动继续）...
"%TS%" up
if errorlevel 1 (
  echo.
  echo 登录未完成。请重新运行本脚本并在弹出的浏览器中完成登录。
  pause
  exit /b 1
)

set "TSIP="
for /f "usebackq tokens=*" %%i in (`"%TS%" ip -4`) do (
  if not defined TSIP set "TSIP=%%i"
)

if not defined TSIP (
  echo.
  echo 未获取到 Tailscale IP，请先运行: "%TS%" status
  pause
  exit /b 1
)

echo.
echo ============================================================
echo  [3/3] 本机 Tailscale 地址: %TSIP%
echo.
echo  团队成员的设备加入同一 tailnet 后，用浏览器访问：
echo    管理端     http://%TSIP%:5173
echo    H5 问答    http://%TSIP%:5174
echo    网关健康   http://%TSIP%:8088/api/v1/system/health
echo.
echo  下一步验证：node D:\medical-qa\scripts\verify-tailscale-access.js
echo ============================================================
echo.
pause
