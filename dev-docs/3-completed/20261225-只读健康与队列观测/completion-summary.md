# 只读观测接口 1.0 交付说明

本次只涉及后端、部署模板、测试和文档。四表列定义、状态机和源码行号见同目录《数据源与统计口径核验》，查询代价见《查询成本与维护边界》。不改前端、不改迁移、不改 `common/security/`。使用父 POM 管理的 Spring Boot 3.5.14 Actuator。

## HTTP 契约

仅支持 GET 和 HEAD，HEAD 没有响应体。客户端建议发送 `Accept: application/json`。无请求体，无查询参数。响应包含 `Cache-Control: no-store` 与 `X-Content-Type-Options: nosniff`，后端队列接口另有 `Pragma: no-cache`。时间均为带 Z 的 ISO-8601 UTC 字符串。

| 路径 | 请求条件 | 响应 |
|---|---|---|
| `/actuator/health` | 不需要登录和服务令牌 | 200 `{"status":"UP"}`，依赖故障时 503 `{"status":"DOWN"}`，不返回组件或详情 |
| `/api/ops/queue-summary` | 直接对端命中允许网段，且仅有一个 `Authorization: Bearer <独立服务令牌>` 请求头 | 200 返回下列 JSON，Redis 不可用时仍可返回真实队列，`health.status` 和 `health.redis` 为 DOWN |
| `/api/ops/queue-summary` | 无凭证、非 Bearer、错误、重复、登录令牌、项目 MCP 凭证、仅 Cookie 或查询参数 | 401，`WWW-Authenticate: Bearer realm="ops-readonly"` |
| `/api/ops/queue-summary` | 直接对端未获允许 | 403，不解析 Forwarded 或 X-Forwarded-For |
| 两个精确路径 | 写入方法 | 405，后端返回 `Allow: GET, HEAD` |
| `/api/ops/queue-summary` | 合法请求超过每分钟配额 | 429，`Retry-After` 为距窗口重置的秒数 |
| `/api/ops/queue-summary` | 服务密钥缺失、无效、空白、弱占位或不足 32 个 UTF-8 字节 | 503，无正文。未配置时优先于网段和凭证判断 |
| `/api/ops/queue-summary` | DB 不可用或查询失败、超时 | 503，只返回 `health`，整体 DOWN，各依赖保留实际结果，不将缺失数据伪造为零 |
| 其他 `/actuator/**` 和 `/api/ops/**` | 任意凭证 | 拒绝访问，常规路径 403 |

仅启用 DB 和 Redis 健康指示器，禁用默认可选项、Mail、组件、详情、发现页、探针子组及 JMX 暴露。Web 端点集合实测只有 health。env、beans、configprops、heapdump、threaddump、mappings、loggers、shutdown、metrics、caches、conditions、scheduledtasks、flyway、liquibase 及 health 下所有子路径都不可读。仓库无独立 `/api/health` 映射，保留通用 API 转发及匿名 401。`security/TokenService.java:85–97,176–179,229` 采用 Redis 会话和 UUID 凭证，测试通过真实用户和管理员凭证验证双向隔离，另覆盖 JWT 形式输入。业务系统未签发 JWT。

## 成功响应数据字典

- `schema_version` 固定字符串 `1.0`，`service` 固定 `ai-fusion-video`，`checked_at` 是开始读取快照时刻。`health` 包含 `status/database/redis` 三个字符串，均只返回 UP 或 DOWN。
- `queues` 只包含下列四个对象。各对象的 `total` 为该表全部行数。所有计数为非负整数，分组只列实际存在的键。空表计数为 0，分组为 `{}`，最近错误为 `[]`，阈值保留配置值。
- `afv_media_job` 的 `by_status` 按状态计数，`by_kind_status` 为 kind 到状态计数对象的映射。`error_non_empty_count` 统计所有带非空白 error_msg 的记录，包含未终态。`expired_lease_count` 统计 RUNNING 且租约已过期，`timed_out_count` 统计执行活跃且 deadline_at 已过期。两项可重叠。
- `afv_remote_generation_job` 的 `by_state` 按状态计数。`permit_held_count` 覆盖所有 permit_held 等于 1 的记录。`timed_out_count` 按活跃 deadline_at 计算，`expired_lease_count` 只统计持租状态 RUNNING 的过期租约。`consecutive_errors_active_count` 与 `consecutive_errors_total_count` 分别统计活跃和全部记录中 consecutive_errors 大于 0 的行数。
- `afv_generation_submission` 的 `by_state` 按状态计数。`stalled_count` 统计未终态且 updated_at 距今严格超过 `stalled_threshold_seconds` 的行数。默认 7200 秒，与常规远端执行期限同量级。
- `afv_async_outbox` 的 `by_state` 按状态计数。`pending_count` 为 PENDING 数量。`high_attempt_active_count` 统计 PENDING 且 attempts 至少 3 的行数。`overdue_pending_count` 统计 PENDING 且 next_attempt_at 早于当前 UTC 的行数。
- `recent_errors` 只包含带非空白错误文本的媒体及发件箱记录和带非空白错误码或文本的远端记录。按 `occurred_at` 降序，时间相同时按 `source_table` 升序、`job_id` 字符串降序，最多 20 条。六个字段均为字符串。`source_table` 是来源表，`job_id` 是该行主键，`state` 对应状态，`error_code` 和 `message` 先脱敏再清理控制字符、折叠空白、按码点限制为 256 字以内，缺失时为 `""`。`occurred_at` 时间来源见数据核验记录。

## 真实 MySQL 8.4.6 测试容器的 HTTP 响应

```json
{
  "schema_version": "1.0",
  "checked_at": "2026-12-25T00:33:49.441517175Z",
  "service": "ai-fusion-video",
  "health": {
    "status": "UP",
    "database": "UP",
    "redis": "UP"
  },
  "queues": {
    "afv_media_job": {
      "total": 3,
      "by_status": {
        "RUNNING": 2,
        "SUCCEEDED": 1
      },
      "by_kind_status": {
        "MEDIA_PREVIEW": {
          "RUNNING": 1
        },
        "SOURCE_IMPORT": {
          "RUNNING": 1,
          "SUCCEEDED": 1
        }
      },
      "error_non_empty_count": 1,
      "expired_lease_count": 1,
      "timed_out_count": 1
    },
    "afv_remote_generation_job": {
      "total": 5,
      "by_state": {
        "FAILED": 1,
        "RUNNING": 2,
        "UNKNOWN_SUBMISSION": 2
      },
      "permit_held_count": 3,
      "timed_out_count": 2,
      "expired_lease_count": 1,
      "consecutive_errors_active_count": 2,
      "consecutive_errors_total_count": 4
    },
    "afv_generation_submission": {
      "total": 4,
      "by_state": {
        "CANCEL_REQUESTED": 1,
        "QUEUED": 1,
        "RUNNING": 1,
        "SUCCEEDED": 1
      },
      "stalled_count": 2,
      "stalled_threshold_seconds": 7200
    },
    "afv_async_outbox": {
      "total": 3,
      "by_state": {
        "DELIVERED": 1,
        "PENDING": 2
      },
      "pending_count": 2,
      "high_attempt_active_count": 1,
      "overdue_pending_count": 1
    }
  },
  "recent_errors": [
    {
      "source_table": "afv_remote_generation_job",
      "job_id": "job1",
      "state": "RUNNING",
      "error_code": "[已脱敏]",
      "message": "请求失败 [已脱敏] [已脱敏]",
      "occurred_at": "2026-12-25T00:33:48.397493Z"
    },
    {
      "source_table": "afv_async_outbox",
      "job_id": "1",
      "state": "PENDING",
      "error_code": "",
      "message": "[已脱敏]",
      "occurred_at": "2026-12-25T00:33:47.397493Z"
    },
    {
      "source_table": "afv_media_job",
      "job_id": "a",
      "state": "RUNNING",
      "error_code": "",
      "message": "超时 [已脱敏]",
      "occurred_at": "2026-12-25T00:33:46.397493Z"
    }
  ]
}
```

## 授权合入后的部署增量

由 DevOps-SRE 在 t_4090D 经批准实施。本次未读取、写入或部署生产环境。

| 环境变量 | 默认值与操作 |
|---|---|
| `AFV_OPS_READONLY_TOKEN` | 默认空，入口关闭。可用 `openssl rand -hex 32` 在受控环境生成独立随机值，仅通过密钥管理分别提供给后端和探针。禁止复用登录、MCP、配置加密密钥，禁止写入 URL、日志或仓库。不得含空白、控制字符、明显占位前缀，至少 32 个 UTF-8 字节、6 种不同字符。 |
| `AFV_OPS_ALLOWED_CIDRS` | 默认 `127.0.0.0/8,::1/128,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,100.64.0.0/10`。按真实直接对端收窄。 |
| `AFV_OPS_RATE_LIMIT_PER_MINUTE` | 默认 60，单实例共用固定窗口。 |
| `AFV_OPS_SUBMISSION_STALLED_SECONDS` | 默认 7200，正整数。 |

统一入口 Compose 只发布 Nginx 的 80 端口到 APP_PORT，两个精确 location 使用内网来源限制、关闭请求日志并清除转发来源头。后端看到网关对端。外层有公网代理或源地址转换时，应先在边缘拒绝两条观测路径的公网访问，避免把代理自身当作最终用户。分域覆盖会直接发布后端端口并停用内置网关，应在边缘和防火墙限制访问。仅在受保护链路上传递 Bearer。核对原有 `AFV_CONFIG_ENCRYPTION_*`、`AFV_OUTBOUND_ALLOWLIST` 和 `extra_hosts` 保持不变，模板只给后端增加四项。部署后复核最小状态、错密钥 401、正确凭证 200、越权拒绝、敏感端点拒绝与原业务调用。

紧急停用可清空独立令牌并重建后端，汇总入口返回 503，健康入口仍保留。如需完整回滚，恢复原应用产物和网关模板，撤销 Dashboard 凭证及采集配置。无数据库回退或历史数据改写。

## 复验方式

基线先执行 `git fetch origin`，隔离分支和 origin/main 均为 `453252fff52ca0327e8ce4f42f9f3db6f4c0d27a`，不需要重置。测试使用 OpenJDK 21.0.13.1、Maven Wrapper 3.9.12、FFmpeg 和 FFprobe 6.1.1。宿主仅有 JRE，使用工作区隔离目录解包同版本 JDK 和工具，不改系统。首轮默认 Quay 镜像拉取被拒，按现有 Wave-2.6 复验配置显式选用本机已有 MinIO 测试镜像。以下命令从仓库根目录执行，`v` 为临时工具目录。

```sh
v=$PWD/.local/verification/20261225-ops
mkdir -p "$v"
(
    cd "$v"
    apt-get download nginx openjdk-21-jdk-headless
    apt-get download ffmpeg
    mkdir -p jdk/usr/lib/jvm
    cp -a /usr/lib/jvm/java-21-openjdk-amd64 jdk/usr/lib/jvm/
    dpkg-deb -x openjdk*.deb jdk
    dpkg-deb -x nginx*.deb nginx
    dpkg-deb -x ffmpeg*.deb ff
)
export JAVA_HOME=$v/jdk/usr/lib/jvm/java-21-openjdk-amd64
export PATH=$v/ff/usr/bin:$JAVA_HOME/bin:$PATH
export VIDEO_COMPOSE_FFMPEG_PATH=$v/ff/usr/bin/ffmpeg VIDEO_COMPOSE_FFPROBE_PATH=$v/ff/usr/bin/ffprobe RETAKE_FFMPEG_TEST=true
cd ai-fusion-video
bash mvnw -B -Dstyle.color=never -Djava.awt.headless=true -Dtest.ffmpeg=true -Dtest.minio.image=minio/minio:RELEASE.2023-03-20T20-16-18Z test
bash mvnw -B -Dstyle.color=never -Djava.awt.headless=true -Dtest.ffmpeg=true -Dtest.minio.image=minio/minio:RELEASE.2023-03-20T20-16-18Z -Dtest=OpsAccessTests,OpsRedactorTests,OpsBoundaryTests,OpsObservabilityIT,ConfigSecurityIT,ConfigRollingIT,StorageEventSecurityIT,StorageEventRollingIT test
bash mvnw -B -Dstyle.color=never -Djava.awt.headless=true -Dtest.ffmpeg=true -Dtest.minio.image=minio/minio:RELEASE.2023-03-20T20-16-18Z -Dtest=OpsObservabilityIT,ConfigSecurityIT,ConfigRollingIT,StorageEventSecurityIT,StorageEventRollingIT,ObjectAuthorizationIT,SupervisionPhase2UnifiedSynergyIT,SupervisionPhase2bCapabilitiesIT,GenerationExecutionWiringIT test
cd ..
for f in docker-compose.yml docker-compose.build.yml; do
    docker compose --env-file .env.example -f "$f" config -q
    PUBLIC_API_URL=https://api.example.com docker compose --env-file .env.example -f "$f" -f docker-compose.separated.yml config -q
done
v=$PWD/.local/verification/20261225-ops
sed 's/listen 80;/listen 127.0.0.1:38181;/;s|http://frontend:|http://127.0.0.1:|g;s|http://backend:|http://127.0.0.1:|g' docker/nginx/default.conf >$v/routes.conf
printf 'error_log stderr; pid nginx.pid; events {} http { access_log off; client_body_temp_path body; proxy_temp_path proxy; fastcgi_temp_path fastcgi; uwsgi_temp_path uwsgi; scgi_temp_path scgi; include routes.conf; }\n' >$v/nginx.conf
$v/nginx/usr/sbin/nginx -t -p "$v" -c "$v/nginx.conf" -e stderr
```

Compose 两个统一入口和两个分域组合均静态展开成功，另核对两份后端配置的令牌为空、网段、限流、阈值和原安全变量及 extra_hosts 保留。Nginx 1.24.0 语法通过，隔离副本只替换容器 DNS 名称和特权监听端口，未启动服务。未对生产拓扑、真实 Dashboard 或生产规模执行计划做联调。

MySQL 8.4.6 与 Redis 7.4.5 均由 Testcontainers 隔离启动并自动回收。Flyway 校验 59 份迁移，空库应用 35 份至 `1.1.4.4.18`。观测测试停用定时调度以免夹具被后台消费，实测 `@@session.time_zone = +08:00`，以 UTC 边界前后 15 秒、终态旧租约、未知状态持许可差异、空白错误、跨表微秒时间和 Top 20 校验统计。对五条实际语句逐条核对 Spring 只读、MySQL 连接只读和 1–5 秒查询超时。初测发现跨表联合查询字符排序规则不一致，已统一为 utf8mb4_unicode_ci 并通过原断言。

## 最终验证结果

| 验证组 | 通过 | 失败 | 错误 | 跳过 |
|---|---:|---:|---:|---:|
| 后端全量默认测试，含 FFmpeg 和迁移命名 | 1730 | 0 | 0 | 0 |
| 观测与 Wave-2.5/2.6 专项复验 | 84 | 0 | 0 | 0 |
| 扩展集成组 | 52 | 0 | 0 | 0 |
| Compose 静态展开 | 4 | 0 | 0 | 0 |
| Nginx 隔离语法检查 | 1 | 0 | 0 | 0 |

测试组有交集，不累计。专项含 OpsRedactorTests 56、OpsAccessTests 19、OpsBoundaryTests 2、OpsObservabilityIT 3，以及 ConfigSecurityIT、ConfigRollingIT、StorageEventSecurityIT、StorageEventRollingIT 各 1。扩展集成组含相同的 7 项集成测试，另有 ObjectAuthorizationIT 10、GenerationExecutionWiringIT 31、SupervisionPhase2UnifiedSynergyIT 2、SupervisionPhase2bCapabilitiesIT 2。补强弱占位令牌及长空白处理后已重新跑完整默认测试与专项复验。测试使用仓库实际解析的 Connector/J 9.7.0 连接 MySQL Server 8.4.6。
