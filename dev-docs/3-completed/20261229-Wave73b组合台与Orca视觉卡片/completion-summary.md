# Wave 7.3b 组合台与 Orca 视觉卡片验收

开发分支 `eric/wave73b-fleet-cockpit-orca-cleanup`。功能验收提交 `5b283cd4e6085d252f2082d46593eccc42404b2e`，叠栈基线 `cdef3e51`，主线对照 `e1efcb9f`。本记录仅追加开发文档。

## 交付范围

- 在组合监督台按项目访问权聚合活跃项目。合规、未知扣费、降级证据、投递耗尽优先，其余按资金、镜数和交期排序。逐组展开进入项目。系统管理员可设全局额度与审批渠道。
- 全局策略与项目预占共用派单锁，按项目池实际合计核算，复用入口预扣时仅计差额。MySQL 双项目并发试验中，12 笔各 7 点竞争 21 点余额，3 笔预占、9 笔拒止，无多记和余额超发。
- 导演台首屏合并请求，诊断与核销按需读取。画框先试算再签发单次授权，锁内复核摘要。手令试算不落草稿。保留原制作页，复用混音波形、音轨试听与 OCR 定位校对。核销按行展示审计快照，管理员可补签未审计的已结算订单。
- Orca 使用单张静态 JPEG，含数据前缀的编码串也限制在 81,920 字节内。事务内认领，事务外取片、压缩、投递，再按尝试序号回写。失败指数退避，超时回收，耗尽升级。回签查验投递、身份、签名和版本，强授权留在站内。专属投递事件及项目游标支持断线续读。
- 旧基准声线预演改验零账单，正式商单仍核对账本。并行试制发生超期时优先返回已提交的暂停，防止其他分支的旧代次错误将其标记为失败。

## 门禁实测

| 验收 | 结果 |
| --- | --- |
| Surefire 单元测试 | 322 份 XML，1773 项 |
| Surefire 集成测试 | 95 份 XML，892 项 |
| 后端合计 | 2665 项，失败、错误、跳过均为 0 |
| 迁移和协议 | 命名检查、容器内 Flyway validate、MCP 技能同步与令牌预算、生产派单禁睡眠检查全部通过。213 个注册工具、210 个项目暴露工具、31 类事件 |
| 回调 | 匿名缺两签名头时，空请求体及空 JSON 均返回 403，提示“供应商回调校验失败”，回调去重表行数不变，日志仅记录业务警告，未产生错误堆栈。普通媒体读取缺 Range 返回 400 |
| 前端类型与静态检查 | `tsc --noEmit` 通过，`eslint . --max-warnings=0` 零错误、零警告 |
| 前端单测 | 脚本套件 477 项，其他目录独立执行 59 项，均无失败、跳过。部分目录测试也由脚本套件载入，不累加为去重数 |
| Chromium | 11 个场景通过，含聚合请求、诊断懒加载、风险与自愈、游标重挂载、画框授权、独立音轨、混音波形、OCR 定位修改、原制作页、成员跳转、审计与渠道配置 |
| Next.js | 生产构建通过。提示父目录有额外锁文件，未改动其他工作树或父目录 |
| OpenAPI | 移除控制器不存在的 `POST /projects/{projectId}/editor-jobs/suggestions`。将路径变量名归一后，文档的 33 个路径、35 项操作按方法和路径逐项核查，0 项无匹配。未扩大既有文档范围 |

后端使用 JDK 21、`bash mvnw`、本地 FFmpeg / FFprobe、MySQL、Redis 和 MinIO 容器，开启两项媒体测试开关。浏览器运行本地生产构建，拦截 API 使用固定场景数据，实际解码本机生成的音视频并操作页面。后端另用本地 HTTP 接收端验证签名、卡片与重投。未部署、未推仓、未创建 PR，未发起外部付费生成。

## 前端清理核证

使用 TypeScript 解析模块引用、重新导出和动态导入，逐轮删除无入边文件后复扫，并核对路由、符号、脚本、单测中的路径与字符串引用。以下路径均相对 `ai-fusion-video-web/`。仅删除 15 个不可达模块和 `lib/api/supervision.ts` 的 `updateAestheticRule`。其余看似未调用的方法存在测试契约，例如 `transitionTarget`。保留测试直接读取的模块、`components/ui/` 和制作路由。

- `app/(dashboard)/projects/[id]/assets/_components/asset-appearance-dialog.tsx`
- `app/(dashboard)/settings/ai-models/_components/api-config-search.tsx`
- `components/canvas/workspace/animated-panel-body.tsx`
- `components/dashboard/agent-pipeline/index.tsx`
- `components/dashboard/agent-pipeline/timeline.tsx`
- `components/dashboard/agent-pipeline/use-agent-pipeline.ts`
- `components/dashboard/asset-detail-sheet.tsx`
- `components/dashboard/asset-detail/asset-create-panel.tsx`
- `components/dashboard/asset-detail/asset-detail-panel.tsx`
- `components/dashboard/asset-detail/asset-item-create-panel.tsx`
- `components/dashboard/asset-detail/asset-item-edit-panel.tsx`
- `components/dashboard/asset-detail/cover-selector-dialog.tsx`
- `components/dashboard/asset-detail/image-lightbox.tsx`
- `components/media/media-reference-actions.tsx`
- `lib/api/team.ts`

## 前端行数复核

对照 `e1efcb9f`，按新增、修改与重命名后的路径计数。共 40 个文件，最大 623 行。

| 相对路径 | 行数 |
| --- | ---: |
| `app/(dashboard)/projects/[id]/members/page.tsx` | 6 |
| `app/(dashboard)/projects/[id]/studio/production/_components/caption-history.tsx` | 48 |
| `app/(dashboard)/projects/[id]/studio/production/_components/production-workspace.tsx` | 193 |
| `app/(dashboard)/projects/[id]/studio/production/_components/take-inbox.tsx` | 251 |
| `app/(dashboard)/projects/[id]/studio/production/page.tsx` | 29 |
| `app/(dashboard)/projects/[id]/supervision/_components/AttentionTriageCanvasRedlinePanel.tsx` | 425 |
| `app/(dashboard)/projects/[id]/supervision/_components/ExecutiveDirectiveCockpitPanel.tsx` | 366 |
| `app/(dashboard)/projects/[id]/supervision/_components/ShowrunnerTriModeShell.tsx` | 204 |
| `app/(dashboard)/projects/[id]/supervision/_components/charge-reconciliation-panel.tsx` | 297 |
| `app/(dashboard)/projects/[id]/supervision/_components/decision-evidence.tsx` | 64 |
| `app/(dashboard)/projects/[id]/supervision/_components/director-panels.tsx` | 176 |
| `app/(dashboard)/projects/[id]/supervision/_components/director-review.tsx` | 41 |
| `app/(dashboard)/projects/[id]/supervision/_components/impact-trial.tsx` | 193 |
| `app/(dashboard)/projects/[id]/supervision/_components/screening-drawer.tsx` | 62 |
| `app/(dashboard)/projects/[id]/supervision/_components/snapshot-signoff.tsx` | 67 |
| `app/(dashboard)/projects/[id]/supervision/_components/synchronized-trial.tsx` | 126 |
| `app/(dashboard)/projects/[id]/supervision/_components/use-supervision-event-stream.ts` | 68 |
| `app/(dashboard)/projects/[id]/supervision/page.tsx` | 393 |
| `app/(dashboard)/supervision/fleet/[projectId]/external-approvals/_components/forms.tsx` | 113 |
| `app/(dashboard)/supervision/fleet/[projectId]/external-approvals/page.tsx` | 38 |
| `app/(dashboard)/supervision/fleet/_components/global-limit.tsx` | 31 |
| `app/(dashboard)/supervision/fleet/_components/risk-queue.tsx` | 40 |
| `app/(dashboard)/supervision/fleet/page.tsx` | 68 |
| `components/dashboard/app-header.tsx` | 370 |
| `components/dashboard/sidebar-nav.tsx` | 232 |
| `lib/api/supervision-charges.ts` | 42 |
| `lib/api/supervision-director.ts` | 214 |
| `lib/api/supervision-fleet.ts` | 50 |
| `lib/api/supervision-phase2b.ts` | 623 |
| `lib/api/supervision-phase4b.ts` | 504 |
| `lib/api/supervision.ts` | 501 |
| `lib/supervision-charges.ts` | 57 |
| `lib/supervision-director.ts` | 129 |
| `scripts/supervision-charges.test.ts` | 38 |
| `scripts/supervision-director.browser.mjs` | 533 |
| `scripts/supervision-director.test.ts` | 99 |
| `scripts/supervision-phase4-unified.test.ts` | 240 |
| `scripts/supervision-phase4b.test.ts` | 127 |
| `scripts/supervision-phase5-unified.test.ts` | 70 |
| `scripts/supervision-wave73b.test.mjs` | 114 |
