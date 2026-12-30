@echo off
setlocal
title [WSL 安装脚本 / START HERE] 医疗健康知识问答系统
cd /d "%~dp0"

echo.
echo ====================================================================
echo   *** [WSL 安装脚本 / START HERE] 安装 WSL2（Docker Desktop 前置）***
echo   适用报错: Docker Desktop - WSL not installed / wsl is not installed
echo   重要: 必须右键本文件 -^> 「以管理员身份运行」
echo ====================================================================
echo.

net session >nul 2>&1
if errorlevel 1 goto :needadmin

echo [1/4] 检查当前 WSL 状态...
wsl --version
if not errorlevel 1 goto :wslok
echo       WSL 尚未完整安装，开始安装 WSL2 内核与默认发行版...
echo.

echo [2/4] 执行 wsl --install --web-download（约需 3-10 分钟）...
wsl --install --web-download
if errorlevel 1 (
    echo       网络下载方式失败，尝试系统默认安装方式...
    wsl --install
)
echo.

echo [3/4] 设置 WSL 默认版本为 2...
wsl --set-default-version 2
echo.

:wslok
echo [4/4] 验证 WSL 版本...
wsl --version
echo.
echo ====================================================================
echo   安装已完成。请按以下步骤继续：
echo     1) 重启电脑（如安装程序提示重启，或首次安装 WSL 后必须重启）
echo     2) 重启后双击 Docker Desktop 图标，或右键管理员运行 Docker安装.bat
echo     3) 鲸鱼图标稳定后，双击 Docker启动.bat 拉起全栈 7 个容器
echo ====================================================================
echo.
pause
exit /b 0

:needadmin
echo [错误] 当前不是管理员权限，无法安装 WSL。
echo        请关闭本窗口，右键「Docker安装WSL.bat」-^> 「以管理员身份运行」。
echo.
pause
exit /b 1
