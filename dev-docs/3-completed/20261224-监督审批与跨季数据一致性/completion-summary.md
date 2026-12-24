# 监督审批与跨季数据一致性交付

基线为 `19db397f`。本次交付限于本地分支 `fusion-main-security-fixes`。下表行号对应本次提交，后端位置以类名定位，前端以文件名定位。

## 八项变更与回归

| 项目 | 实现位置 | 关键结果与回归位置 |
| --- | --- | --- |
| P1-1 决策 | `SupervisionController.java:266`、`SupervisionApproval.java:9` | 创建申请仍对编辑开放。角色 3 和 4 调用裁决接口均返回 HTTP 403 和 `HUMAN_APPROVAL_REQUIRED`。未签发授权、未改锁稿或预算，事项保持待审。角色 2 与所有者可继续处理。见 `SupervisionApprovalTests.java:14`、`SupervisionPhase5UnifiedSynergyIT.java:89`。 |
| P2-1 签收与赛马 | `SupervisionController.java:298`、`Phase2bSupervisionController.java:133` | 仅管理员可签收和裁定胜者。编辑仍可送审、创建赛马和提交候选。覆盖主入口、看片室和 MCP，见 `SupervisionPhase5UnifiedSynergyIT.java:143`。 |
| P2-2 角色缓存 | `StudioIpVaultAndCanonHandoverService.java:175,227`、`SeriesBibleService.java:428` | 按 `#target` 同时清理 `phase2bFlywheelMetrics` 和 `supervisionPhase2aBible`，后者实际键为 `afv:cache:v3:supervisionPhase2aBible::<项目编号>`。真实 Redis 验证源项目键保留、目标键删除及列表和 MCP Context Pack 即时可见。见 `SupervisionPhase5bCapabilitiesIT.java:77,91,429,541`。 |
| W2 P3-1 动作源视频 | `KinematicActionAndHitStopService.java:298`、`Phase2aManagedMediaHelper.java:100`、`TriageEvidence.java:47` | 优先读取生成视频，空值时使用绑定视频，继续校验项目归属。见 `Phase5aSupervisionServicesTests.java:21` 和真实混合来源合成 `SupervisionPhase5aCapabilitiesIT.java:275`。 |
| W2 P3-2 看片室 | `ShowrunnerScreeningAutonomyPanel.tsx:210,356,369`、`supervision-phase3b-helpers.ts:150` | 整集主播放器使用 `managedPreviewReference` 与 `ManagedVideo`，候选取首个不同的托管媒体。见 `supervision-phase3b.test.ts:69,113`。 |
| W1 P3-1 幂等账本 | `McpProjectPhase5aSupervision.java:59` | `requestId` 用于幂等，未关联运行时 `runId` 留空。查库及重放见 `SupervisionPhase5aCapabilitiesIT.java:244–257`。 |
| W1 P3-2 道具归属 | `CanonicalTargetKey.java:89`、`AgentWorkbenchAndWorldContinuityService.java:575,691,1334`、`SeasonCanon.java:59,119,150,226,250` | 存量和新增道具引用统一到 `ASSET:<id>` 后校验、去重和续季重映射，普通名称保留大小写。见 `Phase5bSupervisionServicesTests.java:14`、`SupervisionPhase5bCapabilitiesIT.java:274`。 |
| W1 P3-5 构造器 | `McpProjectTools.java:74,78,82–112` | 5A、5B 为构造器必需依赖。项目 MCP 开启的容器中完成 Spring 启动与真实工具调用。 |

## 横向核查

- 9 个监督 Controller 共 197 个映射，含 114 个写入口。项目可见性由 `canManageProject` 内部校验，项目管理员资格沿用 `CanvasMapper.xml:17`。本次不更改角色定义。
- 项目预算和双池配额由管理员配置，避免直接加额或停用硬限制。治理流转进入 `APPROVED` 或 `LOCKED` 须获得管理权限，退出受保护状态沿用已有授权消费。技术复检保留报告且不撤销签收，见 `TargetGovernanceService.java:182,195,252` 和 `MediaPrecheckService.java:463`。
- 手工标脏、L3 返修、导演手令和跨集熔断在触及受保护目标时校验授权。已校验的上游实质变更仍自动使下游失效，见 `TargetGovernanceService.java:231`、`ImpactLineageService.java:333` 和 `GovernanceMutationObserver.java:91`。MCP 对 L3 返修与手工熔断单独校验发起人的管理权，未向 L1 时间线覆写传递该权限，见 `McpProjectTools.java:377,406`、`McpProjectPhase2bSupervision.java:121`。
- 看片室放行与换胜者、修改自动驾驶策略和手工指定 VLM 分数须管理员确认，服务器预审、按已有报告评估和普通返修保留。见 `Phase3bSupervisionController.java:124,135`、`AutonomyPolicyAndScreeningService.java:1004`、`McpProjectTools.java:236`。赛马 MCP 也复核当前项目管理权。
- 定妆基线、身高板及世界状态离场快照在明确请求锁定时校验管理权。见 `TurnaroundAnchorAndRefPackerService.java:306,444`、`AgentWorkbenchAndWorldContinuityService.java:567`。保留普通制作、草稿、候选、生成提交与受控自动流程。
- 复核已有的评审强制重绑、强制放行、围读批准、简报选项、破锁手令、剧本锁稿、重置评审及三色签收检查。简报内部继续通过 `humanAction` 检查后调用决策服务。

## 验证结果

- 前端 TypeScript 0 错误，67 个监督相关文件 ESLint 零警告，全仓 ESLint 零错误。Node 456/456，失败、取消、跳过均为 0。Next.js standalone 静态页 23/23。
- Chrome 实连本地 Spring、MySQL、Redis 和生产构建。1440×960 与 390×844 各验证明暗主题。主片 3 秒、独立候选 2 秒，主片实播时间推进，控件可见，四组横向溢出均为 0 像素。
- 58 份 Flyway SQL、79 张监督表、198 个项目 MCP 工具（含 126 个监督工具）、7 个工序各 10 个工具、27 个 Outbox 事件。迁移与编排技能文件零变更。
- 后端在 Temurin 21.0.13.1、arm64 静态 FFmpeg 6.0 和 FFprobe 9.1 下执行 `RETAKE_FFMPEG_TEST=true sh ./mvnw test -B -Dtest.ffmpeg=true`，1,628/1,628 通过，失败、错误、跳过均为 0。含迁移命名 3/3 和音视频混合 4/4。初跑 FFmpeg 9.1 时混合测试有一项超时，未放宽断言或修改测试超时。
- 在本轮 IT 的 MySQL 8.4.6 空库查询迁移历史，34 条记录全部成功，末版 `1.1.4.4.17`。核对表名，79 张监督表全部存在。
- 13 套监督 IT 逐套串行运行，启用 `RETAKE_FFMPEG_TEST=true`、`-Dtest.ffmpeg=true` 和 `-Djava.net.preferIPv4Stack=true`。MySQL 8.4.6、Redis 7.4.5 与 FFmpeg 均真实运行。逐套核对 Maven 与 Surefire 报告，39/39 通过，失败、错误、跳过均为 0。

| 阶段 | A | B | 联合或综合 | 合计 |
| --- | ---: | ---: | ---: | ---: |
| 1 | — | — | 5 | 5 |
| 2 | 1 | 2 | 2 | 5 |
| 3 | 1 | 1 | 2 | 4 |
| 4 | 1 | 1 | 2 | 4 |
| 5 | 6 | 7 | 8 | 21 |

未调用外部付费模型、发布或部署。兼容范围限于双视频来源和不同大小写的资产引用，详见同目录维护记录。
