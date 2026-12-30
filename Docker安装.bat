@echo off
setlocal
title [Docker 安装脚本 / START HERE] 医疗健康知识问答系统
cd /d "%~dp0"

echo.
echo ====================================================================
echo   *** [Docker 安装脚本 / START HERE] 安装 Docker Desktop ***
echo   用途: 为 D://medical-qa//Docker启动.bat 提供容器运行环境
echo   重要: 必须右键本文件 -^> 「以管理员身份运行」
echo ====================================================================
echo.

net session >nul 2>&1
if errorlevel 1 goto :needadmin

set "INSTALLER=%TEMP%\mqa-docker\Docker Desktop Installer.exe"
set "DOCKER_EXE=%ProgramFiles%\Docker\Docker\Docker Desktop.exe"

echo [1/5] 检查 WSL2 与虚拟机平台 Windows 功能...
set "NEED_RESTART=0"
call :checkfeature Microsoft-Windows-Subsystem-Linux
if "%FEATURE_OK%"=="0" (
    echo       启用 Microsoft-Windows-Subsystem-Linux ...
    dism.exe /online /enable-feature /featurename:Microsoft-Windows-Subsystem-Linux /all /norestart
    set "NEED_RESTART=1"
) else (
    echo       WSL 已启用
)
call :checkfeature VirtualMachinePlatform
if "%FEATURE_OK%"=="0" (
    echo       启用 VirtualMachinePlatform ...
    dism.exe /online /enable-feature /featurename:VirtualMachinePlatform /all /norestart
    set "NEED_RESTART=1"
) else (
    echo       虚拟机平台已启用
)
echo.

if "%NEED_RESTART%"=="1" (
    echo [注意] 首次启用上述 Windows 功能必须重启电脑才能生效。
    echo        请现在重启电脑；重启完成后【再次右键管理员运行本脚本】才会开始安装 Docker。
    echo        （只重启、不再次运行本脚本，Docker 不会被安装。）
    echo.
    pause
    exit /b 0
)

echo [2/5] 准备 Docker Desktop 安装包...
if exist "%DOCKER_EXE%" goto :alreadyinstalled
if not exist "%INSTALLER%" (
    if not exist "%TEMP%\mqa-docker" mkdir "%TEMP%\mqa-docker"
    echo       正在下载官方安装包（约 620 MB，请耐心等待）...
    curl.exe -fL --retry 3 -o "%INSTALLER%" "https://desktop.docker.com/win/main/amd64/Docker%%20Desktop%%20Installer.exe"
    if errorlevel 1 goto :downloadfail
) else (
    echo       已就绪: %INSTALLER%
)
echo.

echo [3/5] 安装 Docker Desktop（约需 2-5 分钟）...
start /wait "" "%INSTALLER%" install --accept-license --quiet
if errorlevel 1 goto :installfail
if not exist "%DOCKER_EXE%" goto :installfail
echo       安装完成: %DOCKER_EXE%
echo.

:alreadyinstalled
echo [4/5] 启动 Docker Desktop 并等待引擎就绪...
if not exist "%DOCKER_EXE%" goto :installfail
start "" "%DOCKER_EXE%"
set /a TRIES=0
:waitengine
set /a TRIES+=1
docker info >nul 2>&1
if not errorlevel 1 goto :engineready
if %TRIES% GEQ 60 goto :enginetimeout
timeout /t 3 /nobreak >nul
goto :waitengine

:engineready
echo       Docker Engine 已就绪:
docker --version
docker compose version
echo.

echo [5/5] 安装与启动完成！
echo       下一步: 双击 D://medical-qa//Docker启动.bat 构建并启动全栈 7 个容器
echo                （含本地 BGE 语义模型、管理后台与小程序 H5 站）
echo.
pause
exit /b 0

:checkfeature
set "FEATURE_OK=0"
dism.exe /online /get-features /format:table | findstr /i "%~1" | findstr /i /c:"Enabled" /c:"启用" >nul
if not errorlevel 1 set "FEATURE_OK=1"
exit /b 0

:needadmin
echo [错误] 当前不是管理员权限，无法安装 Docker Desktop 与启用 WSL 功能。
echo        请关闭本窗口，右键「Docker安装.bat」-^> 「以管理员身份运行」。
echo.
pause
exit /b 1

:downloadfail
echo [错误] 安装包下载失败，请检查网络或手动下载:
echo        https://desktop.docker.com/win/main/amd64/Docker%%20Desktop%%20Installer.exe
echo        放到 %INSTALLER% 后重新运行本脚本。
echo.
pause
exit /b 1

:installfail
echo [错误] Docker Desktop 安装失败，请查看屏幕提示或运行安装包手工安装。
echo        安装包位置: %INSTALLER%
echo.
pause
exit /b 1

:enginetimeout
echo [提示] Docker Desktop 已启动，但引擎尚未就绪（首次初始化可能需要更久）。
echo        请等待右下角 Docker 鲸鱼图标变稳定后，再双击「Docker启动.bat」。
echo.
pause
exit /b 0
