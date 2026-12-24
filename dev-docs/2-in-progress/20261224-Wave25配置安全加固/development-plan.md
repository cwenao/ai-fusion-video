# Wave 2.5 配置安全加固

基线为 `92c6da2d8d406f3519010a297e90833e3215a392`。本轮仅处理 P1-01 管理配置凭据和 P1-02 配置驱动的出站访问。只做本地提交，不推送、不部署。

## 容量和写入契约

Gate 0 采用零 DDL。按现有 Flyway 基线、增量与实体核对，四列均允许 NULL。标准 Base64 封装长度为 `24 + 4 × ceil((UTF8 字节数 + 16) / 3)`，其中固定开销包含版本、分隔符和随机 12 字节 IV。

| 字段 | 原始定义 | 明文字节上限 | 上限密文长度 | 多一个明文字节 |
| --- | --- | ---: | ---: | ---: |
| afv_api_config.api_key | VARCHAR(512) | 350 | 512 | 516 |
| afv_api_config.proxy_password | VARCHAR(255) | 155 | 252 | 256 |
| afv_api_config.app_secret | TEXT | 49115 | 65532 | 65536 |
| afv_system_config.config_value 中的凭据 | TEXT | 49115 | 65532 | 65536 |

两阶段新增或替换凭据前均校验字节长度，超限返回 HTTP 400。历史明文可读，只有替换时才使用新写入策略。留空、空白和掩码跳过该列，清空使用 `clearApiKey`、`clearAppSecret`、`clearProxyPassword` 或系统配置 PUT 查询参数 `clearSecrets=mail_password`。同时填写和清空会拒绝保存。关闭出站代理或清空代理用户名时，代理密码与其认证配置原子清空。重新启用认证须重新输入密码。新凭据保留前缀 enc: 不区分大小写，前导空白不会改变判定。系统敏感项单查返回 `mask` 与 `hasSecret`，普通项单查仍返回值。列表值只显示 `****` 或空，并给出状态。配置导出省略密钥和状态位。

## 部署顺序

1. 使用 `openssl rand -base64 32` 生成共享主密钥并安全备份，所有实例注入同一 `AFV_CONFIG_ENCRYPTION_MASTER_KEY`。支持随机 32 字节 Base64 或 64 位十六进制。只有显式 dev、test 且未设置严格模式时可使用开发密钥，启动会告警。Docker 强制严格模式。
2. 已有集群先将 `AFV_CONFIG_ENCRYPTION_WRITE_ENABLED=false`，逐台升级至支持双读的版本。此时新值暂写明文，已有密文留空时保持不变。缺密钥不能读密文。
3. 确认无旧实例后统一改为 `true`，这是新部署默认值。产生密文后禁止回滚到不支持双读的版本，切换开关不会解密历史记录。禁止直接更换主密钥。
4. `AFV_OUTBOUND_ALLOWLIST` 留空默认拒绝本地和私网。多个条目以逗号分隔，支持 IPv4/IPv6 CIDR、精确主机和主机加端口。Docker 宿主机可设 `host.docker.internal:11434,host.docker.internal:8188`，同网容器可设 `ollama:11434,comfyui:8188`。Tailscale 及内网代理、SMTP 服务优先按节点和端口放行。禁止通过系统配置表更改策略。
5. 云元数据、链路本地、未指定、多播与保留地址不接受例外。直接出站禁用自动重定向，供应商媒体下载按跳验证并在首跳后移除授权。普通媒体导入仍要求公网。

两个后端入口 `docker-compose.yml` 和 `docker-compose.build.yml` 均传递上述变量以及 `AFV_CONFIG_ENCRYPTION_STRICT`，并将 `host.docker.internal` 映射到 `host-gateway`。分域文件继承所叠加的入口配置。普通外部图片、音视频参考输入只允许公网目标，不能用供应商白名单开通。需要引用本地素材时，应先通过既有的托管素材上传流程处理。

## 验收

先覆盖密文边界、篡改、混合版本和地址策略，再通过真实数据库、缓存和本地服务检查物理列、后台读写和模型探测。最后核验前端类型、静态检查、全量测试、生产构建和浏览器表单。基线范围外的问题单独记录。
