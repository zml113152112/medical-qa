# 医疗健康知识问答系统 · Elasticsearch 8.17.0 镜像（内置 IK 中文分词插件 + 医疗词典）
# 构建上下文：D:\medical-qa（与其它 Dockerfile 一致）
# 构建：docker compose build elasticsearch  或  docker build -f deploy/docker/es/Dockerfile -t medical-qa-es:8.17.0 .
# 说明：
#   1) IK 分词器版本必须与 ES 版本严格一致（8.17.0 -> analysis-ik 8.17.0），否则插件加载失败；
#   2) IK 8.x 的配置文件路径为 /usr/share/elasticsearch/config/analysis-ik/IKAnalyzer.cfg.xml
#      （启动日志 "try load config from ..." 可确认），医疗词典放在同级 dict/ 目录下随镜像固化；
#   3) 单节点 + 关闭安全认证仅用于本机/内网演示，生产请开启 xpack.security 并配置 TLS。
FROM docker.elastic.co/elasticsearch/elasticsearch:8.17.0

ARG IK_VERSION=8.17.0
ARG IK_DOWNLOAD_BASE=https://release.infinilabs.com/analysis-ik/stable

RUN bin/elasticsearch-plugin install --batch \
      "${IK_DOWNLOAD_BASE}/elasticsearch-analysis-ik-${IK_VERSION}.zip"

COPY deploy/docker/es/IKAnalyzer.cfg.xml /usr/share/elasticsearch/config/analysis-ik/IKAnalyzer.cfg.xml
COPY deploy/docker/es/dict/medical.dic /usr/share/elasticsearch/config/analysis-ik/dict/medical.dic
