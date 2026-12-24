# Wave 2.6 对象存储与事件订阅密钥加固

分支 `eric/wave26-storage-event-secret-hardening`，基线 `db03a136fb79f046cdc7dfab63bfda07210947b4`。提交前后均核对零 Flyway SQL 变更，`common/security/` 未改动，业务包导入为 0。

## 物理存储与接口

| 检查项 | 结果 |
| --- | --- |
| 对象存储 | `B1.1.0.0.8__baseline_1.0.0.sql:656-657` 两列均为可空 VARCHAR(256)。158 字节明文得到 256 字符密文，159 字节返回 HTTP 400。 |
| 事件订阅 | `V1.1.4.4.10__phase2b_tournament_repair_runtime_recipe.sql:180` 为非空 VARCHAR(255)。155 字节明文得到 252 字符密文，156 字节返回 HTTP 400。 |
| 写入与滚动 | 真实 MySQL 由 MyBatis-Plus 直接读回原列。两个写开关都覆盖多字节、混合大小写、前导控制字符、空格和伪造前缀。启用时三列为 `enc:v1:`，关闭时写入原文，混部编辑保留既有密文。历史明文可以读取，启用写加密后首次保存迁移。 |
| 只写编辑 | 省略、空白和掩码保留原值。新值与清空冲突返回 400。单列清空和切回本地使用 SQL NULL。新建订阅缺密钥、空白或掩码均拒绝，轮换保留有效密钥的原始空格。 |
| 响应与审计 | 存储详情、列表、概览与订阅创建、更新、列表、MCP 回执仅含掩码及状态。存储创建和更新仍只返回编号和成功状态。测试连接不回显 SDK 错误，投递审计不保存回调响应体。 |
| 运行与缓存 | 存储配置行退出 Redis 缓存，保留写后清理。锁内校验结构，事务外解析 DNS 和加解密。客户端按有效配置和凭据摘要区分，提交后失效。素材审查入口直接拒绝外层事务，避免空同步作用域阻塞对象存储解密。真实 MinIO 探测覆盖历史明文、密文、临时错误密钥和恢复。TOS SDK 覆盖密文上传、读取、删除和预签名。 |
| 出站 | 存储端点在保存及运行时执行 `OutboundPolicy`。真实 DNS 确认 `tos-cn-shanghai.volces.com` 的 10 个地址获准。Webhook 及公开读探测通过 `OutboundHttp` 校验并固定地址，禁用自动跳转。实测私网、元数据拒绝，本地白名单和 HMAC 投递成功，302 未访问目标。两处 SDK 残余风险见同目录维护边界。 |

## 验证结果

| 分组 | 通过 | 失败 | 错误 | 跳过 |
| --- | ---: | ---: | ---: | ---: |
| 后端全量单测 | 1651 | 0 | 0 | 0 |
| 密钥、出站与订阅集成 | 8 | 0 | 0 | 0 |
| 媒体集成 | 129 | 0 | 0 | 0 |
| 生成集成 | 31 | 0 | 0 | 0 |
| 画布复制集成 | 16 | 0 | 0 | 0 |
| 画布执行集成 | 55 | 0 | 0 | 0 |
| 画布智能体集成 | 72 | 0 | 0 | 0 |
| 前端单测 | 19 | 0 | 0 | 0 |

后端集成共 311 项。前端 7 个文件通过严格 ESLint 检查，TypeScript 和 Next.js 生产构建均通过。

安全集成测试 `StorageEventSecurityIT` 和 `StorageEventRollingIT` 使用独立 MySQL 8.4.6、Redis 7.4.5、MinIO、本地 HTTP 接收器及真实加解密，未模拟数据库、SDK 或密钥服务。其余回归沿用仓库已有测试设施。浏览器检查详见同目录进度记录。

## 复验命令

在 `ai-fusion-video/` 下使用 JDK 21、FFmpeg 与 FFprobe。测试机使用 Temurin 21.0.13.1 和 FFmpeg 6.0.1，首次编译时先运行 `bash mvnw test-compile`。分组结果按测试类去重。所有服务均为隔离测试实例。

```sh
export VIDEO_COMPOSE_FFPROBE_PATH="$(command -v ffprobe)"
export VIDEO_COMPOSE_FFMPEG_PATH="$(command -v ffmpeg)"
image=minio/minio:RELEASE.2023-03-20T20-16-18Z
RETAKE_FFMPEG_TEST=true bash mvnw -Dmaven.compiler.useIncrementalCompilation=false -Dtest.ffmpeg=true -Dtest.minio.image="$image" test
RETAKE_FFMPEG_TEST=true bash mvnw -Djava.awt.headless=true -Dmaven.compiler.useIncrementalCompilation=false -Dtest.ffmpeg=true -Dtest.minio.image="$image" -Dtest='StorageEventSecurityIT,StorageEventRollingIT,ConfigSecurityIT,ConfigRollingIT,SupervisionPhase2UnifiedSynergyIT,SupervisionPhase2bCapabilitiesIT' test
for suite in CanvasProjectForkIT CanvasRunWiringIT CanvasAgentWiringIT
do
  RETAKE_FFMPEG_TEST=true bash mvnw -Djava.awt.headless=true -Dmaven.compiler.useIncrementalCompilation=false -Dtest.ffmpeg=true -Dtest.minio.image="$image" -Dtest="$suite" test
done
RETAKE_FFMPEG_TEST=true bash mvnw -Dmaven.compiler.useIncrementalCompilation=false -Dtest.ffmpeg=true -Dtest.minio.image="$image" -Dtest='GenerationExecutionWiringIT' test
bash mvnw -Dtest.minio.image="$image" -Dtest='BuiltInLocalStorageIT,MediaResourceIT,MediaLifecycleIT,MediaBackupRestoreIT,AssetMediaMigrationIT,MediaBusinessBindingIT,MediaImportBatchIT,MediaJobIT,MediaSourceImportIT,MediaPreviewIT,MediaReferenceScaleIT,AgentMediaInputIT,GenerationMediaIT,MediaDeletionIT,MediaRetentionReferenceIT' test
```

前端在 `ai-fusion-video-web/` 下运行。

```sh
pnpm install --frozen-lockfile --prefer-offline
node --experimental-strip-types --test scripts/settings-form.test.mjs scripts/supervision-phase2b.test.ts
git diff --name-only -z db03a136 --relative -- '*.ts' '*.tsx' '*.mjs' | xargs -0 pnpm exec eslint --max-warnings=0
pnpm exec tsc --noEmit
pnpm exec next build
```

根目录核对变更清单与边界。下列计数均为 0。

```sh
git diff --name-status db03a136fb79f046cdc7dfab63bfda07210947b4 | grep -c '/db/migration/.*\.sql$'
rg '^import com\.stonewu\.fusion\.' ai-fusion-video/src/main/java/com/stonewu/fusion/common/security | wc -l
```

两项画布测试初轮分别出现撤权状态不一致与数据库死锁，单独重跑完整测试类均通过。未修改对应业务逻辑。详细情况见同目录进度记录。

## 变更文件

共 50 个文件。Java 路径中的 `main/`、`test/` 分别从 `ai-fusion-video/src/main/java/com/stonewu/fusion/` 与 `ai-fusion-video/src/test/java/com/stonewu/fusion/` 起算。

- `ai-fusion-video-web/app/(dashboard)/projects/[id]/supervision/_components/`　`AgentRuntimeEventBusPanel.tsx`
- `ai-fusion-video-web/app/(dashboard)/settings/storage/_components/`　`storage-config-dialog.tsx`、`storage-form-options.ts`
- `ai-fusion-video-web/lib/api/`　`storage.ts`、`supervision-phase2b.ts`
- `ai-fusion-video-web/lib/settings/`　`form-validation.ts`
- `ai-fusion-video-web/scripts/`　`settings-form.test.mjs`
- `main/controller/storage/`　`StorageConfigController.java`
- `main/controller/storage/vo/`　`StorageConfigRespVO.java`、`StorageConfigSaveReqVO.java`
- `main/convert/storage/`　`StorageConfigConvert.java`
- `main/entity/storage/`　`StorageConfig.java`
- `main/entity/supervision/phase2b/`　`EventSubscriptionEntity.java`
- `main/service/generation/review/`　`GenerationReviewExecution.java`
- `main/service/mcp/`　`McpProjectPhase2bSchemas.java`
- `main/service/media/`　`ManagedStorageConfiguration.java`
- `main/service/storage/`　`ObjectStorageClients.java`、`ObjectStorageConfigResolver.java`、`ResolvedObjectStorageConfig.java`、`S3ClientFactory.java`、`StorageConfigService.java`、`StorageConnectionTestService.java`、`StorageProviderRegistry.java`、`StorageTypes.java`
- `main/service/supervision/phase2b/`　`ReactiveEventOutboxService.java`、`WebhookUrlValidator.java`
- `main/service/system/`　`ConfigSecrets.java`
- `test/convert/storage/`　`StorageConfigConvertTests.java`
- `test/integration/`　`CanvasAgentWiringIT.java`、`CanvasProjectForkIT.java`、`CanvasRunWiringIT.java`、`GenerationExecutionWiringIT.java`、`MediaResourceTestContext.java`、`StorageEventSecurityIT.java`、`SupervisionPhase2bCapabilitiesIT.java`
- `test/service/generation/`　`LocalReferenceImageTestConfiguration.java`
- `test/service/media/`　`MediaCopyLinksTests.java`、`ObjectStorageReadChannelTests.java`
- `test/service/storage/`　`ObjectStorageConfigResolverTests.java`、`PrivateMediaDeliveryBucketTests.java`、`StorageConfigServiceTests.java`、`StorageConnectionTestServiceTests.java`、`TestStorageResolver.java`、`TosObjectStorageTests.java`
- `test/service/storage/strategy/`　`ObjectStorageStrategyTests.java`
- `test/service/supervision/phase2b/`　`Phase2bSupervisionServicesTests.java`
- `dev-docs/3-completed/20261225-Wave26存储与事件订阅密钥加固/`　`completion-summary.md`、`development-plan.md`、`progress-tracking.md`、`technical-debt.md`
