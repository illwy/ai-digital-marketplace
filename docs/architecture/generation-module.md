# Generation 模块（第一期）

状态：基础骨架已落地（2026-09-18）  
边界：新增独立 `generation` 包，不改 identity / catalog / inventory / order / payment / wallet / delivery。  
持久层：MyBatis Plus；金额整数分；表名不碰 `orders`。

## 目标

把自有生图/视频能力接到商城，但**不臆造某个供应商协议**。第一期只提供：

- 任务、模型、供应商配置
- 管理员全局 Provider 与用户私有 Provider 并存；用户可填写自己的 Base URL/API Key、Provider 名称，并探测和保存模型名称
- 用户创建图片/视频任务、查详情/分页、取消
- 通用 HTTP Provider Adapter 骨架
- Redis Stream 投递 + 可测试 Worker
- 报价快照，不扣钱包

## 状态机

`QUEUED` → `DISPATCHING` → `RUNNING` → `SUCCEEDED`

- `QUEUED` 也可直接 `CANCELLED` / `FAILED`
- `DISPATCHING` / `RUNNING` 可到 `SUCCEEDED` / `FAILED` / `CANCELLED`
- 终态不可回退

每次抢占写入 `lease_owner` / `lease_until`，结果回写必须匹配租约，避免旧 Worker 覆盖新 Worker。DB 补偿只扫描待执行任务或已过期租约。若 `DISPATCHING` 租约过期且还没有 `provider_task_id`，系统将任务标记为 `FAILED / GENERATION_SUBMISSION_UNKNOWN`，**不会自动重复提交，也不会自动释放报价结算**；需要供应商幂等查询或后台对账后再处理。真实供应商应优先配置幂等键。请求已经发出但传输失败（连接失败、超时、中断）同样保持 GENERATION_SUBMISSION_UNKNOWN，不释放结算。请求发出前的预检失败（协议、平台、鉴权、执行模式、base URL）会直接 FAILED 并释放结算，因为可以确定上游没有收到提交。

Worker 用条件更新抢占；用户隔离一律带 `user_id`。

## 数据表

| 表 | 作用 |
| --- | --- |
| `generation_provider` | 供应商：baseUrl、鉴权方式、submit/query/cancel 路径、SYNC/ASYNC、请求模板、响应映射、未知配置 JSON |
| `generation_model` | 模型：IMAGE/VIDEO、报价分、提示词长度、默认参数 JSON |
| `generation_task` | 用户任务：状态、prompt、params JSON、报价、settlement_status、上游 task id、extras JSON |
| `generation_asset` | 产物 URL（只接受校验后的 http/https） |

管理员可以直接填写 API Key。明文只出现在这次写入请求里，服务端用 AES-GCM 存入 credential_ciphertext，主密钥来自 GENERATION_CREDENTIAL_ENCRYPTION_KEY（至少 32 字符，SHA-256 派生，不入库）。接口只返回 credentialConfigured，不返回明文或密文。apiKey 省略或 JSON null 表示不修改；显式空字符串表示清除已保存密钥。未配置主密钥时不能保存新密钥，已有环境变量方式继续可用。生产环境拒绝 dev/test 占位主密钥。

credential_env_name 仍然只能是 GENERATION_* 环境变量名，作为未保存密钥时的后备。两者同时存在时，已保存密钥优先，解密失败不会回退到环境变量。

保存供应商时按鉴权语义校验：NONE 不要求密钥；BEARER、HEADER、QUERY 必须有已保存密钥或符合 GENERATION_[A-Z0-9_]+ 的环境变量名；HEADER 还必须有 header 名；QUERY 还必须有参数名。ASYNC 必须同时有相对查询路径和 GET|POST|PUT|PATCH 查询方法。可选 JSON 字段仍保持原语义：请求体字段为 JSON null 时，创建写空、更新保留已存值；显式空字符串则清空。

出站 URL 默认只允许 HTTPS。生产配置 `app.generation.https-only` 的默认值是 `true`，环境变量 `GENERATION_HTTPS_ONLY` 未设置时也按 `true` 处理。本地 `dev` 与测试 profile 显式设为 `false`，以便使用本机 HTTP 假供应商；生产如需临时关闭必须显式设置 `GENERATION_HTTPS_ONLY=false`。

请求前会解析主机并拒绝环回、内网、链路本地、云元数据和保留地址。通用 HTTP 适配器、模型探测，以及 Sub2API 的提交、查询和视频下载，都连接这次解析得到的 IP，不再把主机名交给 JDK `HttpClient` 做第二次解析。HTTPS 仍用原始主机名做 SNI 和证书主机名校验，也不跟随重定向。Java 17 没有公开的 `HttpClient` DNS 钩子，所以这里直接使用已检查的 `InetAddress` 建连，没有新增 HTTP 依赖。

一次 DNS 应答里只要有任何一个被拒绝的地址，整次请求失败。最多尝试 8 个已通过检查的地址。`GENERATION_ALLOW_PRIVATE_ADDRESSES=true` 时仍固定连接地址，但不再拒绝内网地址，只用于本地 dev/test；生产默认关闭。用户配置的公网供应商仍然可以访问，这是供应商配置本身，不是到元数据或内网的重绑定。节点控制面和订阅网关仍使用 JDK `HttpClient`，它们的检查和实际连接之间的窗口没有在这次改动里消除。应用层也没有出网防火墙。

## API

前缀 `/api/v1`。失败体仍是 `{ error: { code, message, details } }`。

用户：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | /generation-models | 已启用模型，不含密钥/模板 |
| POST | /generation-tasks | 创建任务，支持 Idempotency-Key |
| GET | /generation-tasks | 我的任务分页 |
| GET | /generation-tasks/{id} | 详情（仅本人） |
| POST | /generation-tasks/{id}/cancel | 取消 |

管理端：

| 方法 | 路径 |
| --- | --- |
| GET/POST/PUT | /admin/generation-providers |
| GET/POST/PUT | /admin/generation-models |

用户自配置接口：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET/POST/PUT | /generation-providers | 用户私有 Provider 列表与兼容 CRUD |
| GET/PUT | /generation-providers/me | 当前用户的私有 Provider；API Key 只写入，不回显 |
| POST | /generation-providers/me/models/discover | 使用当前用户凭据探测 OpenAI-compatible /models |
| GET/POST | /generation-models/me | 查看/保存当前用户探测到的模型，用户模型价格固定为 0 |

generation_provider.owner_user_id IS NULL 表示管理员配置的全局默认 Provider；非空表示用户私有 Provider。用户模型只能挂在自己的 Provider 上，任务创建会同时校验模型所属 Provider，避免跨用户调用。用户自带凭据的第一期不接订单、钱包或计费扣款。

管理接口返回 `credentialEnvName` 和 `credentialConfigured`，**不返回密钥明文或密文**。

## Provider Adapter seam

`MediaProviderAdapter`：

- `buildSubmitRequest` / `buildQueryRequest` / `buildCancelRequest`
- `parseResponse`：只提取 mapping 中的 JSON Pointer
- `submit` / `query` / `cancel`

`GenericHttpMediaProviderAdapter`（`GENERIC_HTTP`）：

- 鉴权：`NONE` / `BEARER` / `HEADER` / `QUERY`
- 模式：`SYNC` 一次返回结果；`ASYNC` 先拿 `providerTaskId` 再 query
- 请求模板占位符：`{{prompt}}` `{{negativePrompt}}` `{{modelCode}}` `{{mediaType}}` `{{params}}`
- 未知上游字段进 `extras_json`，不直接变成业务状态
- 未配置 mapping 时状态为未映射，不会当成成功

`SUB2API_MEDIA`：

- Base URL 必须以 /v1 结尾。管理端创建时选择适配器，并设置 extraConfig.platform 为 openai 或 grok。
- 鉴权固定 Bearer。保存时拒绝其他鉴权方式；出站时即使配置被改成别的类型，也只发送 Authorization: Bearer。密钥优先使用已加密保存的 API Key，否则读取 GENERATION_* 环境变量，不回显。
- 管理 Provider 列表只返回经过白名单校验的 sub2Platform（openai 或 grok），不会回传整个 extra_config_json，避免自定义配置中的敏感字段被后台 API 暴露。编辑时平台变更由服务端合并到已有配置。
- 执行模式必须是 ASYNC，因为 Grok 视频需要轮询。OpenAI 与 Grok 图片实际走同步 POST /images/generations，一次返回后任务即为 SUCCEEDED，不再调用 /images/generations/async。Grok 视频仍是 POST /videos/generations，再 GET /videos/{request_id}。OpenAI 不提交视频。适配器使用这些固定路径，不读取管理端保存的提交/查询路径。
- 图片状态别名：processing、pending、in_progress 等视为运行中；completed、succeeded、success 视为成功。视频同样接受 done、succeeded、in_progress。
- Grok 视频会转发 image、image_url、images、reference_images 里的公开 HTTP(S) 引用，并把 image_url 规范成 Sub2API 需要的 url；私网、环回、元数据或不能解析的主机在发出请求前拒绝。未知/空轮询状态不会无限保持 RUNNING。
- 图片响应里的 b64_json 会解码并校验 png/jpeg/webp/gif 魔数，写入现有 app.upload.dir，generation_asset.url 只保存 /api/v1/uploads/{32位十六进制}.{扩展名}。base64、data URL 和原始响应都不写入 generation_asset 或 extras_json。若同时有可安全校验的绝对 HTTP(S) URL，则只保存该 URL，不落盘内联数据。单个图片响应最大 32MB，解码后最大 20MB；超出或类型不符时删除本次已写文件并失败。供应商同源的 /v1/videos/{id}/content 由后端携带 Bearer 下载，校验 mp4 魔数后写入 app.upload.dir，generation_asset.url 只保存 /api/v1/uploads/{32位十六进制}.mp4。密钥、上游 content 地址和视频字节都不进入浏览器或 extras。其它已通过安全校验的绝对视频 URL 仍原样保存。单个视频最大 32MB。


任务号占位符为 `{{taskNo}}`；也可在 `extra_config_json` 配置 `idempotencyHeader` 和/或 `idempotencyField`，把任务号作为上游幂等键。模型的 `default_params_json` 会在创建任务时与用户 `extraParams` 合并；同名参数由用户值覆盖模型默认值。用户参数只允许标量值，避免任意 JSON 注入。已确认的异步任务遇到上游 408/425/429/5xx 会保留 `RUNNING` 并等待下一次查询。

## 异步

- 创建后 XADD 到 Redis Stream（默认 `generation:tasks`）
- `GenerationTaskProcessor.process(taskId)` 可单测
- `GenerationTaskStreamWorker` 消费 Stream，并用 DB `next_run_at` 补偿
- 测试环境 `app.generation.worker-enabled=false`，且 Spring scheduling 关闭

Redis Stream 采用至少一次投递；DB 租约负责并发保护，旧消费者的异常回写不会覆盖新租约。Worker 可通过 Lettuce 原生 `XAUTOCLAIM` 定期回收超过 `reclaim-min-idle-ms` 的 pending 消息，每次最多处理 `reclaim-batch-size` 条，并用游标分批遍历。缺失/非法任务号或超过 `max-deliveries` 的毒消息会记录结构化日志并 ACK；处理异常不会 ACK，等待下一轮重试。该能力默认关闭，启用前仍需配合 Redis、Worker 和告警监控配置。

## 计价 seam

`GenerationSettlement` 第一期 `NoOpGenerationSettlement`：只把 `settlement_status` 记为 `QUOTED`，**不调用 wallet debit**。  
TODO：确认计费后接 reserve/capture/release。

## 前端

路由 `/studio`（需登录）。页面拆成：

- `GenerationTaskForm.vue`
- `GenerationTaskList.vue`

不向浏览器下发上游 Key。

## 仍需用户提供的真实 API 信息

在管理端写入供应商前，需要：

1. Base URL（https 优先）
2. 创建/查询/取消 path 与 HTTP method
3. 同步还是异步；异步时任务 id 字段路径
4. 鉴权：Bearer / Header 名 / Query 名，以及对应 `GENERATION_*` 环境变量
5. 请求体模板（我们字段如何映射到上游）
6. 响应 mapping：`providerTaskId`、`status`、`statusMap`、`assets`、`assetUrl`、错误字段
7. 成功/处理中/失败的上游状态值
8. 产物 URL 是否需要二次下载到本站（本期只存校验后的 URL）
9. 是否按次扣费、失败是否退款（本期故意不做）

示例 mapping（字段名需按真实协议替换）：

```json
{
  "providerTaskId": "/id",
  "status": "/status",
  "statusMap": {
    "queued": "RUNNING",
    "processing": "RUNNING",
    "succeeded": "SUCCEEDED",
    "failed": "FAILED"
  },
  "errorCode": "/error/code",
  "errorMessage": "/error/message",
  "assets": "/data",
  "assetUrl": "url"
}
```
