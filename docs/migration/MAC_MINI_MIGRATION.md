# 从 Windows 笔记本迁移到 Mac mini

> 2026-11-13 补充：本页保留 11/4 代码/数据迁移流程；用户后来提供的运维文件和密钥已另行检查、受限归档，见 [原始资料恢复索引](../operations/original-materials-recovery.md)。不再将“原项目资料未提供”作为当前事实；运维资料恢复没有导入数据库/媒体、没有合并 SSH 配置，也不等于旧库升级或生产恢复验收。

日期：2026-11-04。迁移包保留当前项目代码、未提交修改、分支历史和项目 Skills，并按用户要求提供本地 MySQL、Redis、上传媒体及项目原 `.env` 的加密备份。登录仅指商城账号/会话，不迁移开发代理认证。目标机尚未执行恢复或业务验收。

## 1. 传输与恢复

将导出的 `ai-digital-marketplace-macmini-20261104.zip` 及同名 `.sha256` 校验文件复制到 Mac，例如 `~/Downloads/`。数据解密钥匙 `ai-digital-marketplace-macmini-20261104-data-recovery-key.txt` 放在包外，通过单独渠道保管和传输。使用 U 盘、局域网文件共享或个人存储传输即可。

在 Mac 终端执行（需要 Git、Python 3 和 `shasum`）：

```bash
cd ~/Downloads
shasum -a 256 -c ai-digital-marketplace-macmini-20261104.zip.sha256
unzip ai-digital-marketplace-macmini-20261104.zip
cd ai-digital-marketplace-macmini-20261104
bash restore-mac.sh "$HOME/Projects/ai-digital-marketplace"
cd "$HOME/Projects/ai-digital-marketplace"
git status --short --branch
git branch
```

脚本先检查包内 SHA-256，再从 bundle 克隆和恢复分支/远程引用，最后覆盖当前工作区快照。目标目录必须不存在，原来的未提交状态会保留；只对恢复目录中的 Shell 文件转换 CRLF → LF。不会自动安装软件、提交、推送、启动服务或覆盖全局 Agent 配置。

包内 `manifest.json` 记录 HEAD、分支、文件哈希、导出前状态及排除项。Git 的文件时间戳/CRLF 显示可能与 Windows 不同；应按逻辑 diff 和清单确认内容，不以全部文件 mtime 判断修改范围。

## 2. 工具链

- Docker 与 Compose 能在 Mac 正常运行，使用与芯片对应的版本。
- 完整容器构建使用仓库现有镜像：Node 22、Maven 3.9.9 / Java 17、MySQL 8.0、Redis 7 和 Nginx。
- 本机跑前端需 Node 22.12+ / npm（锁文件的 Vite 要求 `^20.19.0 || >=22.12.0`）；本机跑后端需 JDK 17 / Maven；节点脚本测试按 CI 使用 Python 3.11。
- Windows 的依赖目录、镜像、构建输出与本机 JDK 不需要复制。

```bash
git --version
python3 --version
docker version
docker compose version
```

Apple Silicon 的镜像拉取和构建要在 Mac 实测。不要默认强制 `linux/amd64`；只有出现可确认的平台错误后再处理。

## 3. 恢复原配置与登录文件

用户已明确要求保留项目原 `.env` 与商城登录数据。先按包根 `PRIVATE_CONFIG_RESTORE.md` 恢复；工具只写入项目原 `.env` 与派生的 `.env.mac-local`，已有目标会拒绝覆盖。私密载荷与数据库备份使用同一把包外钥匙；账号密码和服务端会话随 MySQL / Redis 保留。

```bash
cd ~/Downloads/ai-digital-marketplace-macmini-20261104
node restore-private-config.mjs \
  ai-digital-marketplace-macmini-20261104-private-config.aesgcm \
  /你的安全路径/ai-digital-marketplace-macmini-20261104-data-recovery-key.txt \
  "$HOME/Projects/ai-digital-marketplace"
cd "$HOME/Projects/ai-digital-marketplace"
docker compose --env-file .env.mac-local -f docker/docker-compose.yml config --quiet
docker compose --env-file .env.mac-local -f docker/docker-compose.yml build
```

这一步恢复配置和构建镜像，不启动后端。原 `.env` 按原始字节保留，本地副本沿用 JWT、数据库口令等值并关闭外部集成和 Worker。现在先执行包根 `DATA_RESTORE.md` 的数据恢复步骤；旧管理员密码仍由数据库保存，环境文件不会重置其密码。若源库存在 Provider 密文，不得重新生成其原加密主密钥。源数据版本与最新代码不同，先验证升级，再执行完整 `up -d`、`curl -f http://localhost:8088/api/v1/ping` 和页面验收。

## 4. 验证与继续开发

```bash
(cd frontend && npm ci && npm run build)
python3 infra/la02/run_tests.py
```

后端测试入口为 `(cd backend && mvn -B test)`，需要先读取各集成测试的 `DynamicPropertySource`，配置独立 MySQL schema / Redis。`MarketplaceFlowTest`、`NodeSubscriptionFlowTest`、`GenerationFlowTest` 的默认连接并不相同，不能直接把整套测试指向开发数据。CI 的旧参数也不能替代本地隔离配置。

若本机用 Maven 启动服务，Compose 的 `--env-file` 不会自动给 Maven 加载环境变量；需显式设置本地配置。`application-dev.yml` 也不会自动激活，需按需设置 `SPRING_PROFILES_ACTIVE=dev`。首次接手优先使用上面的完整 Compose 命令。

只用 Compose 构建不会跑后端测试。V21 曾在旧测试库留下失败记录；先在全新隔离库验证完整迁移，不删除旧历史，不执行 `down -v` 作为迁移步骤。

在 Codex / Claude Code 打开恢复后的目录，发送 [兼容说明](../AGENT_COMPATIBILITY.md) 中的接手指令。按用户要求不迁移代理认证或个人配置；插件和全局角色配置仍按需配置，不包含聊天历史。

## 5. 已要求保留的本机数据

本轮导出本地 MySQL、Redis 和 uploads，不连接生产数据库/服务器。不要删除笔记本原目录或数据卷，直到目标机验收完成。

- MySQL：另行做逻辑备份与恢复演练，保留 Flyway history，不能直接复制跨平台 Docker 数据目录。
- 媒体：代码声明的 `uploads_data:/app/uploads` 另行备份；数据库里的媒体地址不能替代文件本身。
- Provider 密文：通过安全渠道单独保留原 `GENERATION_CREDENTIAL_ENCRYPTION_KEY`，不能用新密钥直接解密旧数据。
- Redis：含刷新令牌、验证码和生成任务 Stream，Compose 未显式声明命名数据卷，现有容器实际挂匿名 `/data` 卷；备份使用 RDB，保留队列，不主动清空。到期 TTL 自然流逝，JWT 密钥已保留；浏览器本地令牌未导出，网页可能需要重新登录。
- 其他项目：`D:/claude/tizi`、Sub2API 资产及个人全局 Agent 设置不在此项目包中。

`infra/la02/remote/run_phase5.py`、`client_probe.py`、DOCX 生成器带 Windows 工具或绝对路径，不能直接当作 Mac 的运行入口。`infra/systemd/` 用于 Linux 远端。生产 Compose 还依赖 Linux 证书目录 `/etc/ssl/kizuhlab` 和 Compose 扩展标签，本地开发不要套用生产覆盖文件。
