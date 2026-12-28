# 接口与交付进度

- 已验证基线提交 9f5a35642726492baed9d9e210923500e4f9b24d 和 Tree c8e9535a340938b1e906dce2c86524121522f2e8。远端未列出正式标签。验收使用独立的新建 MySQL 库。
- 复检历史、精确上界、编译和交付服务已落库。旧测试中将视频用作道具图片、无声素材声明对白和缺失参考图能力的夹具已改为真实可执行输入。保留原有顺序、审批、并发及协议断言。
- MCP 维持 211 项。变更预审及母带工具说明，按单一注册表重建技能文档。管理者使用认证后的 HTTP 接口送审和签署，自动化客户端不持有签署入口。

以下路径相对 /api/supervision/projects/{projectId}。

| 方法 | 路径 | 契约 |
| --- | --- | --- |
| GET | /shots/{shotId}/rechecks | 按编号升序返回独立证据。cursor 为排他下界，limit 为 1 至 100 |
| POST | /delivery/{episodeId}/freeze | 有制作批次时传 runId，返回 deliverySnapshotId 与 snapshotDigest |
| GET | /delivery/{episodeId}/snapshots/{snapshotId} | 管理者核对快照内容和状态 |
| POST | /delivery/{episodeId}/sign | 提交冻结返回的同一对编号和摘要，签署 SHOWRUNNER |

时间线保存时自动冻结，审定绑定原清单所属快照。重新送审创建更高版本。原有分组镜头锁定不能替代整集交付签署。
