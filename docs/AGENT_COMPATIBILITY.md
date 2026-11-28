# Agent 与机器兼容说明

- `AGENTS.md` 是共同项目规则；`CLAUDE.md` 使用 `@AGENTS.md` 并提供接手入口。
- 导出源为 Windows Codex desktop，目标为 macOS Mac mini。用户已确认同时使用 Codex 与 Claude Code，两个入口均已准备。
- 包含项目内 `.agents/skills/`、`.claude/skills/`、`.grok/skills/` 以及 `skills-lock.json`。这些目录被 Git 忽略，所以需要包内快照，单独克隆 Git 不会得到它们。
- 用户已明确登录迁移仅指商城项目：原 `.env` 私密导出，商城账号/密码哈希及服务端会话随 MySQL / Redis 保留。Codex / Claude 的认证文件、个人配置与 MCP 凭据全部排除。
- 不迁移完整全局配置、子代理 TOML、插件缓存、个人记忆数据库或聊天日志；开发工具和插件按需在目标机配置。
- 本次会话中的主代理/子代理编排规则不等同于仓库根 `AGENTS.md` 的内容；本机 Windows 全局角色配置不可直接用于 Mac。缺少相同角色时应先核对目标机可用能力，不能声称已经迁移这些角色。
- 不自动覆盖目标机器的任何现有配置。代码恢复脚本只新建不存在的项目目录，私密恢复器遇到已有目标文件会在写入前停止。
- Git bundle 包含本地分支、标签与已记录远程引用，不包含远程认证配置、reflog、stash、hooks 或旧 worktree 元数据。本轮 stash 数量见导出清单；如不为空，需另行处理。
- Mac 不使用 `D:/...` 或 `C:/...` 路径。现有文档中的这类路径仅作历史证据，关联 `tizi`、`sub2api` 等仓库不在本包内。
- Docker 镜像在目标 Mac 重新构建，不搬运 Windows 镜像层、`node_modules`、`target` 或 `dist`。ARM64 镜像可用性以目标机实际拉取和构建结果为准，本轮未声称完成 ARM 验证。

目标代理的接手指令：

```text
使用 agent-cross-handoff 接手当前项目。先读 AGENTS.md、docs/AI_AGENT_HANDOFF.md、docs/PROJECT_STATUS.md、docs/BUGS_AND_REGRESSIONS.md、docs/migration/MAC_MINI_MIGRATION.md 和 docs/operations/项目维护手册.md。核验 Git 状态与 Mac 工具链，保留全部未提交修改，先输出恢复检查结果与继续计划。
```

未安装该技能时，直接按上述文档接手，不必为读取项目等待安装。
