# 工程目录使用 frontend / backend / docker

当前仓库按根目录 `frontend/`、`backend/`、`docker/` 落地，不使用草案中的 `apps/web`、`apps/admin`、`apps/api`。前端采用一个 Vue 工程，商城和管理后台通过 `ShopLayout`、`AdminLayout` 及路由域隔离；除非另开架构决策，不拆成两个独立前端应用。

**Status:** accepted
