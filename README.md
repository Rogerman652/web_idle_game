# 斗破放置

首版通过网页操作角色，后续计划接入 QQ 群聊 Agent。

## 腾讯云个人测试

从 2026-12-13 起，代码推送到 [Rogerman652/-](https://github.com/Rogerman652/-)，由仓库所有者在服务器上手动部署。推送不会更新正在运行的服务。首次拉取请在原部署目录之外执行，保留现有凭据、数据库卷和备份。

```sh
git clone https://github.com/Rogerman652/-.git idle
# 后续在该工作副本中更新源码
git -C idle pull --ff-only
```

云测沿用 PostgreSQL 和测试配置，仅使用测试账号。通过公网 HTTP 访问 [云端试玩](http://101.33.205.133:8081/)（2026-12-13 起开放，安全组需放行 8081）。镜像要求、备份和验证见[个人云测](docs/10-部署与运维.md#腾讯云个人测试)，实际完成情况见[验收记录](docs/09-测试与验收.md)。

## 2026-12-12 方案总览

**2026-12-12 已批准 M1～M6 本地测试版。** 按下列方案开发，进度与实际测试结果见 08、09。仅使用测试数值，不部署正式环境。

| 实施顺序 | 本地范围 | 修改位置 |
| --- | --- | --- |
| 1 · 账号与建角 | 账号密码登录，单个恢复码找回。允许角色重名，同一玩家每个世界一角。初始空闲，默认活动为修炼。 | [玩法 §3.1](docs/01-游戏开发文档.md) · [建角示例](docs/05-接口设计.md) |
| 2 · 第一屏 | 登录、保存恢复码、建角、角色主页。先看角色摘要和操作，再看移动端如何折叠。 | [前端规范](docs/06-前端交互与UI规范.md) · [初始属性](docs/numerical/02-人物属性.md) |
| 3 · 开工范围 | 第一阶段 4 项任务，覆盖 8 个接口和 10 张表。先跑通退出、重登与恢复存档。 | [开发计划](docs/08-开发计划与进度.md) · [数据库](docs/04-数据库设计.md) · [决策](docs/11-技术决策记录.md) |
| 4 · 成长节奏 | 测试新角每分钟 66 修为，纯修炼 120 分钟触及首次大境界门槛，另需凝血草 20 株。 | [数值总览](docs/02-游戏数值设计.md) · [核心机制](docs/07-核心机制设计.md) |
| 5 · 资源与战斗 | 采药炼丹备战，挖矿加工打造铁剑，狩猎灰狼。背包不设格数上限，三件战斗装备分槽穿戴。 | [配方](docs/numerical/05-物品与配方.md) · [首战算例](docs/numerical/06-战斗与魔兽.md) · [装备](docs/numerical/07-装备与品质.md) |
| 6 · 交付条件 | 分次与整段收益一致，重复操作不多发，重启和备份恢复可复核。 | [验收用例](docs/09-测试与验收.md) · [部署与恢复](docs/10-部署与运维.md) |

test-v1～v5 开放至斗者后期。2026-12-16 起本地 test-v6 可手动突破斗师，修炼至斗师后期储备满，暂不开放大斗师。详见[斗师成长](docs/numerical/01-境界成长.md)。36 个阶段的曲线供试算，后续境界的测试材料不直接进入正式服。任务队列、QQ 群世界、交易和社交仍属后续版本。

本地 test-v7 沿用斗师上限，新增[永久感悟和同流派传承](docs/numerical/08-功法与斗技.md#test-v7-永久感悟和同流派传承)。旧档圆满功法自动生效，已学功法不补发传承经验。

[斗师平台期](docs/斗师平台期/01-魔兽狩猎与功法装备养成.md)（test-v8）沿用斗师上限，开放多目标狩猎、实战经验、悟道果与新版强化。仅供本地测试，生效时间及历史转换见[核心机制](docs/07-核心机制设计.md)。

本地 test-v9 自北京时间 2026-12-20 21:11 起按[阶差表](docs/numerical/04-生活技能.md#事项难度与跨阶加速)结算，新增[五阶采集制造和双路线炼丹](docs/numerical/05-物品与配方.md#test-v9-五阶生产2026-12-20)，保留斗师上限及历史配置。

本地 test-v10 设计从北京时间 2026-12-20 22:16 起开放至斗灵后期。斗师后期修为满即可进入[三处单人秘境](docs/numerical/11-秘境与淬体.md)，详见[验收记录](docs/09-测试与验收.md)。

本地 test-v11 自北京时间 2026-12-21 17:00 起按[秘境装备与破境试炼](docs/numerical/12-秘境装备与破境试炼.md)执行。战斗装备扩展至六部位。斗师圆满沿用原突破流程，大斗师前期可刷三元玄灵套，圆满后可挑战三元试炼塔。上限仍为斗灵后期。

本地开发可选[角色倍速与时间快进](docs/10-部署与运维.md#本地角色测试时钟)，默认关闭。在下方 dev 环境加载后、启动 Java 前执行 `$env:FM_TEST_CLOCK = 'true'`。登录后展开「开发者测试」。离线也会加速，快进会改变存档，建议使用测试角色。

## 项目文档

- [游戏开发文档](docs/01-游戏开发文档.md)
- [游戏数值设计](docs/02-游戏数值设计.md)
- [技术架构设计](docs/03-技术架构设计.md)
- [数据库设计](docs/04-数据库设计.md)
- [接口设计](docs/05-接口设计.md)
- [前端交互与UI规范](docs/06-前端交互与UI规范.md)
- [核心机制设计](docs/07-核心机制设计.md)
- [开发计划与进度](docs/08-开发计划与进度.md)
- [测试与验收](docs/09-测试与验收.md)
- [部署与运维](docs/10-部署与运维.md)
- [技术决策记录](docs/11-技术决策记录.md)
- [游戏美术资源规范](docs/13-游戏美术资源规范.md)

## 开发协作

- [AI 开发约束](AGENTS.md)

## 工程目录

- `backend/` 后端
- `frontend/` 前端
- `deploy/` 部署配置

## 本地开发

统一使用 Vue 3、Spring Boot、PostgreSQL 17、Flyway 和 MyBatis-Plus 标准链路。准备 JDK 21、Node.js 24、npm、Docker Compose 和 Linux 容器，详细配置见[部署与运维](docs/10-部署与运维.md)。

在项目根目录启动开发数据库并设置当前终端的 Java 环境变量：

```powershell
./deploy/local.ps1 init -Mode dev
./deploy/local.ps1 up -Mode dev
./deploy/local.ps1 env -Mode dev
./backend/mvnw.cmd -f backend/pom.xml spring-boot:run
```

在另一个终端启动前端开发服务：

```powershell
npm --prefix frontend install
npm --prefix frontend run dev
```

标准检查命令：

```powershell
./backend/mvnw.cmd -f backend/pom.xml test
npm --prefix frontend run typecheck
npm --prefix frontend test
npm --prefix frontend run build
```

需要在本机演练完整 Nginx、Java 和 PostgreSQL 编排时，执行 `./deploy/local.ps1 init -Mode demo` 和 `./deploy/local.ps1 up -Mode demo`，访问 [Compose 本地演练环境](http://localhost:8081/)。这里的 `demo` 是 Compose 模式名，仍使用 PostgreSQL 标准链路。验证范围见[测试记录](docs/09-测试与验收.md)。
