# Wave 7.2a 验收结论

基线 9f5a35642726492baed9d9e210923500e4f9b24d，受测实现 133af706080ebe86dd168b2ed66ad4ea0168ec91。验收后仅补充本文。未推送、未建 PR、未部署，未调用付费生成服务。

## 范围与数据契约

- 复检表 afv_multimodal_recheck_history 使用自增主键和非唯一复合索引。静态图、无声段留下不适用原因。有对白时核对当前媒资、非空表演轨和逐句证据。盲标按项目、素材族、评测版本隔离。
- 镜头编译通过 afv_physical_taboo 和现有参考包、声线、纠偏规则生成实发依据。afv_shot_execution_compile 记录约束、请求摘要及分项摘要。供应商切换保留已审定的编译依据。
- afv_delivery_snapshot 和 afv_delivery_signoff 将送审内容与总导演签名绑定。母带取冻结输入，合成与导出在领取、发布时复验。旧输入不得覆盖正式结果，迟到结果保留至 afv_orphan_artifact。
- V1.1.4.4.26 只增五张表及十三个可空列。afv_vlm_critic_report 增 eval_version、asset_family_key，afv_blind_label_sample 再含 holdout，afv_blind_label_calibration 增 eval_version、held_samples、held_positives、held_fp、held_fn，afv_orphan_artifact 增 delivery_snapshot_id，afv_prod_entry 增 delivery_snapshot_id、snapshot_digest。历史迁移无变更。
- 7.2b 扩展点包括 L1ComplianceCheck、production_profile、compliance_rule_pack_sha、publish_page_context_json 和必签角色列表。详见同目录接口及维护边界说明。

## 受测结果

使用 JDK 21、bash mvnw、FFmpeg 和 FFprobe 静态程序、Testcontainers MySQL 8.4.6、Redis 7.4.5 及本地 MinIO 镜像 afv-wave71a-minio:test。启用 test.ffmpeg 与 RETAKE_FFMPEG_TEST，使用 5 个 Surefire 进程并限制各进程的 Spring 测试上下文缓存为 1。提交后单轮执行全部 Test、Tests、IT，耗时 14 分 41 秒。逐份核对 XML 和 testcase 数量。

| 类别 | XML | 总计 | 通过 | 失败 | 错误 | 跳过 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 单测 | 318 | 1754 | 1754 | 0 | 0 | 0 |
| 集成 | 91 | 862 | 862 | 0 | 0 | 0 |
| 总计 | 409 | 2616 | 2616 | 0 | 0 | 0 |

- 新增单测五项验证精确二项上界、留出覆盖、通道拒绝、模态计划、真实烧录帧及无识别能力。另用隔离的 Tesseract 英文模型读取真实 MP4 帧，文本 CLEAR，置信度 96.56%。
- 新增集成六项覆盖独立历史与最新投影、模型换版与跨项目隔离、96 秒分窗及参考素材回环、禁忌逐项验真、逐句音频与口型复检、无声对白阻断、签后改词与换声线、代次漂移、FFmpeg 编码期间切换片源后的孤儿隔离和正常交付。旧版双客户端实测继续完成送审、签署、母带与下载。
- Flyway.validate、FlywayMigrationNamingTests、McpSkillRegistrySyncTest、McpFacetedProfileAndTokenBudgetTest、NoSyncSleepInProductionDispatchTests 全部通过。生产源码 Thread.sleep 为零，新增生产代码未检出硬编码凭据。注册表 211 项，未扩张工具面。

## 分面预算

以下数值向上取整，入口上限 4000，七工序上限 12000。

| 分面 | 工具 | 字符 ÷ 3.5 | 字符 ÷ 4 | UTF-8 字节 ÷ 3.5 |
| --- | ---: | ---: | ---: | ---: |
| BOOTSTRAP | 8 | 1973 | 1727 | 2136 |
| ORCHESTRATOR | 8 | 1973 | 1727 | 2136 |
| SCRIPT | 27 | 10948 | 9579 | 11646 |
| ASSET_ANCHOR | 28 | 10497 | 9185 | 11366 |
| SHOT_PLAN | 27 | 10938 | 9571 | 11594 |
| VIDEO_PROMPT | 30 | 9098 | 7961 | 9739 |
| VIDEO_SUBMIT | 25 | 8105 | 7092 | 8719 |
| SURGICAL_REPAIR | 24 | 7804 | 6829 | 8265 |
| MASTER_RELEASE | 25 | 8094 | 7082 | 8615 |
