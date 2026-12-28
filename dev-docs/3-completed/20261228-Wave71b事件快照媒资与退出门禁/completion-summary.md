# Wave 7.1b 交付说明

## 事件与协作

- 唯一迁移为 `V1.1.4.4.25__wave71b_outbox_snapshots_handover_media.sql`。新增 `afv_generation_snapshot_projection`、`afv_agent_handover`、`afv_mcp_media_transfer`、`afv_mcp_media_chunk`。排产节点新增 role_queue、lease_epoch、heartbeat_at 三个可空列。
- `DispatchQueue.finish` 只发布派发受理。生成受理与回调由 `GenerationOutbox`、`GenerationAttemptRepository`、`GenerationJobLifecycle` 和 `AudioTaskRepository` 推进，`GenerationSnapshots` 在原事务内写入项目终态与产物映射。唯一键包含项目、来源、任务、阶段和修订。项目回填由 `ProjectMediaCompletion` 单独记录 WRITEBACK。质检由 `VlmContinuityCriticService` 发布独立结论。
- `ReactiveEventOutboxService` 按提交唤醒订阅者，等待期间不持数据库连接。SSE 支持 Last-Event-ID，MCP 支持 afterCursor、waitMs。位点过期时，`ProjectReadModel` 返回可重复读水位、状态与产物。确认交付时可用 runs/snapshots 复查。
- `fusion_work_claim` 支持排产角色筛选和心跳。`fusion_work_handover` 按原提交权、工作台工序与目标、批次、接收主体和时限授权。委派只用于查单，原签收与生成控制权限不变。`fusion_work_submit` 共用原业务意图账本，`fusion_work_subscribe` 复用项目游标。

## 媒资验收

通过 `fusion_media_transfer` 上传及 `fusion_media_get` 读取摘要，按只读资源模板取回分块。HTTP 原有端点另组验证。JDK HttpClient 和 OkHttp 各在三个全新项目中完成真实 JSON-RPC 调用。每轮使用独立全域写凭证，从空项目开始，经两次独立管理员回签、真实生成队列、受理与媒体终态、回填、质检、FFmpeg 混音合成，最终读取 4 块。六轮 SHA-256 均为 `450b1cebbc2d61d9ab6638423dde8a2a4b1c9713f69350bd162224c947a1ad09`，每份 663,588 字节，FFprobe 解码 H.264 与 AAC 均有非零帧，时长 4.000 秒。

隔离环境仅准备认证身份、模型渠道和对象存储。模型编排、视频响应、视觉评分及账单由本地回环模拟。音频为测试正弦信号，画面为 FFmpeg 测试源，同源可重复输出。没有访问付费生成服务。独立故障组验证正常与迟到账单、重复投递、过期游标、租约和审批边界。具体观测和分面预算见同目录实测记录。

## 上线前真账验收清单

- 获得指定供应商和预算的实测授权，核准通道域名、出站策略、计价单位、额度、币种和允许误差。
- 小额提交一单，关联业务意图、原始提交键、预占、供应商受理号、真实产物、终态账单号及管理员核销凭据，核对余额、账本与供应商结算单。
- 受理后断线先查原单，未确认时冻结同一目标。复核迟到实扣、超额停机和解除隔离，确认回调重放、退款及撤单不重复计费。
- 复核跨凭证、过期授权、旧租约、签收权限和完整审计。核销证据脱敏保存，不写入项目凭证或密钥。
