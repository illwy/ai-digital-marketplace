# AI Agent Handoff

## 当前接手入口

先读 [项目文档索引](文档索引.md)、[项目状态](PROJECT_STATUS.md)、[问题与回归](BUGS_AND_REGRESSIONS.md) 和 [当前服务器接入基线](operations/current-access-baseline.md)。OVH API 中转的 SSH 接入已由用户验证，Bitwarden 副本尚未建立；不要把旧巡检中的 SSH 失败当作当前阻断，也不要将能登录视为已部署。当前源码是一个 Vue 应用（用户端/管理端多布局）+ Spring Boot 模块化单体；旧的“两套 Vue 应用”方案已被 ADR 0005 取代。本文下方的 2026-11-04 迁移快照和检查清单保留为历史接手证据，不要当作尚未完成的当前任务。

## 2026-11-13 原始运维资料补充

用户补交的 operations 加密资料和 tizi 原项目已在仓库外受限归档；接手先读 [原始资料恢复索引](operations/original-materials-recovery.md) 和 [节点发放规则与兼容性边界](operations/node-subscription-policy.md)。ZIP 外部 SHA-256 匹配、认证解密成功；内层 42 文件中 41 匹配，`PRIVATE_INDEX.json` 不匹配且已隔离。已找回商城/LA02 SSH 密钥、历史面板/订阅/Tunnel 配置，但没有合并本机 SSH、连接服务器或验证当前有效性。以下 11/4 内容保留为代码迁移快照，不代表运维资料仍未提供，也不代表全部业务/生产验收已完成。

更新日期：2026-11-04（Asia/Shanghai）。本轮准备迁移，没有修改业务架构或部署服务。

## Source and destination

- Source agent: Codex desktop。
- Destination agent: Codex 和 Claude Code（用户已确认两者都用）。
- Source OS: Windows；PowerShell；Git 2.39.1.windows.1。
- Destination OS: macOS / Mac mini；芯片型号、工具链和登录状态待目标机检查。
- Repository: `ai-digital-marketplace`，原路径 `D:/claude/ai-digital-marketplace`。
- 当前接手 checkout：`archive/phase1-release-20261109`；工作区在 2026-11-15 核对时有 227 项 dirty 状态，必须保留，不能用 clean clone 覆盖。
- Last verified commit: `81eaa6f839afc6a1e21bcdc88e4cf69367833275`；这是历史基线，不代表当前工作区完整内容。
- 导出前 `main` 比本地记录的 `origin/main` 多 1 个提交；本轮未联网 fetch，不能据此判断远程实时状态。

## Current project goal

AI 数字商品自动售卖平台；保留已确认的 Vue 3 / TypeScript、Spring Boot 3 / Java 17、MyBatis Plus、MySQL 8、Redis、Docker 架构。工程目录为 `frontend/`、`backend/`、`docker/`，金额整数分，订单表名 `orders`。

## Current state

- 四阶段 MVP 已有实现；当前工作区还包含生成工作台、用户自带 Provider、节点开通/发布、生命周期任务及交易一致性整改。
- 源机器存在大量未提交修改和新文件，尤其是 `generation/` 与 V8–V22 期间新增的迁移；不能仅克隆远程仓库接手。
- Git 有 `main`、`master`、`integrate-tizi-infra`、`ui-redesign` 四个本地分支。另两个工作树在检查时均干净，迁移保留分支，不重建 Windows 工作树路径。
- 现状与待办以 [项目状态](PROJECT_STATUS.md)、[问题清单](BUGS_AND_REGRESSIONS.md)、[维护手册](operations/项目维护手册.md) 为准。

## Recent changes

- 历史基线 HEAD 为邮箱注册验证码提交；当前 checkout 仍包含大量后续工作区修改。已有生产上线记录不能仅凭未提交状态否定，当前代码不能仅按该 commit 重建。
- 本轮只新增接手说明、Mac 恢复手册和 `CLAUDE.md`，并在 `AGENTS.md` 添加接手入口。
- 迁移包包含 Git bundle、当前工作区快照、项目内 Skills、逐文件 SHA-256 清单和恢复脚本；用户另已要求迁移本地 MySQL、Redis 与上传媒体，数据单独加密，解密钥匙放在包外。不提交或推送这些文件。
- 用户明确要求仅迁移项目 `.env` 与商城登录相关数据：原 `.env` 和本地运行副本进入独立私密载荷，恢复说明见包根 `PRIVATE_CONFIG_RESTORE.md`。账号/密码哈希在 MySQL，会话在 Redis；不迁移 Codex / Claude 的认证或个人配置。

## Known bugs and regressions

参见 [问题与回归](BUGS_AND_REGRESSIONS.md)。V21 曾留下 failed Flyway history；全套数据库回归、节点真实竞态和部分安全整改仍待验收。本轮不将历史测试结果记为新测试结果。

## Build, run, and test commands

完整命令与隔离环境说明见 [Mac 迁移手册](migration/MAC_MINI_MIGRATION.md)。现有入口：

```bash
docker compose --env-file .env -f docker/docker-compose.yml up --build -d
(cd frontend && npm ci && npm run build)
(cd backend && mvn -B test)
python3 infra/la02/run_tests.py
```

后端测试前必须配置独立测试 MySQL/Redis；不能直接使用上述开发库或生产配置执行全套测试。构建后端镜像时跳过了测试，镜像构建成功不代表测试通过。

## High-risk files

- `backend/src/main/resources/db/migration/`：现有迁移和 Flyway 历史不能随意重写或 repair。
- `backend/.../order/`、`payment/`、`wallet/`、`inventory/`：金额、幂等、库存和支付一致性。
- `backend/.../node/`、`identity/application/UserLifecycleJob*`、`infra/`：外部节点权益与控制面写入。
- `backend/.../generation/`：供应商密钥、出站连接、产物与后台任务。
- 原 `.env` 仅在私密载荷中加密保留；原始 Docker volumes 不复制。MySQL 逻辑备份、Redis RDB 和 uploads 位于单独加密的数据载荷。若有加密 Provider 凭据，必须保留对应原加密主密钥。

## Do-not-do list

- 不用 JPA 替换 MyBatis Plus；不未经确认调整架构、账本或节点写入边界。
- 不覆盖当前未提交工作，不把只克隆 HEAD 当作完整迁移。
- 明文凭据不进入 Git 或公开快照。本次仅按用户明确授权加密保留项目 `.env`；不迁移 Codex / Claude 认证、个人配置、私钥、原始聊天/记忆数据库、浏览器快照或完整全局 Agent 目录。
- 不执行 `docker compose down -v`、删库或清空 Flyway history 来绕过迁移失败。
- 不运行 `infra/` 远程运维脚本或连接真实供应商/节点完成所谓迁移验证。

## Next recommended task

先在 Mac 恢复包并核验 SHA-256、分支和工作区，再按包根 `PRIVATE_CONFIG_RESTORE.md` 恢复私密配置，读取 `DATA_RESTORE.md`，将旧数据导入全新的本地卷。保留源 Flyway history，先在独立测试副本验证最新迁移，再决定启动当前后端；根据维护手册确定下一项功能工作。

## Verification checklist

- [ ] 恢复脚本成功，HEAD 与四个本地分支匹配清单。
- [ ] 快照和未提交新文件均保留，项目 Skills 可读。
- [ ] 项目原 `.env` 解密恢复；先使用关闭外部集成的 `.env.mac-local` 验收，不直接启动真实外部任务；商城使用原账号密码登录。
- [ ] Mac 的 Docker 构建、ping、前端页面验收通过。
- [ ] 独立测试库完成完整迁移和相关回归，记录实际测试结果。

这些是目标机待验收项，不能从笔记本打包成功推断已经完成。
