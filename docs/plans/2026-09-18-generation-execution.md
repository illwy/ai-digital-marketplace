# Generation 基础模块执行与验收计划

依据：已确认模块化单体架构、项目规划、generation-module.md。
范围：自有 HTTP API 接入骨架、图片/视频工作台；不接钱包扣款，不调用真实供应商。

## 执行顺序

1. 设计：独立 generation 边界、四张表、任务状态/API/Adapter 契约。
2. 后端：MyBatis Plus 实体/API、环境变量密钥、同步和异步 Adapter、Redis Stream/DB 补偿。
3. 前端：模型/提示词表单、图片视频展示、分页、取消、状态轮询。
4. 审查收敛：按次唯一租约、CAS 回写、提交未知不重发、客户端意图幂等、上游脱敏。
5. 验收：专项测试、真实隔离 MySQL8/Redis 迁移及 HTTP 集成、前端类型检查和构建，独立复审。

## 本轮分工

- 主代理：后端状态机/租约与集成，统一执行 Maven，记录验证证据。
- 前端代理：仅 generation 前端及其 composable，幂等意图、乱序防护、轮询。
- Adapter 代理：仅响应解析/请求工厂/HTTP adapter 及测试，敏感信息处理。
- 测试代理：仅新增 GenerationFlowTest，真实 MySQL/Redis + 本地假供应商闭环。

## 验收门槛（完成前逐项验证）

- [x] 同步图片和异步视频创建到产物入库，无真实 API 调用。
- [x] 未登录/非管理员/其他用户越权访问被拒绝。
- [x] 同意图重试不创建第二任务；同 key 改模型发生冲突。
- [x] 重复消息、过期租约、旧 Worker 回写不重复提交/写资产。
- [x] 提交异常/缺 ID 不重发；无有效资产不能成功。
- [x] 默认参数合并、上游幂等字段/头、递归脱敏有回归测试。
- [x] V14 在隔离 MySQL8 通过 Flyway；Redis Stream 队列 Bean/配置通过专项验证，并补充了可配置的 pending reclaim 处理逻辑与毒消息策略。
- [x] 前端构建和行为检查通过，页面/接口契约经审查。
- [x] 设计/使用说明、残留限制与审查结果同步。

工作区含其他任务未提交修改，不清理/回滚无关模块，不迁移运行中的商城数据库。

## 验证记录（2026-09-18）

- ✅ 后端专项：48 tests, 0 failures, 0 errors；包含 GenerationFlowTest 的 MySQL8/Redis + 本地 fake HTTP provider 闭环。
- ✅ Flyway：隔离 generation-verification-mysql 验证到 V14。
- ✅ 既有主流程烟测：MarketplaceFlowTest 通过。
- ✅ 前端：npm run build（vue-tsc -b && vite build）通过。
- ✅ 代码审查：完成一次独立审查，并修复租约 token、旧租约 CAS、未知提交不重发、异步缺 ID、空资产成功、SSRF 地址段、请求/响应脱敏、MyBatis Mapper 扫描等问题。
- ⚠️ 完整后端套件仍有既有 NodeSubscriptionFlowTest / SandboxIsolationTest 失败；失败发生在 node/payment 流程断言，不涉及 generation，已单独记录，不作为本模块验收依据。

## 交付限制

真实供应商协议、钱包 reserve/capture/release、产物下载到本站、Stream reclaim 的生产监控与多实例压测仍需下一阶段按真实 API 与计费规则确认；本轮没有调用真实供应商或修改运行中的商城数据库。
