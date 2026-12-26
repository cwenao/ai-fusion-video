# Wave 6.1 入口与事务契约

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

6.1b 从 `97615b9467b60a15638fd071d721000fddde250f` 叠加。下表的 J 表示 `GenerationSubmissionService` 的受理事务及其调用的 `PaidDispatchService`。首次绑定之前只使用原始请求、登录身份和访问范围。已有回执在检查新派发开关之前返回。新请求在门禁、计划和模型校验通过后才能交给生成队列，事务内的失败会回滚任务、子项和预算写入。

|入口|实际受理、用途和准入|绑定、发送与保闸|
|---|---|---|
|REST ImageGenerationController、VideoGenerationController|J。图像按资产或引导镜头归属校验。项目视频须给出 shotId，复核六项和正式路由。无项目的独立视频标为 STANDALONE，禁止转为正式片源|原请求摘要命中后查旧作业并验读权。输入变化报 IDEMPOTENCY_PARAM_DRIFT。首次缺定位报 TARGET_CONFIRMATION_REQUIRED|
|fusion_asset_image_generate、fusion_asset_image_batch_generate|McpProjectGeneration 先查主体账本，再核对资产、租约、覆写和解析后的图像模型。前置图像不要求预演或听审|首次封存各子资产版本和模型，子任务按根运行摘要复验。根运行已扣预算时 J 不再扣|
|fusion_storyboard_video_generate、fusion_storyboard_video_batch_generate|同一受理器在扣费前逐镜核对场次、租约、六项和各镜计划。无有效授权候补时停止|principalKey、projectId、action 和原 requestId 唯一定位首次运行。各镜版本、计划版本、摘要和模型保存在首次绑定中。后台子任务不得改拍新修订|
|AgentScopePipelineRunService、GenerateImageToolExecutor、GenerateVideoToolExecutor|根流水线先检查暂停状态。视频按目标计划选择能力并准备引用，图像按用途解析。全部进入 J|Agent 原运行和 toolCallId 固定受理身份，ProjectMediaCompletion 核实权限和修订后回填。仅同一父运行中成功的正式系统回填可还原前一版两个输出字段和配套父级空修订，其他变化实时进入审批摘要|
|CanvasGenerationExecutor、CanvasBatchReviewService|imageFrozen / videoFrozen → J，校验节点模型、工作流和 API 指纹，项目正式视频同样需要镜头定位。单独绑定一个子资产且没有镜头或视频、音频引用的画布动效预览，以已授权的子资产和修订为目标，按前置用途登记，禁止回填成片|节点键与审批上下文保持不变，禁止按默认模型重发|
|StoryboardRetakeController、fusion_storyboard_retake_generate|先读补拍原回执。预检确认绑定路由摘要、片段及参考顺序，生成前查正式路由。RetakeGeneration → videoFrozen → J|补拍请求与选区起点区分子任务。使用已确认的局部时长和动作，禁止用整镜覆盖片段。预览、应用、还原不派发|
|EditorController.submit、fusion_production_execute|ProductionPlans.consume 验证操作者、委托或授权、整场逐镜版本及签署路由、审核和工作流。videoFrozen → J|EditorCommands 与 MCP 账本保留原回执，按 production 加计划编号受理。beforeSend 复验委托、镜头和工作流。fusion_production_take 为已有 Take 详情查询，没有付费副作用|
|retrySegment、recoverTake、retryAnalysis、GenerationJobCommands.review / recoverVideo|新片段仍需预检并确认，原单补查和重做分析沿用原记录|原作业状态查询、取消、接收及保存继续开放。未知接单只查原供应商请求|
|provider_gateway_execute_or_record、DeltaReviewAndProviderGatewayService|ProviderHealthWindow 短事务记账，ProviderRetryDispatcher 在事务外等待。复核原稿、租约、授权和模型，图视频经 J，TTS 经音频服务|phase5a-retry 加审计行号。视频任务绑定镜头修订，外部重试不得重新选择系统默认|
|AudioGenerationController → AudioTaskService → AudioTaskWorker|原音频请求命中先重放，样声标记 TABLE_READ_VOICE_SAMPLE。听审与预演的本地生成不依赖正式批准|受理和新发送均查保闸，已有响应的 retrySave 仅重做保存|
|画布配乐及音效 CanvasMediaJobs → CanvasAudioProcessor → SoniloAudioClient|只对 MUSIC_GENERATION、SFX_GENERATION 检查保闸。受理、创建付费意图及实际发送前均复验|已有供应商任务号的轮询、接收、回写和许可释放不受影响。AUDIO_MIX 是本地混音|
|分集合成 VideoComposeService、ComposeBgmProcessor，管理员 ComfyUiTestService、ComfyUiTestWorker|外部配乐、音效和工作流试跑在创建及发送前查保闸。试跑核对管理员、工作流版本和输入，不占项目拍摄预算|试跑先查原 requestId，已有 providerId 继续轮询。配乐按作业和音轨识别原提交|
|RemoteGenerationWorker.submit|准备协议请求后、创建新供应商意图前复验保闸、原参数摘要、模型、渠道及正式路由。网络请求与保存均在事务外|每个远端任务的模型及参数须与受理快照一致。保闸报 DISPATCH_GUARD_ACTIVE，已在途的轮询、回执和文件登记继续执行|

### 服务端复验与晋级

- `FormalAdmissionService` 通过 `GET /api/supervision/projects/{projectId}/gates/shots/{shotId}/admission` 提供只读复验。逐项核对镜头所在预演清单、决策台批准及依赖、听审音频摘要、参考包所指矩阵及媒体、角色知情权、世界状态和当前修订八槽规范。第一集必须有入场快照，后续分集比对上一集退场和本集入场。失败返回 `FORMAL_ADMISSION_DENIED` 和 `missingGates`。
- `WorkbenchEvidence` 使用服务端阶段清单。SCRIPT 查合同、节拍及泄露，ASSET_ANCHOR 查参考矩阵和场景，SHOT_PLAN 查节奏、轴线和连续性，VIDEO_PROMPT 查八槽及检出时的避坑记录，VIDEO_SUBMIT 查六项及同源预检和视觉报告，SURGICAL_REPAIR 查已应用处方，MASTER_RELEASE 查漂移、安全区与合规清单。无法定位证据时拒交。中止仍核验身份和租约。三个自报门禁字段均不参与放行或幂等指纹。
- 模型按项目许可校验模型和 API 渠道。职责、项目、用户、系统配置依次解析，职责使用服务端工序用途。正式计划复用 shotTier、dialectFamily、fallbackChainJson，新增 planVersion、purpose、targetVersion、frozenQuoteJson、routingDigest。候补指针只前进，耗尽返回 EXHAUSTED_ESCALATED。路由报价参与预算依据，不进入听审摘要。
- 前置资产图、引导帧、样声及预演视频在媒体登记时标明用途，复制和绑定保留标记。StoryboardMutationGateway、MediaBindingObserver、选片、导入、粗剪、分集合成及母带验证正式用途，拒绝 ARTIFACT_PURPOSE_MISMATCH。前置件只能用于引导或审阅，正式镜头须另行通过准入生成。
- R1 将用途复验延伸至手术底片、桥接和锚点、漫剧搭配片、打击停顿每镜、时间线热换、对白和声景 BGM/SFX、补拍从绑定到实际采用、Studio 金库晋升与分叉。新登记原件为 ORIGINAL_SOURCE。正式合片、交付与试剪母版以正式用途入库，样声单句和整集听审保留样声用途。仅复制时沿用原用途，不能借复制升格。项目画布的 VIDEO_COMPOSE 展开分集冻结的每条片段，AUDIO_MIX 检查视频和所有输入音轨，生成及登记时复核。个人画布加工产物保持 STANDALONE。
- B 级 2.5D 在正式写镜模式下，于渲染前、文件登记前及最终写回事务中复验准入，经统一网关推进修订。预演模式保持前置用途，不能改写成片位。项目管理员通过 GET / PUT model-policies 维护分模态许可及四层默认，规则见切流手册。
- 保闸、旧行处置与切流步骤见 [切流手册](cutover-and-rollback-runbook.md)。

赛马选优、RepairPrescription、AUTHORIZE_PAID_L15 和 DirectorDirective 只生成决策、计划或配置。B 级 2.5D、漫画特效、试剪、画框、离线音轨、分集混音及 TakeRepairs 使用本地处理。它们不直接调用外部计费生成模型，随后提交生成仍从上表相应入口进入。

## 三、监督事件与消费

下表路径以 S 为根。每行“是”表示当前生产入口在业务写事务内调用 `phase2b/ReactiveEventOutboxService.publishEvent`，与状态同提交、同回滚。事件插入时生成自增主键 eventId。最后一列列出业务定位维度，供消费端关联，不表示数据库为该组合建了唯一约束。相同目标允许多轮事件，按项目与 eventId 去重。

|事件|触发类与方法|aggregateKind / aggregateId|同事务|业务定位|
|---|---|---|---|---|
|RUN_STAGE_UPDATED|phase2b/ProductionRunRuntimeService.createOrGetRun、advanceStage|productionRun / runId|是|运行、阶段、状态、修订轮次|
|REVIEW_REQUESTED|phase2b/ProductionRunRuntimeService.advanceStage|productionRun / runId|是|阶段、轮次、reviewerSessionId|
|GENERATION_COMPLETED|phase2a/VlmContinuityCriticService.saveInCurrentTx|targetKind / targetId|是|reportId、attemptNo、evidenceGrade、missingMandatoryChecks，预审结果不授予自动签收权|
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
|DISPATCH_PLAN_SETTLED|kernel/DispatchQueue.finish|dispatchPlan / planId|是|jobId、status、resultId，按原派发作业关联|

### Wave 6.2 新入口

| 入口 | 权限与幂等 | 派发及回写 |
| --- | --- | --- |
| `fusion_project_create` | 全范围写凭证，仅当前个人或团队空间，凭证与请求编号绑定 | 资源命令返回项目和工作区，无付费操作 |
| `fusion_storyboard_frame_generate` | 项目编辑、租约、版本、批次及代次 | 显式引导或正式用途，图像受理、预占、临发复验和来源登记 |
| `fusion_dialogue_tts_submit` | 同上，台词从目标镜头读取 | 显式样声或正式用途，异步配音作业、报价和未知单冻结 |
| `fusion_generation_get` | 原提交凭证 | 旧流水线和新增作业分开查询，回执不触发重发 |
| Phase 2B 盲标及定向修复 | 管理员 REST，独立校准和候选分支 | 双重复验后经 StoryboardMutationGateway 原子晋级，停机转决策台 |

### 游标与 ACK

- 全仓 201 个工具、28 类事件。业务写事务按项目在分配事件编号前取得序列锁。Webhook 的 deliveryId 标识单次传输，重投沿用原 eventId。
- SSE 与拉取按 Last-Event-ID、afterCursor、旧 afterEventId 的优先级选择位点，不能倒退到同消费者已确认位置之前。消费端按项目、消费者和事件编号幂等处理后累计确认。相同过滤条件使用稳定 consumerId，不同过滤条件独立确认。
- SSE 持续从数据库按序补拉其他实例提交的事件。游标越过保留边界时用 `SNAPSHOT_REBUILD_REQUIRED` 重建，再按 rebuiltCursorId 续拉。该控制消息不计入事件目录。事件确认不授予审批、解冻或解锁权限。
