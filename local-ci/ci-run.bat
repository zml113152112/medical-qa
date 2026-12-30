@echo off
setlocal EnableExtensions
set "NODE_OPTIONS="
set "NODE_PATH="
set "GIT_HOME=C:\Program Files\Git\cmd"
set "NODE_HOME=C:\Program Files\nodejs"
set "DOCKER_HOME=C:\Program Files\Docker\Docker\resources\bin"
set "JDK_HOME=D:\medical-qa\bin\jdk-21"
set "MVN_HOME=D:\medical-qa\bin\maven-3.9.9"
set "CI_WS=D:\medical-qa\ci-workspace\medical-qa"
set "REPO=http://127.0.0.1:3000/localadmin/medical-qa.git"
set "PATH=%GIT_HOME%;%NODE_HOME%;%DOCKER_HOME%;%JDK_HOME%\bin;%MVN_HOME%\bin;%PATH%"
set "JAVA_HOME=%JDK_HOME%"

echo ============================================================
echo [1/4] Checkout from local Gitea: %REPO%
echo ============================================================
if not exist "D:\medical-qa\ci-workspace" mkdir "D:\medical-qa\ci-workspace"
if not exist "%CI_WS%\.git" (
  git clone %REPO% "%CI_WS%"
  if errorlevel 1 exit /b 1
)
cd /d "%CI_WS%"
git remote set-url origin %REPO%
git fetch --prune origin master
if errorlevel 1 exit /b 1
git checkout -f -B master FETCH_HEAD
if errorlevel 1 exit /b 1
git clean -fd
git log -1 --oneline

echo ============================================================
echo [2/4] Backend: test + package (medical-ai 7 modules, incl. medical-qa-gateway)
echo ============================================================
cd /d "%CI_WS%\medical-ai"
call "%MVN_HOME%\bin\mvn.cmd" -B -s "%CI_WS%\config\settings.xml" clean package
if errorlevel 1 exit /b 1

echo ============================================================
echo [3/4] Frontends: admin (Vue3+TS) + miniprogram (uni-app)
echo ============================================================
cd /d "%CI_WS%\medical-qa-admin"
call "%NODE_HOME%\npm.cmd" install --no-audit --no-fund --prefer-offline --registry=https://registry.npmmirror.com
if errorlevel 1 exit /b 1
call "%NODE_HOME%\npm.cmd" run build
if errorlevel 1 exit /b 1

cd /d "%CI_WS%\medical-qa-miniprogram"
call "%NODE_HOME%\npm.cmd" install --no-audit --no-fund --prefer-offline --registry=https://registry.npmmirror.com
if errorlevel 1 exit /b 1
call "%NODE_HOME%\npm.cmd" run build:mp-weixin
if errorlevel 1 exit /b 1
call "%NODE_HOME%\npm.cmd" run build:h5
if errorlevel 1 exit /b 1

echo ============================================================
echo [4/4] Sync artifacts + Docker Compose deploy + health check
echo ============================================================
set "AUTO_DEPLOY_WORKSPACE=%CI_WS%"
node "%CI_WS%\deploy\auto-deploy\deploy-local.js" "D:\medical-qa\auto-deploy\config.json" --skip-build
if errorlevel 1 exit /b 1

echo ============================================================
echo CI CD SUCCESS: backend + admin + h5 + mp-weixin deployed, 13 containers healthy
echo ============================================================
exit /b 0
