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

## 后续

保留进行中目录供 6.1b 叠加。跨家族盲审、付费分层和混版切流尚未执行。
