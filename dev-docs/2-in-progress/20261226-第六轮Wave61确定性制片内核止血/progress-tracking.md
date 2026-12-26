# 交付进度

## Wave 6.1a

基线 `db7035d082dbb349fddf2dccad45c22ce7134b2c`，分支 `eric/wave61a-kernel-gateway-evidence-pr2a`，代码提交 `6aae5292fad470a4c76fefcd94ab12fedff175d9` 和 `f2a92f9df2f1ce3f0ffae1d5b5f2dc5e55609379`。工作树仅本地提交，未推送或部署。

- 按调用链核对写镜、付费、补拍、工作流试跑和监督事件。198 个 MCP 枚举及 27 个事件名称保持不变。三色单、人工批签、看片室、自动签收与听审使用各自的审阅依据。
- 主档总时长随镜头时长变更同步计算。重排时按镜头 ID 取锁，回执按 sortOrder 和 ID 返回。测试在改动锁序后发现回执排序错误，修正后原断言通过。
- 研发中发现把全部角色变体计入单镜摘要会误伤不关联的镜头。已改为按角色、场景、参考包和世界状态选取。续季交接先完整校验角色映射，避免错误被后续资产查询遮盖。

## 首次交付验证

- 使用工作树内临时解包的 JDK 21、FFmpeg 和 FFprobe 6.1.1，经 Bash 启动 Maven Wrapper。默认测试 1,731 项，失败、错误、跳过均为 0，含 Flyway 命名与生产源码守护。
- 独立 MySQL 8.4.6、Redis 7.4.5 测试容器。Flyway validate 检查 60 份迁移，空库应用 36 份至 1.1.4.4.19。覆盖从 .17 升级 .18、.19 并保留旧账本归属约束。对象存储测试通过既有 test.minio.image 参数选择可用的 Chainguard MinIO 实例。
- 新套件 SupervisionWave61aKernelIntegrityIT 12 项通过。用未递增修订的数据库改动分别替换两个片源、锚点、世界状态和参考包，验证旧签、绿灯和自动放行均被拦截。另验听审防抖、旧证据、缺失评分、续季映射与双列表、真实渲染与零费采用、六线程单胜者、血缘及事件回滚。
- 容器回归按套件最后结果去重，共 26 个套件 226 项，失败、错误、跳过均为 0。首次合跑发现并发预审将另一线程刚写入的报告视为自身输入漂移。分离输入与签收摘要后，保留原四线程轮次断言，复跑 SupervisionPhase2aCapabilitiesIT、SupervisionPhase2UnifiedSynergyIT、SupervisionPhase3UnifiedSynergyIT 和新套件，17 项通过。既有单元测试保留原隔离测试方式，新内核 IT 全程使用真实服务。
- 前端 pnpm exec tsc --noEmit、pnpm exec next build、6 个变更文件的严格 ESLint 和 61 项监督相关测试通过。全仓 pnpm exec eslint --max-warnings=0 返回非零，7 个与基线相同的文件共 9 个警告，0 错误。未修改共享组件和检查配置。

|容器套件|通过数|
|---|---:|
|Supervision 全部 16 个套件，含 Wave2Pr2bConcurrencyLocks 20 项和 Wave61aKernelIntegrity 12 项|75|
|ResourceCommandIT / GovernanceDeletionIT / StoryboardSceneBindingIT|72 / 20 / 5|
|GenerationExecutionWiringIT / CanvasProjectForkIT|31 / 16|
|ConfigSecurityIT / ConfigRollingIT / StorageEventSecurityIT / StorageEventRollingIT / OpsObservabilityIT|1 / 1 / 1 / 1 / 3|

## R1 盲审修订

在 `bb2cc00d5c899b4af2b7f3e3ba6d241147d55dc1` 上处理 2 项 P1、3 项 P2 和 3 项 P3。

- 视觉预审在锁定目标后立即复核输入。人工和自动两条路径遇到漂移均停止，旧分数、尾帧和事件均不写入。场景中的角色名和越界编号保留在原始证据，仅规范正十进制 Long 键参与资产关联。
- 预演 GET 只读比对证据，历史缺证或镜头变更返回未批准。决策提交与裁决保留锁内校验。定妆按主资产、角色变体及锚点类型取证，子资产先查父级。
- 听审渲染与复核共享分集选镜条件，覆盖直接挂集和仅挂场次的镜头、按分集归属的表演谱和全场次声学环境。纯单价及视频路由调整不作废听审。
- 区分空地址与同名字面量。续季交接提交后驱逐两级场次列表与统计。前端补齐三色证据类型，切点归下一镜，末镜包含结束时间及后端允许的 50 毫秒尾差。

### R1 复测

- 后端默认 1,731 项通过。26 个真实容器套件先跑 226 项，随后用扩展后的内核套件 19 项替换同套件原 12 项，按套件去重合计 233 项，失败、错误、跳过均为 0。覆盖全部 16 个监督套件 82 项及首次交付的其他 10 个套件 151 项。Flyway 校验 60 份迁移，空库应用 36 份至 .19。
- 内核套件在真实本地评分返回时换片，验证自动开关两种状态均无旧报告、衔接尾帧和成功事件。独立事务占用治理行期间只读查询成功，历史缺证和改镜请求均实测 HTTP 200、未批准。另覆盖同号异类锚点、子资产父级、角色名与溢出编号、仅挂场次的镜头、残留表演谱、无镜头场次声学、地址隔离和交接统计刷新。
- 本 PR 相对基线的 9 个前端变更文件严格 ESLint 通过。类型检查、Next 构建、62 项监督前端测试均通过，0 跳过。未改共享 UI、历史迁移或 common/security。

## Wave 6.1b

- 边界为 `97615b9467b60a15638fd071d721000fddde250f`。本地分支 `eric/wave61b-layered-gates-routing-replay`。核验 `db7035d082dbb349fddf2dccad45c22ce7134b2c` 为祖先。没有改写既有提交、历史 SQL、公共安全代码或前端。
- 首次提交绑定原请求、目标修订及计划。预演引导图和样声可以独立生成，正式片源、选片、合成与母带入口检查来源用途。正式拍摄复验预演、听审、参考包、角色知情权、世界状态和当前八槽。工作台忽略调用方自报结果。
- 正式视频按许可模型和路由方言构造实发，首次绑定及子任务记录可逐笔核对。定价归预算与路由域。重试退避在事务外，候补失效时续扫，耗尽停止。保闸只限制新派发，保留重放、查询、准入复查、在途处理和配置密文读取。
- 修正了批量成片写回导致同批排队镜头误失效，以及并发首尾帧写回先后导致的误拦。两类并发均按系统命令、身份和资源修订复验。刷新旧测试数据时保留原有审批锁、租约、预算、回填及镜头引用顺序断言。
- 远端未返回标签，仓库发布记录至 v1.4.3，工作版本 1.4.4。临时空库核验后追加 .20，真实 MySQL 校验 61 份迁移，并测试从 .17 升至 .20。发布前仍需按正式发布流程核对主分支及发布状态。

### 6.1b 验证结果

- 使用 JDK 21 和 Maven Wrapper，启用 `RETAKE_FFMPEG_TEST=true` 与 `-Dtest.ffmpeg=true`，后端默认测试 1,731 项通过，包含 Flyway 命名测试 3 项。FFmpeg 和 FFprobe 使用本机静态工具。默认 MinIO 镜像拉取返回 401，通过已有参数选择 Chainguard MinIO。MySQL 8.4.6 空库应用基线及后续共 37 份迁移至 .20。
- 实际容器按各套件最终一轮结果去重，共 28 套、258 项，失败、错误、跳过均为 0。默认测试和容器套件合计 1,989 项。合跑出现的首尾帧并发误拦已修复，生成执行全套 31 项复跑通过。早期有一次 AgentScope 异步清理失败，最终全套未复现。临时副本缺少相邻前端版本文件时的命名检查已补齐原文件路径复测。
- 新套件直接使用 Spring Bean、真实容器和 FFmpeg。逐项撤掉六道门禁，验证 MCP 单个和批量、重试、已授权 H3 委托、正式提交及伪造工作台清单全部被拦截。通过路径覆盖实际受理、候补第三项、执行器输入、工作台空自报提交、跨项目同号隔离、v7 至 v8 重放、只读准入、保闸两级配置和密文读。H3 委托使用持久化的已授权计划夹具，未调用外部商业供应商。既有 HTTP 执行套件使用本地受控供应商。
- 验收只在本工作树及隔离环境进行。未执行生产切流、打标签、推送、创建 PR 或发布。混版操作按[切流手册](cutover-and-rollback-runbook.md)另行授权执行。

|真实容器范围|通过数|
|---|---:|
|Supervision 全部 17 套，含 6.1b 13 项、6.1a 19 项、并发锁 20 项及 .17 升级|95|
|ResourceCommandIT、GovernanceDeletionIT、StoryboardSceneBindingIT|72、20、5|
|GenerationExecutionWiringIT、GenerationJobPersistenceIT、CanvasProjectForkIT|31、12、16|
|ConfigSecurityIT、ConfigRollingIT、StorageEventSecurityIT、StorageEventRollingIT、OpsObservabilityIT|1、1、1、1、3|

## PR-6.1b 盲审 R1 修复

从 `ed53fc002af0f6528bb52164d5220f82f7499032` 追加修复，保留 6.1a 和初版 6.1b 提交边界。沿用 .20 的用途列，未增加迁移。

|盲审项|修复与回归范围|
|---|---|
|P0-1 二次加工|微创计划、拼接、补桥、动效主片及搭配片、打击停顿、三色评审衍生、分集和画布合片、整场修订与交付在正式加工前检查输入。正式输出在登记时写入用途。动效真实合成与前置件拒绝分别验证。|
|P0-2 补拍回写|源片与候选在绑定、试剪、任务执行、核验和应用时复验。试剪母版须有正式标记。覆盖混版补账发现候选受限后的试剪拒绝及采用回滚。补拍生成继续比对签署的路由摘要和正式准入。|
|P1-1 许可和模型|项目管理员通过 GET、PUT 维护分模态许可与默认值，普通编辑和外项目账号均拒绝。无专属许可时允许已启用模型与有效渠道，配置后按许可模型和渠道匹配。显式合规生图模型优先，未指定时按四层解析。|
|P1-2 听审音频|逐句处理音轨、听审混音和视频带前置用途。对白、配乐、音效在绑定、混音计划和母带渲染阶段复核，覆盖历史音轨被重新分类。|
|P1-3 时间线和 Studio|热换、刷新拒绝前置件，Studio 跨项目复制继承原用途，金库晋升及旧快照分叉复核媒体引用。离线分轨继承输入用途，预演与参考衍生保持前置。|
|P2-1 切片装配|补拍切片显式装配付费服务依赖，保留生产必填依赖和既有批次回滚测试。另验媒体业务绑定、源导入、预览、生成素材及画布持久化。|
|P2-2 2.5D|写镜前核验全部六项，外部渲染后及入库写回事务复验。前置模式保留成片位，正式模式经统一网关递增修订。原有缓存与并发用例使用真实预演和听审批准。|
|P2-3 历史边界|已删除分镜、场次或分集明确阻断。无证据的用途、工作台上下文、路由版本、报价及摘要不得用于正式提交。历史记录不通过新请求自动补签。|

### R1 验证范围

- 在隔离 MySQL 8.4.6、Redis 7.4.5、MinIO 实例及本地 FFmpeg 环境复核。保留既有切片的模型边界替身，新增前置用途、准入、模型策略及越权拒绝用例使用真实 Spring 服务和持久化媒体。未向商业渠道提交任务。
- 首次补测发现手工装配的声景和发行单测缺少用途检查组件，已补齐。隔离运行时显式启用无界面 Java2D，避免测试进程尝试连接主机显示器。2.5D 已批准用例复用预演清单，不重复插入同一分集。额外画布回归发现单资产直创无法定位镜头，改为绑定实际资产和修订，验证前置身份及禁止晋级。
- 默认单测 1,731 项，开启 FFmpeg 媒体回归和八项真实补拍合成测试。Flyway 命名 3 项，校验 61 份迁移。所有历史 SQL、公共安全代码及前端均未变更。

|容器覆盖|用例数|
|---|---:|
|SupervisionFiveCapabilitiesIT、SupervisionScopeMigrationIT|8、1|
|SupervisionPhase2a、2b、2Unified|1、2、2|
|SupervisionPhase3a、3b、3Unified|1、1、2|
|SupervisionPhase4a、4b、4Unified|1、1、2|
|SupervisionPhase5a、5b、5Unified|6、7、8|
|SupervisionWave2Pr2bConcurrencyLocksIT、SupervisionWave61aKernelIntegrityIT、SupervisionWave61bAdmissionRoutingReplayIT|20、19、19|
|GovernanceDeletionIT、ResourceCommandIT、StoryboardSceneBindingIT|20、72、5|
|MediaJobIT、GenerationExecutionWiringIT、GenerationJobPersistenceIT|25、31、12|
|ConfigSecurityIT、StorageEventSecurityIT、OpsObservabilityIT|1、1、3|
|ConfigRollingIT、StorageEventRollingIT、CanvasProjectForkIT|1、1、16|
|增补 GenerationMediaIT、MediaPreviewIT、CanvasPersistenceIT、MediaResourceIT、MediaBusinessBindingIT、MediaSourceImportIT|9、11、22、13、6、10|
|增补 CanvasRunWiringIT，含单资产有首帧和无首帧两种预览|55|

按套件最后结果去重，任务覆盖及滚动升级回归 29 套 289 项，增补媒体、画布 7 套 126 项，合计 36 套真实容器 415 项。后端默认 1,731 项与容器合计 2,146 项，失败、错误、跳过均为 0。收尾重跑的 102 项包含命名 3、6.1b 19、媒体作业 25 和画布执行 55，未重复计数。本轮未发布、推送、部署或访问生产环境。
