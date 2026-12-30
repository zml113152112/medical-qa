// 创建/更新 Jenkins Freestyle 任务 medical-qa：调用宿主机 bat 脚本完成前后端构建 + Docker 部署
// 不依赖额外插件（git/pipeline 插件均可省去），触发地址：POST /job/medical-qa/build?token=<JOB_TOKEN>
import jenkins.model.Jenkins
import hudson.model.FreeStyleProject
import hudson.model.Label
import hudson.tasks.BatchFile

def j = Jenkins.get()
def jobName = 'medical-qa'
def token = System.getenv('JENKINS_JOB_TOKEN') ?: 'CHANGE_ME_JENKINS_JOB_TOKEN'
def job = j.getItem(jobName)
if (job != null && !(job instanceof FreeStyleProject)) {
    job.delete()
    job = null
}
if (job == null) {
    job = j.createProject(FreeStyleProject, jobName)
}
job.setDescription('医疗问答全栈 CI/CD：检出本地 Gitea 代码 → 后端测试打包 → 管理端/小程序构建 → Docker 部署（Windows 宿主 Agent 执行）')
job.setAssignedLabel(Label.get('windows-host'))
job.setConcurrentBuild(false)
try {
    job.setAuthToken(token)
} catch (Throwable t) {
    // 新版 Jenkins 中 AbstractProject.authToken 为 BuildAuthorizationToken 类型
    def ok = false
    try {
        def bacClass = Class.forName('hudson.model.BuildAuthorizationToken')
        def ctor = bacClass.declaredConstructors.find { it.parameterCount == 1 && it.parameterTypes[0] == String }
        if (ctor != null) {
            ctor.accessible = true
            def tokenObj = ctor.newInstance(token)
            for (Class c = job.getClass(); c != null && !ok; c = c.superclass) {
                try {
                    def f = c.getDeclaredField('authToken')
                    f.accessible = true
                    f.set(job, tokenObj)
                    ok = true
                    println "[init] 已设置任务触发令牌（${c.name}.authToken）"
                } catch (NoSuchFieldException ignored) { }
            }
        }
    } catch (Throwable e) {
        println "[init] 设置任务触发令牌异常: ${e}"
    }
    if (!ok) println "[init] 未能设置任务触发令牌: ${t}"
}
job.getBuildersList().clear()
job.getBuildersList().add(new BatchFile('@echo off\r\ncall "D:\\medical-qa\\local-ci\\ci-run.bat"\r\nexit /b %ERRORLEVEL%'))
job.save()

// 同时注册同名 Pipeline 视图任务的可选步骤由 Jenkinsfile 提供；当前以 Freestyle 任务为准
println "[init] Freestyle 任务已就绪: ${jobName}"
