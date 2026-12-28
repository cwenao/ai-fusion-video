# Wave 7.2b 商业短片与合规设计

基于 7.2a 的 db88d739 和交付快照协议开发。隔离库迁移历史已到 1.1.4.4.26，远端 main 为 9f5a3564，远端未列出标签。仅添加 V1.1.4.4.27__wave72b_commercial_profile_compliance_cso.sql。

## 数据与责任

- afv_commercial_profile 为项目绑定一种制作类型和一个当前领域规则包。未配置时沿用 SERIES_EPISODE 的六项准入。COMMERCIAL_SHORT 采用四项准入，检查授权、道具锚、逐镜 L3 和确定性文案。运行沿用所属项目策略，送审时固化版本。
- afv_storyboard_item.provenance_type 为可空来源列。新快照把分镜来源、时间线、文案、音画证据、规则包及所需角色纳入摘要。导出按冻结来源和实际剪辑顺序计算时间窗，冲突或未登记的来源阻断商业交付。
- afv_compliance_rule_pack 保存项目或平台规则版本。平台按显式绑定生效。发布、配置和撤权在派发锁内完成，对待发快照重新扫描并失效。afv_compliance_audit_log 独立提交逐句流水，拒绝业务写入时仍能回查。
- afv_project_compliance_role 按项目、用户、角色和领域授权。afv_compliance_decision 追加人类裁决。否决使当前版本失效，保留历史签收。签署时绑定快照、规则 SHA 和送审素材哈希集合的规范化摘要。成片生成后另由 afv_compliance_output 绑定实际文件 SHA-256 与回读结果，交付时检查媒资记录，发行前再对文件本身复核。
- 慢操作使用事务外媒体管线。合成后复核失败时将快照、原因和文件哈希写入 afv_orphan_artifact，临时文件清理后不进入正式媒资库。仅在短事务中写回回读凭据及交付状态。

## 适用范围

[《人工智能生成合成内容标识办法》](https://www.cac.gov.cn/2025-03/14/c_1743654684782215.htm)第 2、4 至 6、10 条和 [GB 45438—2025 附录 E](https://www.tc260.org.cn/upload/2025-03-15/1742009439794081593.pdf#page=17)对应显式提示核验、发布声明及文件 AIGC 隐式字段。初次写入时传播者和传播编号分别与制作者和制作编号一致。企业逐段角标默认在商业短片开启，实拍段不叠加。

[《直播电商监督管理办法》](https://www.samr.gov.cn/zw/zfxxgk/fdzdgknr/fgs/art/2026/art_ce66ea61fcec4583b5dbd677f470088b.html)第 2、37 条涉及直播电商使用 AI 生成人物图像、视频的持续提示。仅在 liveAiHuman 明确为真时校验该策略并记录核验结果。内部双签不替代法定广告审查，未开启自动发布。
