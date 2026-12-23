# 三色审片、画框处方与工作室正史交接

基于 `9adaba4b` 开发。新增 4 张表、7 个 MCP 工具、2 个事件和 2 个导航面板。当前工作树共 191 个唯一工具，其中监督工具 119 个，Outbox 事件 25 类，导航 8 组 24 面板。

## 调用入口

REST 前缀为 `/api/projects/{projectId}/supervision/phase5b`。MCP 写操作沿用项目凭证、字符串编号与 `requestId` 幂等协议。克隆和续季交接由目标项目发起。

| REST | Fusion MCP | 主要输入和效果 |
| --- | --- | --- |
| GET `/overview` | `fusion_phase5b_overview_get` | 可选 `episodeId`。只读返回分集、审片单、金库与来源记录，不初始化治理行或幂等回执。 |
| POST `/attention-triage/build` | `fusion_attention_triage_build` | 指定 `episodeId`，返回带版本号的三色审片单、媒体与红灯预览。 |
| POST `/attention-triage/decide` | `fusion_attention_triage_decide` | 指定 `episodeId`、`revision`、`decision`，红灯还需 `previewId`。REST 只接受管理员本人确认的 `humanAction=true`，项目 MCP 不能代签。 |
| POST `/canvas-redline/to-prescription` | `fusion_canvas_redline_to_prescription` | `episodeId`、`previewId`、`frameTimeMs`、归一化 `box=[x,y,w,h]` 与 `defect`。返回第二轮批注及 Phase 4A 计划或动效层编号。 |
| POST `/studio-ip-vault/promote` | `fusion_studio_ip_vault_promote` | `assetCategory`、`sourceAssetId`、`vaultCode`、`title` 和可选 `genreTags`。源编号是矩阵、声学配置、动效层或配方记录编号。 |
| POST `/studio-ip-vault/fork` | `fusion_studio_ip_vault_fork` | 指定 `vaultItemId` 和目标角色、场次或镜头的 `targetId`。含表演谱的角色另传 `voiceShotId`。 |
| POST `/season-canon/handover` | `fusion_season_canon_handover` | `sourceProjectId`、`sourceFinalEpisodeId`、`targetEntryEpisodeId`。额外的镜头等对应关系通过 `targetBindings` 提供。 |

## 数据与行为

- `afv_episode_attention_triage` 和 `afv_red_shot_zero_cost_preview` 记录审片证据与预修。当前媒体预检和连续性通过、连续性分数至少 90、定妆完备度至少 80、参考图及相关对白核验通过时可绿签。连续性低于 70 或已有失败结论进入红区，待核验和完整 S 级主戏进入黄区。主戏单独超过 90 秒时返回冲突，不截短主戏。
- 红灯使用可用的问题帧、黑屏或发声区间。缺少局部定位时按整镜呈现，保留前段的 L1.5 计划需在首帧后选定切点。画框写入既有帧批注并沿用 `REPAIR_PRESCRIPTION_ISSUED`。拍板发布 `ATTENTION_TRIAGE_DECIDED`。授权只建立或确认计划，实际生成仍需另行执行。
- `afv_studio_ip_vault_item` 存定稿快照，`afv_studio_canon_lineage` 存克隆及续季交接清单。通过 `ownerType=1` 与数据库 `ownerId` 校验个人项目，并分别验证来源读取、目标编辑权限。源媒体复制与直方图提取在事务外完成。治理行按键单独预建，再按项目、目标类型和目标编号升序加锁。
- 同一业务事务写入目标角色变体、场景规则、终集锁定 EXIT 对应的首集 ENTRY、已有初代金标直方图及启用的避坑记录，重算重映射后的状态指纹，并写入交接清单与 `SEASON_CANON_HANDOVER_COMPLETED`。目标已有状态或配置冲突时回滚。

## 验证

- 后端全量启用真实 FFmpeg 回归，1,616 项中通过 1,615，失败 1，错误和跳过均为 0。唯一失败是独立分支暂缺 Phase 5A 独占的迁移序号 15，命名套件其余两项通过。Phase 5B 服务 3/3、MCP 2/2，Phase 4 统一工具 1/1。
- MySQL 8.4.6 与 Redis 7.4.5 容器实测，迁移至 `1.1.4.4.16`，Flyway validate 通过。Phase 5B 6/6、Phase 4 协同 2/2，无失败、错误或跳过。覆盖真实媒体、零扣费、批签与授权、画框、越权、四类克隆、幂等重放、正史继承及故障回滚。曾复现批量冷初始化的死锁，改为单键独立事务后，双向四线程克隆又在三个新环境分别通过。
- 前端 TypeScript 零错误，11 个变更文件 ESLint 零警告，全仓 ESLint 零错误。Node 443/443，无跳过。Next.js 生产构建成功，23 个静态页面生成完成。
- Chrome 使用独立后端和真实短时会话，验证原片、预修、接缝精华带取票播放、画框提交、授权取消、工程检查器、金库克隆和交接核对。1440px、390px 下明暗主题均检查了表单首尾及中间输入的焦点、错误与禁用状态。
