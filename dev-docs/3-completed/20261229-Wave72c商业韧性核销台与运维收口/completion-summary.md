# Wave 7.2c 商业韧性、核销与运维交付

本地分支 `eric/wave72c-tts-resilience-reconcile-ui-ops` 叠栈在 `19fd700c`。后端实现提交 `533187ae`，Web 提交 `49f9fa9d`。仅本地提交，无推送、PR、部署、生产操作或外部付费调用。

## 最终范围

- `DialogueTtsProvider` 保留 Google Gemini、Vertex 和样音校验，增加 OpenAI 兼容 `/audio/speech` 单次提交和 WAV 入库。镜头备路校验项目、声线、样音、模型与到期时间。预占、发出时复核，既有业务意图和目标锁保护同镜头。过期租约只查原单，有输出时只重试入库。
- `AuthoritativePricingService` 使用渠道、模态和计量规格，单价由已核实的正实扣除以数量得到。样本限制在基础价的 0.25 至 4 倍，首笔直接取值，此后新样本权重 25%，有效价保留基础价下限。首次结算与预算、校准同事务提交，重复回调及人工补签不重复调账。
- 图像、视频、音频共享按配置编号的分钟窗口，连续三次失败熔断，30 秒后允许半开探测。429 和 503 支持延迟秒数和 HTTP 日期。回调按渠道密钥、时间窗、正文签名、订单归属和回调编号核验。冻结账单保持管理员审核。
- 总导演台「做决定」支持状态、目标及分页检索，查看单据、报价与审计，重查后人工实扣或零额释放，刷新预算和超额停单提示。无权限时隐藏操作。「做决定」及验收显示“内部双签不替代法定广告审查”。
- 凭据演练和回填覆盖 API、存储、事件订阅、Orca 通道和敏感系统配置。未重传密钥时自动回填明文，显式换新可覆盖损坏密文。ComfyUI 支持精确出站主机配置、只读探测、版本判断与图像和视频的配置化定时。生产源码未检出历史 ZeroTier 地址。
- 唯一迁移 `V1.1.4.4.28__wave72c_tts_failover_pricing_ops.sql` 新建 `afv_tts_failover_audition`、`afv_provider_spec_pricing`、`afv_provider_callback_dedupe`。在 `afv_charge_reservation` 追加可空的 `provider_code`、`spec_key`、`pricing_quantity`、`base_unit_price`。历史迁移和 Maven Wrapper 权限未改。

## 验收结果

单轮使用 JDK 21、6 个 Surefire 进程、每进程 4 个处理器、Spring 上下文缓存上限 1。通过 `bash mvnw` 一次选择 `*Test,*Tests,*IT`，XML 与 Maven 汇总一致。

| 范围 | XML 数 | 用例数 | 失败 | 错误 | 跳过 |
|---|---:|---:|---:|---:|---:|
| 单元及契约 | 318 | 1757 | 0 | 0 | 0 |
| 集成 | 93 | 880 | 0 | 0 | 0 |
| 合计 | 411 | 2637 | 0 | 0 | 0 |

Flyway 校验 69 个迁移，当前版本 `1.1.4.4.28`。命名、注册表、MCP 分面预算和无同步休眠门禁通过。生产 Java 无 `Thread.sleep`，未新增硬编码凭据。全量运行日志未检出 `enc:v1:`。按 UTF-8 字节数除以 3.5 向上取整，首包与编排均为 2136，七工序为脚本 11646、资产 11366、分镜 11594、视频提示 9739、视频提交 8719、局部修复 8265、母版发行 8615。保留 211 个 MCP 工具。

20 笔订单实际发送 20 次，预占 188、实扣 191，跨主备重复扣费 0。另验秒数和 HTTP 日期退避、配额及半开、错签及过期拒绝、回调去重、凭据演练与二次零变更、损坏密钥修复、私网和元数据守卫、ComfyUI 回环探测和定时计算。未在真实 GPU 上执行工作流。具体计量及待上线验收见同目录台账和清单。

Web 全量 `tsc --noEmit` 零错误，`eslint --max-warnings=0 .` 在仓库配置下零错误零警告。共享 UI 的两个文件级规则例外及虚拟滚动处的定向说明见技术债。脚本 471 项、模块 59 项、生产构建上的浏览器回归 8 项均通过且无跳过。Next 构建成功，23 个静态页面。浏览器用本地 API 桩，验证非管理员、筛选、重查、金额校验、核销、审计、超额提示及桌面和窄屏明暗主题的焦点。未修改依赖声明和锁文件。

## 前端行数

以下路径相对 `ai-fusion-video-web/`。

| 文件 | 行数 |
|---|---:|
| `app/(dashboard)/projects/[id]/scripts/page.tsx` | 771 |
| `app/(dashboard)/projects/[id]/storyboards/_components/storyboard-reference/batch-frame-generate.tsx` | 419 |
| `app/(dashboard)/projects/[id]/supervision/_components/ShowrunnerTriModeShell.tsx` | 192 |
| `app/(dashboard)/projects/[id]/supervision/_components/charge-reconciliation-panel.tsx` | 289 |
| `app/(dashboard)/settings/ai-models/_components/comfyui-test-fields.tsx` | 170 |
| `components/script/source-preview-directory.tsx` | 260 |
| `eslint.config.mjs` | 30 |
| `lib/api/supervision-charges.ts` | 40 |
| `lib/generation-capabilities.ts` | 319 |
| `lib/supervision-charges.ts` | 56 |
| `scripts/supervision-charges.test.ts` | 36 |
| `scripts/supervision-director.browser.mjs` | 346 |
| `scripts/supervision-phase4-unified.test.ts` | 240 |
| `scripts/supervision-phase5-unified.test.ts` | 65 |
| `scripts/tool-arguments.test.mjs` | 155 |
