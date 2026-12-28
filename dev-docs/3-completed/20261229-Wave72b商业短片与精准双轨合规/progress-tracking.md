# 接口与交付记录

下列路径相对 /api/supervision/projects/{projectId}。各配置写入要求人类项目属主，团队项目按管理权限校验。项目外的 POST /api/supervision/platform/compliance-rule-packs 限平台管理员。

| 方法 | 路径 | 契约 |
| --- | --- | --- |
| POST | /compliance-rule-packs | 发布并绑定项目规则，返回递增版本 |
| PUT | /platform-rule-pack | 以 packCode、domainCode、profile、badgeEnabled 绑定平台包 |
| PUT | /shots/{shotId}/provenance | type 使用 AI_GENERATED、LIVE_ACTION 或 HYBRID，写入后镜头版本递增 |
| PUT | /compliance-roles/{userId} | enabled 授予或撤销当前规则指定的领域角色 |
| POST | /delivery/{episodeId}/freeze | 可传 runId，返回快照编号和摘要 |
| POST | /delivery/{episodeId}/sign | 总导演签收指定送审版本 |
| GET | /delivery-snapshots/{snapshotId} | 核对状态、规则版本、领域、角色、素材摘要和页面语境 |
| POST | /delivery-snapshots/{snapshotId}/compliance-signoff | 提交 snapshotDigest、complianceRulePackSha、artifactDigest、roleCode、domainCode 和 decision，支持 APPROVE、VETO |

## 发布请求

profile、packCode、domainCode、roleCode、ruleGitCommitSha、effectiveDate、licenseCategory、commercialAd、approvalMaterialDigest、rules、policyTags、pageContext 为版本内容。Git 提交必须为 40 位十六进制，审查材料摘要为 64 位十六进制。只允许发布已到生效日期的规则，切换使用新版本。badgeEnabled 可覆盖默认策略。

每条规则有唯一 code、type、pattern、when。EXACT 按原文匹配，REGEX、DOSAGE、COMPARISON、EFFICACY 按正则匹配。条件可选 ALWAYS、COMMERCIAL_AD、PURCHASE_LINK、AD_OR_LINK。pageContext.purchaseLink 为布尔值。mediaLicenses 按媒资编号索引，每项包含 verified、sha256、provenanceType。道具细节图须有实拍授权。

含生成或混合片段须启用 GB_45438_2025，配置 contentProducer、explicitNoticeVerified、publishDeclarationVerified。直播电商 AI 人物声明另须 SAMR_ORDER_117_LIVE_AI_HUMAN 和 continuousNoticeVerified。配置与签收响应返回 legalDisclaimer 和 autoPublishEnabled。MCP 工具目录维持 211 项，未增加代理签收能力。

来源登记经 StoryboardMutationGateway 写入，执行派发锁、治理闭包锁、租约和锁稿检查，统一维护版本、血缘与缓存。网关扫描和七项商业合规集成测试均已复验通过。

跨凭证查询独立分镜视频时，排队阶段和运行落库后统一隐藏任务，避免后台调度时序改变错误码。保持资产生图拒绝和已有制作批次交接校验。
