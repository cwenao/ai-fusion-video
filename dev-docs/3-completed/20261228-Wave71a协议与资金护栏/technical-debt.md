# 维护边界

## 入口与重放

- 旧入口继续使用原请求号。显式业务意图号限制为 1 至 128 位字母、数字和 `._:-`。省略时按身份、生成族与请求号派生，派生前缀与外部命名空间互斥。单条与单目标批量规范为相同目标集，多目标逐项散列、按 ID 排序后绑定整单，异参拒绝。相同身份可重放，未经委派的其他凭证不得读取私有回执。
- 先独立写意图占位，再执行原请求协议。进程中断或未知异常时保留占位，禁止按超时自动接管。跨实例遇到处理中回执按 `REQUEST_IN_PROGRESS` 原样重查。按原提交键核账并核对原请求记录后再处置，切换路由不得删除意图、订单或审计。
- 已有预占的证明列为空时按不可证处理。未核清的未知扣款保留预占，严禁补填证明伪造放行。已收账单的超支以实际池余额拦截，补额后恢复，原始核销审计保留。

## 后续切片

- 7.1b 在 `fusion_work_claim` 扩展 DAG 角色队列和心跳，继续绑定原凭证、holderId、leaseToken、runId、runEpoch。
- `fusion_work_submit` 保留顶层 projectId、requestId、businessIntentKey、租约、tool、arguments。原工具严格校验业务字段。
- `fusion_work_subscribe` 沿用注册、拉取和 ACK 的原工具名、consumerId、afterEventId 与过滤条件。确认时传 lastEventId，消费进度以 acknowledgedCursor 为准。7.1b 接入三层终态事件、快照恢复。
- `fusion_work_handover` 当前只验证 runId、runEpoch、summary、summaryDigest，回执为 VALIDATED。7.1b 持久化交接、校验委派并绑定接收者。当前未引入跨凭证代理。
- 7.2、7.3 的复检、快照、合规、语音、正史和 Fleet 不在此切片。
