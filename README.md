# 昊食点餐系统

严格按 [点菜系统设计方案](docs/点菜系统设计方案.md) 推荐技术栈实现的多门店点餐与订单协作系统。

## 技术栈与目录

| 层级 | 实现 | 目录 |
|---|---|---|
| PC 管理后台/订单工作台 | Vue 3、TypeScript、Vite、Element Plus、Axios | `apps/pc-web` |
| Android 顾客端 | Kotlin、Jetpack Compose、Material 3 | `apps/android/customer-app` |
| Android 商家端 | Kotlin、Jetpack Compose、Material 3 | `apps/android/merchant-app` |
| Android 共享能力 | Retrofit、OkHttp、Kotlin Serialization | `apps/android/shared` |
| 后端 | Java 21、Spring Boot 3.5、Spring Security、Flyway | `apps/backend` |
| 数据库 | PostgreSQL 17、JSONB、事务与条件更新 | `docker-compose.yml` |
| 缓存/限流 | Redis 8 | `apps/backend/.../security` |
| 消息队列 | RabbitMQ 4、事务 Outbox、重试和死信 | `apps/backend/.../notification` |
| 实时通信 | WebSocket/STOMP 与 SSE | `apps/backend/.../notification` |
| 文件存储 | MinIO（S3 兼容） | `apps/backend/.../storage` |
| 部署入口 | Docker Compose、Nginx 反向代理 | `docker-compose.yml`、`infra/nginx` |

`legacy-node` 是开发前期行为参考版本，不参与正式构建、部署或验收。

## 已实现业务

- BCrypt 密码、JWT 访问令牌、数据库刷新会话、令牌轮换/撤销、RBAC 与租户/门店/处理组/本人数据范围。
- 门店、处理组、用户角色、分类展示时段、菜品、SKU 规格、门店价、上下架、售罄与批量状态的数据模型和管理 API。
- 菜谱草稿、步骤排序、媒体地址、不可变发布版本；订单保存菜品、SKU、价格和菜谱快照。
- 服务端计价、幂等下单、堂食/自取、订单时间线、顾客取消和管理员取消。
- 已发布工作流版本、优先级、分类/默认条件、多候选人、路由记录、分类拆单和管理员人工重路由。
- 数据库条件更新实现原子抢单，版本冲突、多工单状态聚合、异常上报与恢复。
- PostgreSQL 事务 Outbox、RabbitMQ JSON 事件、指数退避、死信、通知日志和人工重试。
- WebSocket/SSE 在线事件、B 端游标增量同步、Android 设备/推送令牌注册。
- MinIO 菜品图片/视频上传、类型和大小校验，并通过 `/api/assets/**` 提供跨端可访问的只读资源地址。
- PC 七模块后台；Compose 顾客菜单/购物车/订单；Compose 商家工单/菜谱/接单/完成/异常。

## 一键运行

需要 Docker Desktop。复制环境变量模板并替换生产密钥：

```powershell
Copy-Item .env.example .env
docker compose up -d --build
```

入口：

- PC 系统：<http://localhost>
- 健康检查：<http://localhost/actuator/health>
- RabbitMQ 管理台：<http://localhost:15672>（`haosky` / `.env` 中密码）
- MinIO 管理台：<http://localhost:9001>（`haosky` / `.env` 中密码）

## 本地开发

基础设施：

```powershell
docker compose up -d postgres redis rabbitmq minio
```

后端：

```powershell
cd apps/backend
$env:SERVER_PORT=8081
./mvnw.cmd spring-boot:run
```

PC Web：

```powershell
cd apps/pc-web
npm install
npm run dev
```

Vite 开发服务器会把 `/api` 和 `/actuator` 代理到 `8081`。

## Android 构建

仓库包含 Gradle Wrapper，`local.properties` 的 SDK 路径按本机调整：

```powershell
cd apps/android
./gradlew.bat :customer-app:assembleDebug :merchant-app:assembleDebug
./gradlew.bat :customer-app:lintDebug :merchant-app:lintDebug
```

产物：

- `apps/android/customer-app/build/outputs/apk/debug/customer-app-debug.apk`
- `apps/android/merchant-app/build/outputs/apk/debug/merchant-app-debug.apk`

模拟器默认通过 `http://10.0.2.2/` 访问 Docker 全栈入口。其他环境可在构建时传入 `-PapiBaseUrl=https://example.com/`；生产构建应使用 HTTPS 域名并关闭明文流量。

## 演示账号

| 身份 | 账号 | 密码 |
|---|---|---|
| 租户管理员 | `admin` | `admin123` |
| 后厨店铺管理员 | `xiaolin` | `demo123` |
| 后厨处理员 | `ajie` | `demo123` |
| 饮品台店铺管理员 | `zhoushifu` | `demo123` |
| 顾客 | `customer` | `demo123` |

## 测试与构建

```powershell
cd apps/backend
./mvnw.cmd test

cd ../pc-web
npm run build

cd ../android
./gradlew.bat :customer-app:assembleDebug :merchant-app:assembleDebug

cd ../..
docker compose config --quiet
docker compose build
```

后端集成测试使用 Testcontainers 启动独立 PostgreSQL，覆盖登录/RBAC、刷新令牌轮换与注销、Flyway、菜单、服务端计价、幂等下单、工作流路由、原子抢单、订单聚合、菜谱草稿发布、异常恢复、人工重路由、管理 CRUD 和审计。

## 生产要求

- 修改 `.env` 全部默认口令，JWT 密钥至少 32 字节；Nginx 配置正式证书并只开放 HTTPS。
- PostgreSQL、Redis、RabbitMQ 和 MinIO 数据卷纳入备份与监控；RabbitMQ 配置镜像队列和死信告警。
- Android `pushToken` 接入企业实际使用的厂商统一推送网关；推送仅作提醒，客户端仍以游标同步结果为准。
- MinIO 使用独立服务账号和桶策略；文件访问通过 CDN 或签名 URL。
- 生产环境关闭演示数据初始化，接入平台租户开通流程。
