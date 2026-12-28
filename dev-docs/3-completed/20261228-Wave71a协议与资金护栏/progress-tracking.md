# 验证进度

- 工作树及远端主分支均与任务基线一致。远端标签查询未返回标签，隔离容器从全新库迁至 `1.1.4.4.23` 并验证后再追加本轮脚本。
- 注册表覆盖 210 个工具。项目可写凭证发现 207 个，全项目可写凭证额外可创建项目。两个管理员命令保留注册并明确拒绝项目凭证。
- 真实 HTTP 验证统一入口与直调均受分面约束，已覆盖角色交集、嵌套拒绝、不同租约持有者、真人签收和同一事务写事件。
- 三入口并发与不同渠道争抢同一目标已使用真实数据库验证。本地沙盒接收提交后断开连接，查单未确认时保留原预占，管理员按迟到实扣核销，超支后拒绝新单。
- 旧用例改用当前授权边界和真实开拍依赖。历史测试遗留的第三方模拟仅用于原测试场景，本轮独立验证通过 HTTP、容器和本地账单沙盒执行。

## 分面实测

每次以 `tools/list` 结果中的 tools 数组连同外层字段计量。降幅以任务给定的 244,885 字符为基准，负数表示新注册表增加的体积。未计网络头、提示词、业务数据与请求文本。

| 范围 | 工具数 | 字符 | UTF-8 字节 | 按 3.5 折算 | 按 4 折算 | 降幅 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| REGISTRY | 210 | 285,270 | 304,318 | 81,506 | 71,318 | -16.49% |
| PROJECT | 207 | 282,529 | 301,441 | 80,723 | 70,633 | -15.37% |
| BOOTSTRAP | 8 | 6,162 | 6,706 | 1,761 | 1,541 | 97.48% |
| ORCHESTRATOR | 8 | 6,162 | 6,706 | 1,761 | 1,541 | 97.48% |
| SCRIPT | 25 | 35,625 | 37,967 | 10,179 | 8,907 | 85.45% |
| ASSET_ANCHOR | 25 | 32,649 | 35,478 | 9,329 | 8,163 | 86.67% |
| SHOT_PLAN | 25 | 35,592 | 37,785 | 10,170 | 8,898 | 85.47% |
| VIDEO_PROMPT | 27 | 27,753 | 29,781 | 7,930 | 6,939 | 88.67% |
| VIDEO_SUBMIT | 23 | 25,693 | 27,735 | 7,341 | 6,424 | 89.51% |
| SURGICAL_REPAIR | 22 | 24,624 | 26,132 | 7,036 | 6,156 | 89.94% |
| MASTER_RELEASE | 22 | 24,271 | 25,877 | 6,935 | 6,068 | 90.09% |

一次编剧任务先取引导目录，再取 SCRIPT 分面，两次往返累计 41,787 字符。逐包向上取整后分别为 11,940 与 10,448 Token。直接使用明确工序只需一次往返。新工具的分面总量与工作台返回的业务清单不同，前者包含领取、交接、订阅等通用工具。

更新注册表时在后端目录运行 `bash mvnw -o compile` 和 `java -cp target/classes com.stonewu.fusion.service.mcp.McpSkillRegistry`，再运行 `McpSkillRegistrySyncTest`。注册表不含运行时凭证。

## 运行条件

JDK 21.0.13.1，Maven Wrapper 3.9.12，MySQL 8.4.6，Redis 7.4.5-alpine，FFmpeg 与 FFprobe 6.0-static。Quay 原镜像仓库返回 401，因此通过已有 test.minio.image 选项指向本机 Chainguard MinIO（RELEASE.2026-12-21T00-09-29Z），在本地测试镜像中为服务用户建立可写 /data 卷。该差异只用于隔离存储测试。

默认测试包含两个新建的真实容器契约测试。按 Maven 测试选择器独立统计，不重复累计单独运行的命名检查与诊断复跑。并行排查阶段使用同一份 src 与隔离的构建目录，最终验收均在后端模块目录执行。

- 默认测试 314 类，共 1,743 项。集成测试 88 类，共 833 项。合计 2,576 项，通过 2,576 项，失败、错误和跳过均为 0。Surefire XML 逐类复核与两次 Maven 成功记录一致，全部 IT 源文件都有报告。
- `SupervisionWave71aProtocolAndIntentLedgerIT` 的 7 项全部通过。受理后断连使用本机回环账单沙盒。资金互斥由同一 JVM 内两个独立服务实例争抢同一数据库，未做异机故障演练。
- 排查阶段发现旧容器后端连接被其他测试的后台线程复用，单独重跑画布类 63 项通过。最终全量 IT 以 Spring 测试上下文缓存上限 1 执行，再次验证所有 88 类。
- Flyway 迁移命名测试单独通过 3 项。新库执行全部迁移并调用 validate，升级回归覆盖旧身份与回执保留，已发布脚本没有修改。
- 对比基线注册表，原有工具读写属性及名称变化 0 项。生产改动不含 Thread.sleep、硬编码凭据或直接 JDBC 调用。新增的验证使用真实服务和容器，账单沙盒不连接付费通道。

## 后端验收命令

以下为本机离线环境实际使用的参数。仓库内 mvnw 原权限为 0644，执行后已还原。MinIO 测试镜像由本地 `cgr.dev/chainguard/minio:latest` 构建，仅创建属主为 65532 的可写 /data 卷。镜像不包含任何认证配置。

```sh
cd ai-fusion-video
export JAVA_HOME=/tmp/afv-w2-pr2-rev-tools/jdk/usr/lib/jvm/java-21-openjdk-amd64
export PATH=$JAVA_HOME/bin:/tmp/afv-w2-pr2-rev-tools/tools/node_modules/ffmpeg-static:/tmp/afv-w2-pr2-rev-tools/tools/node_modules/ffprobe-static:$PATH
unset DISPLAY
export RETAKE_FFMPEG_TEST=true
export VIDEO_COMPOSE_FFMPEG_PATH=$(which ffmpeg) VIDEO_COMPOSE_FFPROBE_PATH=$(which ffprobe)
chmod u+x mvnw
./mvnw -o -Dtest=FlywayMigrationNamingTests test
./mvnw -o -Dtest.minio.image=afv-wave71a-minio:test -Dtest.ffmpeg=true -Djava.awt.headless=true -Dsurefire.runOrder=alphabetical -DforkCount=3 -DargLine='-XX:ActiveProcessorCount=4 -Xmx2200m' test
chmod u-x mvnw
bash mvnw -o -Dtest='*IT' -Dtest.minio.image=afv-wave71a-minio:test -Dtest.ffmpeg=true -Djava.awt.headless=true -Dsurefire.runOrder=alphabetical -DforkCount=6 -DargLine='-XX:ActiveProcessorCount=4 -Xmx2200m' -Dspring.test.context.cache.maxSize=1 test
```

## R1 盲审修订

- 复查资金变更入口，项目媒体回填、画布媒体终结、制作队列取源、派发队列退款和合成成功的内部终结调用均先取全局槽。自愈准备及回填先锁项目预算和运行，再锁分集。两笔并发事务以 NOWAIT 验证等待全局槽时运行行仍可写、等待运行时分集仍可写。
- 站内和 Orca 审批按当前系统管理员身份裁决，非管理员不能为管理员启用外部身份绑定。已签名回调仍校验投递记录、决策版本、目标版本、摘要和项目管理权。独立测试覆盖两类真人签收及事件载荷。
- 全项目凭证在无目标的工具发现时仅应用显式分面，调用时按目标项目读取活动工序。统一入口把同一分面传递给原工具，单项目凭证继续按原项目检索。
- 以真实数据库故障注入验证首插失败后的等待者返回可重试冲突。查账列表在同一项目、状态和分页范围内查主目标或整场覆盖目标。沿用原列及索引，不变更迁移。
- 上文数字为首次交付记录。修订的并发用例位于 Wave71aConcurrencyTest，协议及审批集成场景扩充至 10 项。回归命令和容器设置沿用上文。
