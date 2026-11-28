# 已知问题与回归边界

## 2026-11-28 本地修复闭环更新

- `docs/reviews/2026-11-08-existing-work-acceptance/review-findings.json` 所列 17 项本地验收发现已在本地代码库全部关闭并补充实库/Mock 回归：
  - `T01`–`T05`：已在 `ff0f82f`（含 `V23` 与 `TransactionConsistencyTest` 18 项）本地闭环；
  - `G01`–`G06`：已在 `15c1c54` 本地闭环并完成隔离回归；
  - `N01`–`N06`：已在 `cad67f6`（含 `V24__node_entitlement_coordination.sql` 与 `NodeCoordinationRegressionTest` 6 项实库回归）本地闭环；
  - 原无单测模块 `aftersale`、`catalog`、`cms` 已在 `f854cfd` 补齐 21 项单元测试。
- 尚未关闭的生产门禁仍保留为未发布阻断项：线上旧库 Flyway 升级/checksum 核对与备份恢复演练、商城多商品聚合与 `tizi` 单节点/client 契约对齐（见 `docs/operations/node-subscription-policy.md`）、以及真实支付宝/SMTP/线上节点在线核验。

## 2026-11-15 文档与接入基线

- 当前代码形态和文档权威层级见 [项目文档索引](文档索引.md)；早期“两套 Vue 应用”决策已标记为 superseded，不再作为当前缺陷或目标架构。
- 当前服务器 SSH 与凭据保管边界见 [当前服务器接入与凭据保管基线](operations/current-access-baseline.md)。Bitwarden 迁移回执已核验，但不关闭线上服务、支付、邮件、节点或旧库恢复验收缺口。
- LA02 管理面板管理员明文密码未定位，不是哈希可登录凭据；不猜测、不复用历史密码。Redis 未找到密码字段也不证明不存在其他认证配置。

更新日期：2026-11-04；2026-11-08追加本地验收证据。下表保留历史问题来源，不宣称重新复现了所有业务故障。

## 2026-11-13 资料恢复后的边界更新

- 跨仓库原始资料已补齐：tizi 保存为仓库外私密快照，商城/LA02 SSH 密钥和历史配置已找回；旧 Windows 路径的当前定位见 [恢复索引](operations/original-materials-recovery.md)。没有自动恢复连接配置或验证线上权限。
- 新增资料完整性待核：operations ZIP 与外部 SHA-256 一致，认证解密成功；41 个内层文件匹配，`PRIVATE_INDEX.json` 不匹配并已隔离，不把整包标为全部通过。
- 新增契约门禁：商城按商品聚合多资源，而 tizi 发布端普通链接只接受一个节点 client，且缺省 `node_id=LA02`；见 [发放规则与兼容性边界](operations/node-subscription-policy.md)。本轮不改架构或业务逻辑。
- 以下 11/8 发现需结合 [11/9 后续门禁](reviews/2026-11-09-phase1-release-gate.md) 阅读，T01–T05 有后续本地修复记录；生成/节点等其他风险和生产验收不能因此关闭。
- 历史 LA02 Hysteria2 未验收已被 tizi 10/31 双协议外部验收记录更新；不能继续把早期结论写作始终未验收。这不是本轮实连或商城售卖链路验收。

## 2026-11-08 验收补充

- 新隔离MySQL schema通过Flyway V1–V22；V21空库、已有历史job、新序列/已有更高序列探针均通过。历史failed schema保留，旧生产数据升级、checksum核对与恢复演练仍未完成，不能将该历史问题整体标记关闭。
- 后端全套224项中221通过、3项真实付费媒体用例跳过；前端构建和LA02 23项fake测试通过。不覆盖节点真实竞态、独立安全审查、真实支付/供应商或生产版本。
- `git diff --check`发现2项文件尾多空行：`NodePlanService.java:118`、`NodeSubscriptionListView.vue:415`。暂未修正，不属于业务测试失败。
- **新增验收阻断**：已在隔离环境复现支付补偿状态超出VARCHAR(16)、V13保留已售重复内容的可售项/取消后重新可售、66字符作用域幂等键超出VARCHAR(64)、生成POST发送后断连向第二IP重放。现有套件通过不覆盖这些问题，验收不予放行。
- 另有钱包流水/库存作废竞态、节点补偿及权益发布协调、生成响应读取/模型探测/配置生命周期等源码确认风险，尚未动态复现；逐项ID、条件和建议见[审查发现](reviews/2026-11-08-existing-work-acceptance/review-findings.json)。共17项，4动态确认、13待动态复现；不宣称生产已发生。
- 详见[本地验收报告](reviews/2026-11-08-existing-work-acceptance.md)。

## 历史问题与未关闭边界

| 问题/缺口 | 已有证据 | 接手要求 |
| --- | --- | --- |
| V21 回填曾失败 | `docs/reviews/2026-10-07-full-system-audit-update.md` 记录 failed Flyway history 阻断数据库集成测试 | 新建隔离 schema 验证 V1–V22；不删旧历史或直接 repair |
| 节点开通与停用竞态 | 已有本地租约、CAS、outbox 与补偿实现，缺真实数据库和隔离控制面的确定性并发验收 | 验证飞行中停用、远端成功而本地提交失败及恢复收敛 |
| 生命周期重试运维 | 后台有持久重试，管理员可见队列、告警和安全重放未闭合 | 先核对实际 diff，避免与现有节点重试入口混淆 |
| 支付异常处置 | 维护手册 M01 仍未闭合 | 不以迁移为由重新接入真实支付或进行充值 |
| 生成安全与发布版本 | 本地已有多项整改，独立复核/真实部署版本仍待确认 | 新机器先在隔离环境验收，保持外部 Worker 关闭 |
| 跨仓库 Windows 链接 | 维护手册引用 `D:/claude/tizi/...`，部分事实依赖其他项目 | 本包仅包含当前商城仓库；相关仓库需单独迁移 |
| Shell 换行 | 当前五个受版本管理的 `.sh` 使用 CRLF | 包内保留原始字节；恢复脚本在目标目录转换为 LF |

完整待办和优先级继续以 [项目维护手册](operations/项目维护手册.md) 为准；不重复把已修复的历史结论当作现行漏洞。
