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

## R1 修复与 R2 复验

- 开拍、冻结分别调用 beforeShoot、beforeFreeze。PROP_ANCHOR_LOCKED 用于锚图缺失或绑定不一致，多个未授权对象只返回一项 MEDIA_LICENSE_VERIFIED。物理禁忌需在项目或镜头登记，复盘规则不替代登记。
- 逐句审计保留原文，另对输入单元去除空白和零宽字符后匹配。字幕先分离时码，避免毫秒数字污染倍数命中。分镜检查覆盖 content、dialogue、videoPrompt。发布请求拒绝空策略标签元素，两个作用域的请求体格式错误均返回 400。
- 未发布迁移 .27 的 uk_decision 加入 actor_id，消除首位合规官兼任导演后其他人无法补签的问题。按快照、角色、签署人、决定唯一，放行需至少一个摘要一致、授权仍有效且不兼任导演的批准。历史 .26 及更早版本不变。
- R1 的 .27 仅在隔离测试库执行。R2 使用新建 Testcontainers 数据库执行迁移和 Flyway 校验。旧开发库如需保留数据，须先备份，再核对并同步索引与迁移校验值。

R2 定向复验共 138 项，零失败、零错误、零跳过。覆盖未出片准入、缺路由与协议不支持、缺授权、无 L3、验真后冻结、同角色补签与幂等否决、两种作用域的请求错误、七个写入或终检入口、High 编码与角标像素，以及 7.2a、资源命令、媒体作业和迁移回归。
