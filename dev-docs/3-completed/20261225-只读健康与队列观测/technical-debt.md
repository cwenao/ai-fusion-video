# 查询成本与维护边界

本次无 DDL、无迁移、无兼容降级路径。下表以现有 DDL 和查询形状评估，未读取生产执行计划或基数，不能承诺优化器一定选择某一索引。

| 查询 | 现有索引和主要代价 | 后续评估建议 |
|---|---|---|
| 媒体分组 | `idx_media_job_kind_schedule(kind,status,next_run_at,lease_until)` 的前两列匹配分组。`idx_media_job_schedule` 以 status 开头。两者均缺 deadline 和错误文本，统计非空文本必须检查行。 | 在隔离大样本估算扫描和临时表成本。若错误文本代价主导，可另行评估维护非空标记及按 kind、status 的覆盖索引。 |
| 远端分组 | `idx_remote_generation_due(state,next_poll_at,lease_until)` 可按 state 分组，缺 permit、deadline、连续错误。model、actor、project 开头的许可索引不覆盖全局计数。 | 可评估 `(state,permit_held,deadline_at,lease_until,consecutive_errors)` 的覆盖收益与频繁续租的写放大。 |
| 受理分组 | `idx_generation_project_state(project_id,state)` 缺少项目等值条件，且不含 updated_at，actor、canvas 索引均不能替代。 | 评估 `(state,updated_at)` 窄索引。 |
| 发件箱分组 | `idx_async_outbox_due(state,next_attempt_at,id)` 可服务分组和到期判断，缺 attempts。 | 评估 `(state,next_attempt_at,attempts)`，避免与投递调度产生冗余索引。 |
| 最近错误 | 媒体和远端均无错误标记加 updated_at 索引。发件箱还需反推发生时间。三支非空过滤与排序可能扫描全表并 filesort，分支各限 20，合并最多 60 再取 20。 | 可评估错误标记、更新时间和 id 的组合，发件箱可评估专门的失败时间。不要索引错误全文。 |

精确总量使四项聚合必须遍历所有记录。限流按实例和独立服务凭证共享一个固定时间窗口，空间为常数，不能替代大表压测。建议每 30–60 秒采样，监测查询延迟、池等待和 429/503，按实际规模调整。只读事务总超时与每条 MyBatis 语句上限均为 5 秒，MySQL 驱动取剩余预算。DB、Redis 健康探测在事务外，连接池获取和网络探测仍受各自超时设置控制。

错误列表为当前行快照，成功清错后历史错误可消失。改变投递退避算法或状态机时需同步统计与回归。网关和应用分别判断直接对端，额外反向代理应在最外层限制真实来源，禁止向公网透传两条观测路径。当前实现不解析用户转发头。
