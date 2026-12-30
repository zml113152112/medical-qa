// 初始化 Jenkins 安全配置：关闭首次引导、创建本地管理员、开启登录鉴权
import jenkins.model.Jenkins
import jenkins.install.InstallState
import hudson.security.HudsonPrivateSecurityRealm
import hudson.security.FullControlOnceLoggedInAuthorizationStrategy
import hudson.model.User

def j = Jenkins.get()
def user = System.getenv('JENKINS_ADMIN_USER') ?: 'admin'
def pass = System.getenv('JENKINS_ADMIN_PASSWORD')

if (pass) {
    def realm = j.getSecurityRealm()
    if (!(realm instanceof HudsonPrivateSecurityRealm)) {
        realm = new HudsonPrivateSecurityRealm(false)
        j.setSecurityRealm(realm)
    }
    if (User.getById(user, false) == null) {
        try {
            realm.createAccount(user, pass)
            println "[init] 已创建 Jenkins 管理员: ${user}"
        } catch (Throwable t) {
            println "[init] 创建管理员失败（可能已存在）: ${t}"
        }
    }
    def strategy = new FullControlOnceLoggedInAuthorizationStrategy()
    // 允许匿名只读 + 通过任务令牌触发构建（Webhook），管理操作仍需登录
    strategy.setAllowAnonymousRead(true)
    j.setAuthorizationStrategy(strategy)
    // 本地部署（仅监听 127.0.0.1）关闭 CSRF 以便 Gitea Webhook 用任务令牌触发构建
    try {
        j.setCrumbIssuer(null)
        println '[init] CSRF crumb issuer 已关闭（仅本地回环访问）'
    } catch (Throwable t) {
        println "[init] 关闭 CSRF 失败: ${t}"
    }
}
try {
    j.setInstallState(InstallState.INITIAL_SETUP_COMPLETED)
} catch (Throwable t) {
    println "[init] 设置安装状态失败: ${t}"
}
j.save()
