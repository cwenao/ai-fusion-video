# 第六轮跨线契约对齐备忘

## 对齐范围

融光侧以 `ApprovalDependencyDigestService`、`RunEpochService`、`DecisionInboxService`、`OrcaApprovalBridge` 和 `ReactiveEventOutboxService` 的实现及容器用例为准。mp-tietu 侧仅采用任务给定的方案 A 语义，即 `effective_manifest` 与哈希绑定的单次终审。下表右栏是拟对接的含义，除该清单名外均待对方核实。未读取或修改对方仓库，未要求两端 JSON 字节或摘要相等。

| 概念 | 融光当前字段和约束 | mp-tietu 方案 A 对齐点 |
|---|---|---|
| 权属与对象 | `projectId + targetKind + targetId`，作用域 `approvalScope` | 清单所属租户、任务、对象和终审范围，编号须带命名空间 |
| 版本化证据 | 快照含 `scope/project/targetVersion/dependencies/rules`，当前规则标识 `6.1a.1`；保留片源地址指纹、媒体内容与状态版本、声音、锚点等实际依赖 | `effective_manifest` 固定最终生效素材、参数、输出及规则版本；显式区分缺项、空值与删除 |
| 不可变快照 | `evidenceSnapshotJson` 及 `dependencyDigest`；裁决前同时复核存档摘要、现行依赖和修订号。分叉以 `snapshotId` 跟踪来源，`runEpoch` 隔离旧执行 | 冻结终审清单和摘要；调整输入另建修订，旧清单仅用于追溯 |
| 单次裁决 | `decisionId + decisionVersion` 绑定 `targetVersion + dependencyDigest`；锁行后核对待处理状态和动作。片源漂移按 `groupKey` 重开。授权另绑定审批人、`allowedAction`、目标版本、锁版本和过期时间 | 哈希绑定单次终审；终态、授权和批次边界分别建模，旧签名不得授权新清单 |
| 外部回签 | `projectId + callbackId` 唯一，记录 `bodyDigest`、绑定用户及决策号；同文重放返回 REPLAY，另一端先签返回 ALREADY_DECIDED，改文复用拒绝 | 若启用外审，需定义回签号、原文摘要、外部身份与当前审批权限；终审记录按原版本查询 |
| 投递与消费 | L3 唯一键为 `projectId + decisionId + decisionVersion + channelKey`。通用 Outbox 用 `eventId` 标识事件，每次投递另生 `deliveryId`。SSE 断流按消费者游标补拉 | 按清单版本、渠道和通知目的认领；接收侧按逻辑事件去重，尝试号用于审计 |

## 安全与故障边界

- L3 只发固定字段和站内深链。回签校验项目绑定、原文签名、时间窗、已送达版本、动作白名单及当前管理权限，再执行业务事务。普通 MCP 写不能替代人工审批。覆写令不得进入外部回签、消息、日志和缓存。
- 独立区分投递、审批和执行。L3 已认领不保证对端已收，通用 Webhook 重试可能重复。快照重建成功才推进消费位点。网络调用置于事务外，业务终态、核销和审计原子提交。
- 摘要算法、字段顺序、数值精度、字符编码、列表是否有序、规则变更策略均需独立标版。禁止跨线直接复用令牌、签名原文、权限角色和存储表。

## 下沉准入

1. 两线各提供稳定的冻结、变更、拒绝、重放和审计实例，双方确认必填项、可选项、生命周期及错误语义。用各自真实序列化器验证黄金样本。
2. 共同回归需覆盖并发终审、旧版本迟到、同号异文、通知超时重投、回签撤权、跨租户错绑和故障恢复。能逐笔证明同一版本至多生效一次。
3. 双方确认维护人、版本演进、回滚与隐私边界后，才评估把证据封装、规范化接口、回执与投递去重契约及一致性测试下沉到 `yinghuo-substrate`。
4. 业务保留各自的清单构建、依赖图、审批角色、订单与预算、排期、画框、渲染、Orca 适配器、密钥管理和数据库事务。本轮只记录映射和验证条件。
