# Phase 5A 交付摘要

本地分支 `fusion-phase5a` 以 `9adaba4b` 为基线。未推送、开 PR 或部署。数据库迁移 `V1.1.4.4.15` 新增 5 张表，监督表合计 75 张。工具注册表共有 191 个唯一工具，其中监督工具 119 个。事件类型 25 个。监督导航共 8 组、24 个面板。

## 交付范围

| 新表 | 业务契约 |
| --- | --- |
| `afv_episode_script_ir` | 项目内每个分镜分集一份当前剧本，按版本核验审批 |
| `afv_episode_script_block` | 保留场次、口播、动作、资产和悬念兑现信息，按块标出不可拍原因 |
| `afv_action_sequence_strip` | 按项目和序列编码保存镜头顺序、八维提示词槽位、动势门禁和最新成片 |
| `afv_run_delta_review_packet` | 按运行、工序和轮次记录初稿摘要、字段增量、阻塞项和实测回执 |
| `afv_provider_gateway_health_audit` | 原稿字节摘要、转写副本、路由授权依据与滑窗结果 |

REST 前缀为 `/api/projects/{projectId}/supervision/phase5a`。前端使用相同的请求字段。MCP 标识符按项目工具约定传十进制字符串，写工具必须携带 `requestId`。

| REST | Fusion MCP |
| --- | --- |
| POST `/script-ir/compile-and-gate` | `fusion_script_ir_compile_and_gate` |
| POST `/script-ir/lock-and-derive` | `fusion_script_ir_lock_and_derive` |
| GET `/script-ir/{episodeId}` | 前端读取已保存分块与资产草案 |
| POST `/action-sequence/upsert-and-gate` | `fusion_action_sequence_upsert_and_gate` |
| POST `/action-hitstop/render` | `fusion_action_hitstop_render` |
| POST `/run/delta-review/compile` | `fusion_run_delta_review_compile` |
| POST `/provider-gateway/execute-or-record` | `fusion_provider_gateway_execute_or_record` |
| GET `/overview` | `fusion_phase5a_overview_get`，只读，不进入幂等账本 |

锁稿由项目管理权限或分集一次性授权批准。同一事务内更新治理状态、派生节拍并将资产提取草案写入 `SCRIPT_IR_LOCKED_AND_DERIVED`。非管理员通过 MCP 修改锁稿也须另有单次授权。锁稿内容被修订后重新校验。

动作链校验 3 至 10 个同集连续镜头，按圆周最短角度检查反向动作。以原镜头托管视频合成，首尾帧保持原样。合成前预检，合成后重新核对镜头、租约、序列和图层。变速或编排变化显式清除旧成片关联，仅改标题保留成片。

评审在已有生产运行行锁内绑定会话，初稿逐目标建立 SHA-256，修订时从初稿与前序字段变化恢复快照。待评审包可在同一轮填入结论。第五次退回或通道重试耗尽进入原决策台。网关的跨模型授权仅接受本项目该镜头的 S/A/B 路由链。切换与转写发布 `PROVIDER_GATEWAY_FAILOVER_OR_SANITIZED`。复用已有生成队列时须提供 `retryModelId` 和与实际配置匹配的 `api:<编号>`，未提供编号则仅审计。

## 验证

- 后端全量 1618/1618，失败、错误和跳过均为 0。迁移命名 3/3，Phase 5A 服务 5/5，Phase 5A MCP 2/2，Phase 4 注册一致性 1/1。
- Testcontainers 使用 MySQL 8.4.6、Redis 7.4.5 和本机 FFmpeg/FFprobe 6。Phase 5A 集成 5/5，Phase 4 联合集成 2/2。Flyway validate 通过。真实变速视频带音轨，四线程同时写入成功，跨项目、租约、一次性令牌重用和未授权模型被拦截。12 个已通过目标中修改 1 项的样本降噪比例达到 75% 以上。
- 前端 TypeScript 零错误，10 个变更文件 ESLint 零警告，全仓 ESLint 零错误。Node 测试 446/446，Next 构建生成 23/23 个静态页面。Chrome 检查 1440 与 390 像素宽度下的两种主题，48 个焦点位置无裁切，使用真实服务验证剧本提交。
- 外部付费模型未调用。合流时仍需更新技能文档和工序工作台工具映射，详见同目录维护边界。
