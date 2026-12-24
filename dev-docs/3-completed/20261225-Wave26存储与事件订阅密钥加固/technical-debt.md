# 维护边界

## 第三方存储 SDK 的传输层

以下路径均相对 `ai-fusion-video/src/main/java/com/stonewu/fusion/service/storage/`。

- **P2**　`S3ClientFactory.java:52-71` 将端点传给 AWS S3 SDK，实际 DNS、虚拟主机形式的桶地址及后续请求由 SDK 管理。
- **P2**　`ObjectStorageClients.java:157-160` 将地域和端点传给 TOS SDK，底层传输由 SDK 建立。

`ObjectStorageConfigResolver.java:27-33,72-73` 在保存和实际使用前执行公共策略。上述两个 SDK 尚未固定到本次校验通过的 IP，无法保证 SDK 内部重解析或跳转仍满足同一策略。配置入口限管理员。若端点解析结果发生变化，仍有访问非预期目标的风险。后续需分别验证 SDK 的传输扩展、桶域名、TLS、重定向和签名，部署侧可同步限制出站网络。本轮未改造 SDK。

浏览器直读的 S3/TOS 预签名 URL 遵循供应商协议，其中 Credential 参数包含访问密钥标识。配置和测试响应不返回此类签名 URL。签名协议与媒体交付方式不在本次修改范围。

## 历史记录

保留无保留前缀的明文读取，仅用于升级前的三列及滚动阶段。超过新预算的历史值仍可读取，下次保存时需更换或显式清空可空列。旧审计记录没有被批量重写。新 Webhook 投递只记录 HTTP 状态与固定错误说明，不保存接收方响应体。
