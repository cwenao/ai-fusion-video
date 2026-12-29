# 方案 A 同版回签契约联验

**实测边界**　本次按任务书给出的 mp-tietu 方案 A 不变量对照，只在 ai-fusion-video 本地跑 MySQL、Redis、MinIO、FFmpeg 与回环 HTTP。没有读取或执行对方仓库，没有跨仓互调或移植 B/C 级底座。结论只覆盖本仓对同一组行为约束的满足程度。

以下路径以 `/api/supervision/projects/{projectId}` 为根。`CrossProjectSignOffContractIT` 复用商业短片夹具，实际读取媒体并计算摘要，字幕 OCR 为测试替身。

| 方案 A 不变量 | 本仓协议、字段与门禁 | 容器实证 |
| --- | --- | --- |
| 一次性签署绑定不可变内容 | `/delivery/{episodeId}/freeze` 生成 `DeliverySnapshot.snapshotDigest`，待办的 `dependencyDigest` 与它等值。方案中的内容摘要由 `ComplianceSignOffGate.View.artifactDigest`（输入媒体摘要清单的 SHA-256）承担，连同角色、领域和 `complianceRulePackSha` 进入合规签名。 | `onlyDeliveredSameDigestRolesCanSignOnceEvenInARace` 校验 64 位十六进制摘要。仅改内容摘要请求 `/delivery-snapshots/{id}/compliance-signoff` 返回 409。导演和合规员各签一次，分别落 `DeliverySignoff` 与 `ComplianceDecision`，两条 ORCA_DECIDED 审计，双签后母版可合成。 |
| 换稿吊销 | `DeliverySnapshotService.verified` 在签署、合成、打包或回签时重新采集并比较，状态置 INVALIDATED，同时关闭待办。旧记录保留用于审计。 | `changedDraftAndRulePackInvalidatePendingAndSignedTickets` 改镜头正文后首次回签 409，未写成功回执。恢复内容重新冻结产生不同摘要，双签后更换规则再次请求 `/delivery/{episodeId}/sign` 返回 409。并发用例另验证交付后替换视频，旧回签、合规、合成与导出均拒止。 |
| 防重放 | `/external-approvals/callback` 验证已送达的决策版本，派单锁与 `DecisionInboxService.lockDecision` 串行化。项目与 callbackId 绑定正文摘要和身份。`/api/generation/callbacks/{provider}` 以 provider 和 callbackId 去重。 | 同一 Orca 正文并发仅一次 APPLIED，另一份 HTTP 200 REPLAY。新号同决策 ALREADY_DECIDED，再发为 REPLAY，均不重复签字。复用旧号改正文 403。待办版本 4→5。`signedProviderRetryPostsOnceAndRejectsChangedInvoice` 并发同单返回一次 true、一次 false，改账单 409，最终只计 9 点。 |
| 非法来源或身份拒止 | Orca HMAC 绑定项目和正文，允许时间偏差 300 秒，投递态须为 DELIVERED。供应商 HMAC 绑定渠道、时间与原文。 | `invalidProviderHeadersNeverCreateReceipts` 覆盖缺头、空串、非数字、溢出、过期和错误签名，HTTP 403 且回执数不变。并发用例覆盖未投递、过期、缺签、错签、越权、GRANT_OVERRIDE 和非数字时间，均为 403，未新增签署、未变更待办版本。 |

## 抽离评估边界

一次消费指一次有效状态跃迁。已有接口对相同重投保留 HTTP 200 幂等回执，不能将所有 2xx 计作新签。签名和摘要不共用字段，供应商结算回调不授予导演权限。过期签的强制验证发生在下一次受保护操作，未主张任意数据库编辑都同步触发状态清扫。外部签署的失效标记在返回 409 前提交，旧回调号也不能绕过当前摘要复核。

可比较的部分为版本、摘要、授权、消费与审计语义。投递身份映射、商业规则、锁稿破锁与计费核销仍有本地业务依赖。进入 B 级决策前还应由对方提供同版测试结果，明确两端幂等回执映射与状态更新时点。
