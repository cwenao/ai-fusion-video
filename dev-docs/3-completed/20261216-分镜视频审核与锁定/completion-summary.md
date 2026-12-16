# 分镜视频审核与锁定交付

## 使用方式

在分镜表格或卡片中点击视频的审核状态，即可预览、切换待审核、审核中、审核通过，独立锁定或解锁并查看操作记录。新片与历史视频默认待审核、未锁定。替换、删除或恢复视频会清除原审核结论。无视频的镜头不能审核和锁定。

- 网页批量生成跳过锁定镜头，可以单独编辑提示词。整集合成遇到锁定镜头会中止，避免漏剪。已锁定的视频仍可查看，已有任务可取消。
- 项目 MCP 的 `fusion_storyboard_video_get` 和 `fusion_storyboard_video_batch_get` 返回版本、`videoReviewStatus` 和 `videoLocked`。通过 `fusion_storyboard_update` 或 `fusion_storyboard_batch_update` 按版本更新 `shot`。仅写凭证可修改，解锁与替换分开提交。
- `fusion_storyboard_video_history` 和内置工具 `get_storyboard_item` 提供当前状态及最近 30 条变更，包含版本号、操作人、来源、时间、审核和锁定前后值以及是否换片。网页通过 `GET /api/storyboard/item/{id}/video-history` 按项目权限读取记录。

## 关键实现

- 迁移 `V1.1.4.4.2__storyboard_video_review.sql` 在镜头表增加状态和锁定字段及取值约束。状态值为 `PENDING`、`IN_REVIEW`、`APPROVED`。镜头版本、状态和资源修订记录在同一事务内提交，历史恢复不能把旧片的审批结论转移到新片。
- 写入、补拍、试剪及采用、分集合成、画布合成与混音检查锁定。冲突返回 `VIDEO_LOCKED`，用户需明确解锁。重复提交原请求不会重复记账。
- 项目视频任务收尾时核对当前运行及其执行器已提交的视频回填。模型因缺少资源停止或批量任务仅部分交付时，持久化 `FAILED` 并发送 `ERROR`，错误码为 `VIDEO_GENERATION_INCOMPLETE`。保留已交付的成片，提示缺失镜头。只生成提示词和 MCP 明确跳过已有成片的请求不要求生成新视频。

## 验证与遗留

- MySQL 8.4.7 隔离库完成旧版升级、空库迁移及 Flyway validate。命名测试通过，历史数据默认值正确。
- 后端专题回归 162 项通过。使用本机 MySQL、Redis、FFmpeg 运行 10 个集成场景，覆盖真实变更日志、越权与重放、空镜头、排队后锁定、合成与补拍、当前运行回填及终态事件。未调用外部视频生成服务。
- 前端生产构建、TypeScript、变更文件 ESLint、74 项脚本用例和 8 项浏览器用例通过。用本地视频验证播放、操作记录失败重试、保存冲突、明暗主题和 1440、375、320 像素宽度下的键盘焦点与滚动。
- 本机无 Docker，3 个 Testcontainers 测试类使用本地隔离服务复跑，13 项通过。扩展回归中的流式取消用例复跑通过，配乐混音在 FFmpeg 9 出现时间戳异常和超时，在 FFmpeg 4.4 通过。画布审批文案用例缺少 4 个 ComfyUI 参数标签，已在原提交 `84edbeb` 复现，未修改无关功能。
