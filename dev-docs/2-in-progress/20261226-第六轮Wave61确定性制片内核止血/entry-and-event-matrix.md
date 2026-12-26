# Wave 6.1a 入口与事务契约

基线为 `db7035d082dbb349fddf2dccad45c22ce7134b2c`。路径从 `ai-fusion-video/src/main/java/com/stonewu/fusion/` 起算，省略 Java 文件扩展名。第一张表中 S 指 `service/supervision/`，R 指 `service/resource/`，其余未注明根目录的服务位于 `service/`。同一行合并共用相同下游方法、权限和锁序的入口。

## 一、镜头修订

`StoryboardMutationGateway` 加入调用方短事务。生产代码直接写列走 revise，资源命令走 patch、create、rebindCopy。镜头的 version 与治理记录、配音、提示词规格、时间线的 version 分属不同对象。新镜头从 0 开始，已有镜头以 id、version 和软删除条件更新一次加 1。恢复命令允许带已删除记录并单独校验恢复摘要。复制项目中的新对象保留原版本，事务内回绑引用不构成第二次业务修订。

锁序 G 为先按目标类型和数值 ID 排序锁治理行，再按数值 ID 锁镜头。命令 C 指 `ResourceCommandService.execute` 的 READ_COMMITTED 事务，验权、请求占位和重放检查后，观察器预锁目标，处理器校验项目、主档、分集和场次归属及版本，提交前复验租约、锁稿、删除和血缘，业务结果与回执原子落库。结构删除只预锁已有治理行，不为被删除对象补行。T 指调用方在媒体处理结束后新开的写事务。下表中的更新均由网关注册提交后缓存驱逐。

|入口路径和方法|写入内容|事务及锁序|汇入位置|
|---|---|---|---|
|controller/storyboard/StoryboardController.createItem、updateItem、updateItemAssets、updateItemFrame、deleteItem|正文、提示词、资产、首尾帧、软删除|C，单镜 G，删除走结构锁|R/StoryboardResourceCreateHandler、StoryboardResourcePatchHandler、StoryboardResourceDeleteHandler.apply|
|同控制器 children、batchPatch、clearContent、clearEpisodeContent、deleteEpisode、deleteScene|追加、重排、替换、清树、父级级联|C，结构操作预锁治理，批改 G|R/StoryboardChildrenHandler、StoryboardBatchPatchHandler、StoryboardResourceDeleteHandler.apply|
|mcp/McpProjectTools.prompt、batchPrompt|prompt_set、prompt_batch_set 的 firstFramePrompt、lastFramePrompt、videoPrompt|C，批次全集 G，稳定 requestId|promptCommand → 单改或 R/ResourceBatchWriteHandler|
|mcp/McpProjectTools.create、batchCreate、update、batchUpdate、delete、batchDelete、reorder、appendShots|分镜单改、批改、增删与排序|C，整批同事务|R/ResourceBatchWriteHandler、ResourceBatchDeleteHandler 和分镜处理器|
|ai/tool/storyboard/StoryboardToolCommands.execute|智能体新增、编辑、清空、删除|C，沿用调用身份和请求键|R 的创建、修改、结构命令|
|generation/ProjectMediaCompletion.poll、ProjectMediaVersions.patch|候选首尾帧、generatedVideoUrl、提示词|生成及媒体接收入库在外，回填 C，G，校验目标及父版本|受信系统回填进入 commands.patch，existingVideoWriteback 只查回执|
|storyboard/retake/RetakeStore.save、apply、restore、patch|补拍采用和历史恢复，双源及封面|REST StoryboardRetakeController.execute 和 MCP 共用，试剪在外，保存与 C 同事务|按草稿 expectedVersion 和 retake 请求摘要修改|
|media/ResourceBindMediaHandler.apply、media/deletion/MediaDeletionReferences.detach|绑定或解绑媒体和关联字段|C，G，校验媒体、项目与版本|ResourcePatchCommand → R/StoryboardResourcePatchHandler|
|canvas/CanvasPlacementService.create、editor/EditorProposals.apply|创建并放置资源、确认预演批量修改|外层事务内 C，批改 G|创建命令、StoryboardBatchPatchCommand|
|R/StoryboardCommandSupport.authorize、R/StoryboardCreation、repository/resource/StoryboardMutationRepository.ChangeSet|创建、修改、clear、deleteTree、reorder、finish，父级时长与版本|C，按旧值记录父链，排序与清树批量锁行|create / patch，观察器同事务标脏|
|R/ProjectDeleteHandler、repository/resource/ProjectWorkspaceRepository.delete|项目子树全部软删除|C，结构预锁，项目及子资源历史快照|patch，删除租约和授权由观察器逐个校验|
|R/ResourceRestoreHandler.apply|恢复字段、删除状态|C，结构预锁，摘要和当前版本 CAS|patch(includeDeleted=true)|
|R/ProjectForkHandler、repository/resource/ProjectForkRepository.write|项目深复制、重映射引用|C，新项目私有副本，无既存目标争用|create(copy=true) / rebindCopy|
|S/phase2a/VideoPromptCompilerService.compilePrompt|通过门禁后同步视频提示词、时长、运镜|方法事务，G，校验租约、授权、规格版本|lockContent → revise|
|S/phase2a/AnimaticAndTimelineService.bindDialogueAudio|配音同步时长和对白|外部探测和导轨合成在外，T，G|lockContent → revise|
|S/phase3b/ModelTierCapabilityRouterService.renderBTier25dMotion|B 级渲染写 generatedVideoUrl、待审状态，更新路由记录。仅存渲染计划时仍递增修订，保留两份片源|FFmpeg 在外，T，G，复验渲染前版本和锁|lockContent → lockForRender → revise|
|S/TargetGovernanceService.transition、markDirty、recordReviewDecision、issueOverrideAuthorizations、consumeOverrideOrThrow|锁稿、解锁、签收、打回、覆写、标脏解除保护|治理行先于镜头，批量 G，治理版本独立 CAS|syncShotVideoLock 或直接 revise，纯审片字段不级联内容脏标记|
|S/PartialSignOffService.batchSignOff、DecisionInboxService.decide、phase3b/AutonomyPolicyAndScreeningService.evaluateAutonomyGate、submitScreeningAction|人工与自动审批、看片室签收|方法事务，G，按审阅修订和依赖复核|TargetGovernanceService → revise|
|S/phase4a/SubShotSurgeryAndMangaFxService.executeSurgerySplice、renderMangaFx|双源、待审和解锁|切片及渲染在外，T，G，比较原始双源、版本及渲染锁|lockRenderTarget → replaceVideo → revise|
|S/phase4b/ExecutiveBriefAndDirectiveService.executeDirectorDirective|批量限时、负向提示、风格和动作参数|预计算治理闭包，T，G，再锁关联规格|revise，避免重复传播|
|S/phase5b/AttentionTriageAndCanvasRedlineService.decideAttentionTriage|绿灯批签、零费预修采用双源和待审|预览合成在外，T，G，复验 revision、两源、审片证据|批签进入 PartialSignOffService，采纳进入 revise|

`service/storyboard/StoryboardService` 仅查询。网关对镜头详情、按场次和主档镜头列表、场次详情与两级场次列表、主档、分集与统计、旧新版本资源正文按键去重，afterCommit 驱逐。季交接另经 `S/phase5b/StudioIpVaultAndCanonHandoverService.executeSeasonCanonHandover` 注册两级场次键。ProjectMediaCompletion、MCP 和 REST 沿用命令回执。VideoComposeService 和 MediaJobCompletion 更新分集成片，路由分类、预演和补拍计划本身不写镜头。通用 SQL 在 `resources/mapper/resource/ResourceMutationMapper.xml`，直接业务字段写入与资源写入共用 patch。

### 审阅依据

|域|绑定范围与验证位置|
|---|---|
|VISUAL_EVALUATION_INPUT|用于 VLM 媒体处理前和提交前的输入比对。锁内比对失败时，自动与人工预审均在挂接尾帧前退出。并发产生的预审报告是输出，不进入该域。新报告入库后，再按签收域计算包含该报告的摘要。|
|SHOT_SIGNOFF、TRIAGE|镜头 ID 和修订、独立双源、帧与提示规格、剧本与 IR、镜头或参考包使用的角色变体和锚点、分集世界状态、连续性与技术评测、声音及规则。三色单额外绑定色级依据，采纳与批签均在锁内复算。|
|AUDIO_TABLE_READ|听审渲染修订、混音内容、演员台词及声线、整集表演谱、配音绑定与全场次声学。分集选镜包括仅挂该集场次的镜头。不含视频路由、报价、预算、画面修订号。渲染开始与提交时比对输入，批准和读取时复核会话证据。|
|BUDGET_QUOTA|项目单价、额度和使用量、池分配、报价所依赖的路由方案和申请数量。裁决前复核预算及池。|
|NARRATIVE、LOOKDEV、EPISODE_CUT|剧本与叙事版本、主资产 PROP 锚点和各变体的 CHARACTER_VARIANT 锚点、主档或分集或场次下的镜头摘要。子资产沿父资产取证。批量决策按 ID 排序，每个目标保留独立版本。|

仅有历史签收状态、缺失摘要、未知域或实时依据不匹配均不能自动放行。人工复核通过 diff 取得 targetVersion 与 dependencyDigest，提交时须原样返回。目标修订冲突使用 VERSION_CONFLICT，旧签复验失败使用 APPROVAL_EVIDENCE_STALE，三色单沿用 STATE_CONFLICT。

## 二、付费及重试

下表中 J 为 `generation/job/GenerationSubmissionService.submitImage、submitVideo`。当前按请求、主体、类型、输入摘要查已有提交，校验生成开关、项目预算、冻结模型与工作流、能力、存储、输入版本，建任务、子项和生成队列。已有根运行扣费时按根运行去重。J 的投递队列与监督事件表相互独立。

|入口与实际调用|准入和选型|幂等与 6.1b 落点|
|---|---|---|
|controller/generation/ImageGenerationController.submit、VideoGenerationController.submit → J|REST 指定模型及工作流，J 冻结|用户 requestId，J 补分层门禁和计划逐笔一致性|
|ai/agentscope/AgentScopePipelineRunService.stream、start、startProjectGeneration、startContinuation → ai/run/AgentRunCoordinator|项目、分镜首尾帧、资产、视频流水线。generation/ProjectMediaOptions.validateRequest、selected 从根运行快照选择模型和画幅，子运行核对父子项目|运行、会话、子工具调用与执行请求各有标识，6.1b 应在根任务准入时绑定并由子任务继承|
|ai/tool/generation/GenerateImageToolExecutor、GenerateVideoToolExecutor → J|项目智能体、画布智能体、工具执行上下文，模型来自工具和项目配置|ResourceToolRequests.requestId，J 绑定主体、模型及计划|
|mcp/McpProjectGeneration.start、submit → startProjectGeneration → 上述执行器|asset_image_generate、asset_image_batch_generate、storyboard_video_generate、storyboard_video_batch_generate，校验租约、授权，按运行扣预算|MCP 账本和 runId，超时重试在首次绑定处查旧决定，再拆单验证|
|canvas/run/CanvasGenerationExecutor.submit → imageFrozen / videoFrozen|节点模型和 API 摘要冻结，节点准入|节点运行键，CanvasBatchReviewService 失败重跑同样经 J|
|controller/generation/AudioGenerationController.create → generation/audio/AudioTaskService.create → AudioTaskWorker.execute → AudioTaskRunner.submit|显式音频模型、通道与输入媒体检查，独立语音队列|主体和 requestId 比对请求哈希，音频入口补层级门禁，retrySave 只重试保存|
|controller/storyboard/StoryboardRetakeController.execute、MCP storyboard_retake_generate → storyboard/retake/RetakeGeneration.plan、submit → videoFrozen|方案确认摘要、模型、工作流、区间和参考片冻结|retake 键和片段起点，按区间核对报价与实发，preview / apply / restore 不生成|
|controller/editor/EditorController.plan、submit → production/ProductionPlans.plan、confirm、submit、execute → videoFrozen|Studio 整场 H3，H3Workflows 的活动模型与槽位，方案版本、确认和摘要|production 加计划主键，J 和 beforeSend 复核逐笔路由|
|mcp/McpProjectProduction.execute 的 production_execute → ProductionPlans.execute|以委托凭据、planId、planVersion、snapshotDigest 核对已确认计划|与手动提交共享计划键，保留委托撤销校验，禁止把 MCP 写权限当作确认|
|EditorController.retrySegment、recoverTake、retryAnalysis → ProductionPlans 同名业务方法 retrySegment、recover、retryAnalysis|失败片段另建方案，原任务核查或重做分析不自动视为新生成|新方案提交进入 execute，旧任务回查保持首次身份与绑定|
|supervision/phase5a/DeltaReviewAndProviderGatewayService.executeOrRecord → ProviderHealthWindow.record、approveRetry → ProviderRetryDispatcher.dispatch|MCP provider_gateway_execute_or_record / REST，校验失败窗口、有效模型和通道，退避后复验|phase5a-retry 加审计主键，图视频进 J，语音进 AudioTaskService，均须复核计划|
|generation/job/RemoteGenerationWorker.dispatch、runOne、execute、submit、verifyBeforeSubmission|调度取租约，冻结输入和 API，发送前生产计划复核，策略 prepare 后实发|子任务及供应商任务号，未知接单状态走查询，6.1b 在发送边界比对并保闸|
|controller/generation/GenerationExecutionController.review → generation/job/GenerationJobCommands.review、recoverVideo|核对原作业版本、权限及远端结果，重试接收时复用已有任务|旧作业号及 expectedRevision，补拉和接收不得重复扣费或另发生成|
|controller/ai/ComfyUiWorkflowController → ai/comfyui/test/ComfyUiTestService.submit、ComfyUiTestWorker → ComfyUiGenerationExecutor|管理员工作流试跑，校验版本、工作流和 API 摘要|独立测试 requestId、执行状态与人工复核，6.1b 明确与项目预算隔离|

赛马选优、RepairPrescription、AUTHORIZE_PAID_L15 和 DirectorDirective 只生成决策、计划或配置。B 级 2.5D、漫画特效、试剪、画框、离线音轨、分集混音及 TakeRepairs 使用本地处理。它们不直接调用外部计费生成模型，随后提交生成仍从上表相应入口进入。

## 三、监督事件与消费

下表路径以 S 为根。每行“是”表示当前生产入口在业务写事务内调用 `phase2b/ReactiveEventOutboxService.publishEvent`，与状态同提交、同回滚。事件插入时生成自增主键 eventId。最后一列列出业务定位维度，供消费端关联，不表示数据库为该组合建了唯一约束。相同目标允许多轮事件，按项目与 eventId 去重。

|事件|触发类与方法|aggregateKind / aggregateId|同事务|业务定位|
|---|---|---|---|---|
|RUN_STAGE_UPDATED|phase2b/ProductionRunRuntimeService.createOrGetRun、advanceStage|productionRun / runId|是|运行、阶段、状态、修订轮次|
|REVIEW_REQUESTED|phase2b/ProductionRunRuntimeService.advanceStage|productionRun / runId|是|阶段、轮次、reviewerSessionId|
|GENERATION_COMPLETED|phase2a/VlmContinuityCriticService.saveInCurrentTx|targetKind / targetId|是|reportId、attemptNo，表示视觉预审通过|
|CRITIC_SELF_HEAL_REQUIRED|phase2a/VlmContinuityCriticService.saveInCurrentTx|targetKind / targetId|是|reportId、attemptNo、verdict，含升级人工|
|DECISION_RESOLVED|DecisionInboxService.decide、phase2b/ProductionRunRuntimeService.advanceStage|decision / decisionId 或 productionRun / runId|是|决策动作，或运行阶段和轮次，须区分聚合类型|
|TOURNAMENT_RESOLVED|phase2b/VariantTournamentService.resolveSession|tournamentSession / sessionId|是|场次、winnerCandidateId|
|REPAIR_PRESCRIPTION_ISSUED|phase2b/SurgicalRepairRouterService.annotateAndCompile|repairPrescription / prescriptionId|是|处方、annotationId|
|LINEAGE_DIRTY_PROPAGATED|ImpactLineageService.markDownstream，含 propagateDirty 和网关调用|sourceKind / sourceId|是|源及 affectedTargets 各自治理版本|
|EPISODE_MASTER_RENDERED|phase3a/PerformanceSoundscapeMasteringService.renderMasteredEpisode|episodeTargetKind / episodeId|是，渲染后写入|mixPlanId、masteredVideoMediaId|
|NARRATIVE_EPISTEMIC_BLOCKED|phase3a/NarrativeBeatEpistemicService.evaluateNarrativeGate|scriptEpisode / 合约 episodeId，字段空时用合约 id，无合约时用集号|是|episodeNumber、issues、eventId|
|STAGE_AXIS_CROSS_BLOCKED|phase3a/SpatialStageBlockingService.validateSceneSpatialContinuity|storyboardScene / sceneId|是|场次、blockedShotIds、eventId|
|MODEL_ROUTE_DEGRADED|phase3b/ModelTierCapabilityRouterService.reportRouteOutcomeAndFallback|shot / shotId|是|attemptIndex、原模型、目标模型|
|AUTONOMY_AUTO_APPROVED|phase3b/AutonomyPolicyAndScreeningService.evaluateAutonomyGate|targetKind / targetId|是|目标、policyVersion、eventId|
|TASTE_CALIBRATION_UPDATED|phase3b/AutonomyPolicyAndScreeningService.recordTasteCalibration、toggleTasteCalibration|tasteCalibration / anchorId|是|锚点、action、active、eventId|
|CROSS_EPISODE_CIRCUIT_TRIPPED|phase3b/SeasonBatchDagAndCircuitBreakerService.tripCircuitBreaker、autoTripCircuitsForDirtyAssets|seasonBatch / batchId|是|批次、circuitEventId、冻结节点|
|CROSS_EPISODE_CIRCUIT_RECOVERED|phase3b/SeasonBatchDagAndCircuitBreakerService.recoverCircuitBreaker|seasonBatch / batchId|是|circuitEventId、恢复节点|
|WORKBENCH_STAGE_COMMITTED|phase4b/AgentWorkbenchAndWorldContinuityService.commitWorkbenchStage|workbenchSession / sessionId|是|runId、sessionId、stageCode|
|GOLDEN_DRIFT_CIRCUIT_TRIPPED|phase4b/AgentWorkbenchAndWorldContinuityService.evaluateGoldenDrift|goldenDriftAudit / 审计 id|是|基准集、被检集、审计 id|
|EXECUTIVE_BRIEF_RESOLVED|phase4b/ExecutiveBriefAndDirectiveService.chooseExecutiveBriefOption|executiveDecisionBrief / briefId|是|decisionId、selectedOptionCode|
|DIRECTOR_DIRECTIVE_EXECUTED|phase4b/ExecutiveBriefAndDirectiveService.executeDirectorDirective|directorDirective / 手令 id|是|手令 id、eventId|
|RELEASE_BUNDLE_PACKAGED|phase4b/ReleasePackagerAndRetentionFlywheelService.packageReleaseBundle|releasePackageBundle / bundleId|是，打包后写入|bundleId、平台、状态|
|SUBSHOT_SURGERY_SPLICED|phase4a/SubShotSurgeryAndMangaFxService.executeSurgerySplice、renderMangaFx|subshotSurgeryPlan / planId 或 mangaFxSpec / specId|是，渲染后写入|聚合类型、输出媒体、时间线版本|
|TABLE_READ_APPROVED|phase4a/VocalProsodyAndAcousticService.approveOrGetTableRead|tableReadSession / sessionId|是|sessionId、renderedAudioMediaId、eventId|
|SCRIPT_IR_LOCKED_AND_DERIVED|phase5a/ExecutableScriptIrAndBudgetGateService.lockAndDeriveScriptIr|storyboardEpisode / episodeId|是|剧本版本、分集|
|PROVIDER_GATEWAY_FAILOVER_OR_SANITIZED|phase5a/ProviderHealthWindow.record|规范目标类型 / targetId|是，仅健康窗口及审计|auditId、outcome，付费重试另行提交|
|ATTENTION_TRIAGE_DECIDED|phase5b/AttentionTriageAndCanvasRedlineService.decideAttentionTriage|storyboardEpisode / episodeId|是|decision、shotIds、previewId 或 eventId|
|SEASON_CANON_HANDOVER_COMPLETED|phase5b/StudioIpVaultAndCanonHandoverService.executeSeasonCanonHandover|storyboardEpisode / 目标首集 id|是，复制后写入|lineageId、源项目和终集、目标首集|

### 游标与 ACK

- 27 类事件统一使用 `afv_event_outbox.id` 作为 eventId。业务命令幂等键在各自的账本、运行或资源命令处生效，publishEvent 本身每次插入新行。消费者在本地以项目、consumerId 和 eventId 去重，业务落库成功后才确认。Webhook 每次发送生成新的 `dlv-` UUID 作为 deliveryId，记录一次传输尝试。重投和 replayEvent 复用原 eventId。
- pullEvents 按项目和可选运行、事件类型过滤，严格取 id 大于游标的事件并升序返回。显式 afterEventId 优先，否则读该项目下 consumerId 的 ACK。acknowledgeCursor 使用 upsertMonotonicCursor 单调前进。不同客户端、不同过滤条件必须使用各自稳定的 consumerId，按已处理批次确认，不能共享游标抢先跳过另一端。
- SSE 在提交后通知，不保证跨进程持久投递。断流后按已确认游标补拉，订阅与补拉交集按 eventId 去重。自增 ID 不承诺跨事务提交顺序，后续跨实例实现还需解决晚提交空洞。双端裁决以决策版本 CAS、目标版本和依赖复验为准，事件 ACK 不授予审批权。
