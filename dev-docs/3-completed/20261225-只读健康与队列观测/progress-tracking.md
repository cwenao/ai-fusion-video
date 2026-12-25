# 数据源与统计口径核验

已完成四表前置核查。以下相对路径以 `ai-fusion-video/src/main/` 为根。J 表示 `java/com/stonewu/fusion/`，M 表示 `resources/mapper/`。DDL 行号均指 `resources/db/migration/V1.1.3.0.3__create_generation_and_media_jobs.sql`。四表均无软删除列，状态是字符串，未声明数据库枚举。下表按应用状态机列出，未识别状态仍计入总数和分组，不计活跃异常。

| 表和实体证据 | 标识与统计列 | 活跃或未终态 | 终态和特殊语义 |
|---|---|---|---|
| `afv_media_job` DDL 19–48，J`entity/media/MediaJobEntity.java:12–108` | `id CHAR(36)` 主键，`kind/status/error_msg` | `QUEUED, WAITING, RUNNING` | `SUCCEEDED, PARTIAL_FAILED, FAILED, CANCELLED, CONFLICT, UNKNOWN_SUBMISSION`。`NEEDS_REVIEW` 属待核实，按通用 MediaJob.terminal 排除出执行超时。专项调度可以恢复核实态或清理未释放许可，不能据此推断任务仍在执行。 |
| `afv_remote_generation_job` DDL 94–130，J`entity/generation/RemoteGenerationJobEntity.java:18–154` | `id CHAR(36)` 主键，`state/phase/permit_held/consecutive_errors/error_code/error_message` | `QUEUED, READY, WAITING, RUNNING, NEEDS_REVIEW`，以及 `permit_held=1` 的 `UNKNOWN_SUBMISSION` | `SUCCEEDED, PARTIAL_FAILED, FAILED, CANCELLED`，以及未持许可的 `UNKNOWN_SUBMISSION` |
| `afv_generation_submission` DDL 61–92，J`entity/generation/GenerationSubmissionEntity.java:20–123` | `id CHAR(36)` 主键，`state` | `QUEUED, RUNNING, CANCEL_REQUESTED, UNKNOWN_SUBMISSION, NEEDS_REVIEW` | `SUCCEEDED, PARTIAL_FAILED, FAILED, CANCELLED`。`V1.1.4.0.1__create_generation_content_reviews.sql:4–5` 只为该表增加审查 JSON。 |
| `afv_async_outbox` DDL 151–166，J`entity/generation/AsyncOutboxEntity.java:12–68` | `id BIGINT AUTO_INCREMENT` 主键，`state/attempts/last_error` | `PENDING` | `DELIVERED`，成功清空错误 |

## 时间和状态来源

全部时间列均为 `DATETIME(6)`。`resources/application.yaml:7,52,60–62` 分别设置 MySQL 会话时区、框架转发头策略和应用时区。Compose 默认 `Asia/Shanghai` 和 `+08:00`。这些队列写入的是无时区的 UTC 墙钟时间。

- 媒体的 `lease_until,next_run_at,deadline_at,created_at,updated_at` 见 M`media/MediaJobMapper.xml:22–46,62–82,124–135,173–192,241–244,264–267,280–289`。即使 DDL 给部分列设置 `CURRENT_TIMESTAMP(6)` 默认值，应用插入显式提供 UTC。J`service/storyboard/VideoComposeService.java:101`、`service/media/importing/MediaImportService.java:83`、`service/media/preview/MediaPreviewService.java:69`、`service/ai/comfyui/test/ComfyUiTestService.java:100`、`service/canvas/run/media/CanvasMediaJobs.java:94` 调用对应插入方法。试剪 J`service/storyboard/retake/RetakeTasks.java:163–180` 经 J`service/media/job/MediaJobRepository.java:144–145` 调用 M`execution/ExecutionCoordinationMapper.xml:4–5` 的 `UTC_TIMESTAMP(6)`。状态证据为 J`service/media/job/MediaJob.java:24–30`、`MediaJobCompletion.java:61–71`、J`service/media/importing/MediaImportJobs.java:137` 和 M`media/MediaJobMapper.xml:51–54,208–213`。
- 远端的 `lease_until,next_poll_at,deadline_at,created_at,updated_at` 见 M`generation/RemoteGenerationJobMapper.xml:5–17,25–44,63–68,84–115`。J`service/generation/job/GenerationSubmissionService.java:412–418` 入队，`GenerationOutbox.java:89–98` 将 QUEUED 转 READY，`RemoteGenerationJob.java:28–38` 判终态，`GenerationJobLifecycle.java:126–155` 收尾。重试、领取、续租均使用 UTC。
- 受理的 `created_at,updated_at` 见 M`generation/GenerationSubmissionMapper.xml:32–40`。J`service/generation/job/GenerationSubmissionService.java:385` 入队，`GenerationJobLifecycle.java:162–185` 按子任务状态聚合。阈值以受理状态上次写入时间计算，不代表远端任务最后心跳。
- 发件箱的 `next_attempt_at,created_at,delivered_at` 见 M`generation/AsyncOutboxMapper.xml:4–6,17–29`，J`service/generation/job/GenerationOutbox.java:43–64,132–134`。失败语句先以旧次数加一计算退避，再递增次数。同一原子写入产生的失败时间为 `next_attempt_at` 减去 `min(60,2^min(attempts,6))` 秒。没有独立错误时间列。

M`ops/QueueMapper.xml` 始终与 `UTC_TIMESTAMP(6)` 严格小于比较，等于边界不计。J`ops/QueueService.java` 用 `LocalDateTime.toInstant(ZoneOffset.UTC)` 输出 ISO-8601，避免套用 JVM 或 MySQL 会话时区。错误时间取媒体及远端的 `updated_at` 或发件箱反推时间。前两者表示带错记录最后更新时间，后续修改可能晚于错误初发。
