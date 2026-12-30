// 注册 Windows 宿主构建 Agent（出站 WebSocket 连接；实际构建与 Docker 部署由宿主机 Agent 执行）
import jenkins.model.Jenkins
import hudson.model.Node
import hudson.slaves.DumbSlave
import hudson.slaves.JNLPLauncher
import hudson.slaves.RetentionStrategy

def j = Jenkins.get()
def nodeName = 'windows-host'
def workDir = System.getenv('WINDOWS_AGENT_WORKDIR') ?: 'D:/medical-qa/ci-workspace/jenkins-agent'

if (j.getNode(nodeName) == null) {
    def launcher = new JNLPLauncher()
    try {
        launcher.setWebSocket(true)
    } catch (Throwable t) {
        println "[init] setWebSocket 不可用（将回退 TCP 50000）: ${t}"
    }
    def node = new DumbSlave(nodeName, workDir, launcher)
    node.setLabelString(nodeName)
    node.setNumExecutors(1)
    node.setMode(Node.Mode.EXCLUSIVE)
    node.setRetentionStrategy(new RetentionStrategy.Always())
    j.addNode(node)
    println "[init] 已注册 Jenkins Agent 节点: ${nodeName}"
} else {
    println "[init] Jenkins Agent 节点已存在: ${nodeName}"
}
j.save()
