# RocketMQ gRPC 客户端特性批立项草案（条件触发，未启动）

> 触发条件：腾讯 TDMQ 控制台确认 `rmq-482gqe327`（qa）/`rmq-4zpzjzpoe`（uat）两集群
> **不提供**经典 namesrv 接入点（9876）。控制台确认前本批不启动。
> 背景证据：docs/MIDDLEWARE-CONN-OPS-20260923.md ①项。

## 问题

受影响 20 条 RocketMQ 连接源（qa 10 + uat 10）的 Nacos 配置指向 TDMQ gRPC 接入点
（`rmq-*.rocketmq.sh.qcloud.tencenttdmq.com:8080`）。扫描器 `RocketMqResourceScanner`
与连接验证使用 `DefaultMQAdminExt`（经典 remoting 协议，9876），与 8080 gRPC 端点
协议不匹配 → 连接建得上、协议谈不通 → 20 条 UNREACHABLE。
（8080 端口 TCP OPEN 实证网络无碍；9876 同型域名 NO_DNS 实证经典接入点未在 DNS 暴露。）

## 方案概要

RocketMQ 5.x 官方 gRPC 接入（rocketmq-client-java，独立于经典客户端）：

1. 引入 `rocketmq-client-java`（5.x，与经典 client 共存、坐标不同不冲突）。
2. `RocketMqResourceScanner` 增加协议自适应：endpoint 为 gRPC 形态（8080/TDMQ 域名）
   时走 gRPC 管理面——`Admin`/`ListTopics`/消费者组查询按 gRPC 语义重写；
   经典 9876 端点维持现有 remoting 路径不动。
3. 鉴权：TDMQ gRPC 走 AK/SK（endpoint 签名），复用配置中已抽取的
   accessKey/secretKey（解析层 state=AVAILABLE 实证凭据在位）。
4. 连接验证同步增加 gRPC 档（healthReasonText 的「该类型不执行自动验证」口径随之评估）。

## 工作量预估

- 客户端接入+协议自适应+扫描三面（topic/CG/config）：2~3 天
- 验证档+健康叙事：0.5 天
- 测试（mock gRPC 管理 TDD）+真机（qa TDMQ 集群实测）：1 天
- 合计约 3.5~4.5 天，独立特性批（版本递增，不与修复批混车）。

## 前置确认（运维）

- [ ] TDMQ 控制台确认两集群是否有经典接入点（有则改配置即可，无需本批）
- [ ] 若走本批：提供 gRPC 接入点域名清单与 AK/SK 权限范围（只读 topic/group 枚举即可）
