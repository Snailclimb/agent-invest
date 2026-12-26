# AgentInvest — AI 驱动的 A 股研究辅助系统

## 项目定位

AgentInvest 是基于 Java 25、Spring Boot 和 AgentScope Java 的多智能体工程实践项目。它把行情、财务、新闻、研报和舆情接入角色工具，通过受控流水线或多模型辩论形成研究结论，并保存过程与证据，供后续交易日复盘。

项目用于个人学习、演示和研究辅助。模型输出不构成已经验证有效的交易策略；项目不承诺真实投资收益、生产用户规模或第三方数据的商业使用授权。

## 已实现能力

- **角色协作**：研究员先分析，技术与舆情分析师受控并发；研究员结论存在且至少一个补充角色有结论时，投资经理再综合。另支持固定 Provider 的多模型辩论。
- **模型接入**：多供应商配置、角色路由、调用前健康兜底、熔断、重试、限流、并发隔离，以及 token 用量和费用估算记录。
- **过程展示**：AgentScope 2.x `streamEvents(...)` 转为 SSE，区分角色失败与整次会话失败，保存工具证据快照。
- **可配置能力**：数据库 Prompt 版本、动态 Skill、MCP 逐工具授权；MCP 撤权在后续权限检查时生效，敏感配置加密落库。
- **行情与研究**：行情和 K 线缓存、数据源故障转移、财务指标、股东集中度、研报、新闻与股吧舆情。
- **监控与通知**：自选股、价格和技术预警、历史回测共用条件 Evaluator，定时扫描申请 Redis lease，按用户渠道配置分发通知。
- **系统监控**：管理员在 `/system/monitor` 查看 PostgreSQL/Redis、数据服务与来源、后台任务、AI 调用和应用资源；业务统计默认最近 15 分钟，仅当前实例，未观测和过期状态显式显示。读取快照不触发外部抓取或模型调用。
- **历史复盘**：结构化观点提取、按后续日 K 数量延期验证、方向与价位触达记录、标的参考价收益、同截止日基准区间收益与比较口径标记。

## 当前边界

| 能力 | 当前实现与限制 |
|---|---|
| 运行中会话 | 保存在本机内存；完成事件在终态和输出提交后发送。未建连 CREATED 默认 60 秒后由定时任务收敛为 FAILED/START_TIMEOUT。支持所有者取消本实例的未开始、排队中或运行中会话；崩溃遗留 RUNNING 由超时回收。业务任务断点续跑与跨实例接管暂未支持。 |
| SSE | 首次建连和断线恢复均使用 30 秒一次性 ticket，恢复凭证绑定会话及游标且不能用于启动任务。单实例运行期间支持断线、刷新和多标签页续看；事件缓存有数量、字符数与时间上限，超出范围明确提示，已完成会话回读持久结果。没有进程重启后的任务恢复或跨实例接管。 |
| AgentStateStore | 持久化 AgentScope runtime state，不等于业务会话恢复。 |
| 记忆 | 按用户和股票召回已通过声明字段核验的历史模型观点与摘录；未知、冲突或提取不完整的来源不注入。默认按时间召回；向量开关默认关闭，embedding 为教学占位。 |
| 结论可信度 | 保存工具证据；核对结构化声明的现价、涨跌幅、PE 及参考价。事实冲突、缺失角色、证据不足或提取不完整时，不采纳结构化动作和置信度，保留模型原文。历史记录不追溯标记为已核验；未做全文数字核验，也不证明预测有效。 |
| 分析验证 | 按个股第 N 根日 K 对齐基准截止日。参考报价与日线时点、复权基础尚未证实一致，当前新结果的严格超额收益为空；旧结果只标记旧口径，不静默重算。不模拟成交、仓位、手续费、滑点或止盈止损执行顺序。 |
| 次数准入 | 股票分析和快讯 AI 解读共享用户每分钟、每日次数。Redis 异常时拒绝新请求；该额度不是 token 或金额硬预算。 |
| 执行预算 | 股票会话共享截止时间、模型尝试与工具请求预算；并发角色原子预占，耗尽后停止批准新调用并取消事件流等待。同步 I/O 不保证立即停止，供应商费用不保证封顶。 |
| 数据来源 | 依赖外部爬虫与第三方服务；缓存、限流和故障转移不能保证上游始终可用。 |
| 质量保障 | CI 执行现有测试、SpotBugs 与前端构建；尚无覆盖率门禁、真实模型全链路发布门禁或生产压测结论。 |

## 架构与目录

模块依赖方向：`web → service → agent → data → common`。

```text
Vue 前端（3000）
  └─ HTTP / SSE → Web API（8888）
       └─ 业务服务：分析、策略、预警、通知、MCP、Skill
            └─ AgentScope：流水线 / 辩论 / 模型路由 / runtime state
                 └─ MarketDataService：行情、K 线、财务与资讯
                      └─ stock-crawler / 第三方服务

PostgreSQL：业务历史、配置、观点与验证任务
Redis：缓存、准入计数、租约、runtime state 等
Caffeine：进程内缓存
```

| 目录 | 职责 |
|---|---|
| `agent-invest-common/` | 统一响应、异常、安全与通用工具 |
| `agent-invest-data/` | 行情门面、行情/K 线缓存、数据源健康、上游访问治理 |
| `agent-invest-agent/` | 角色执行、流水线与辩论、模型接入、Prompt 与记忆持久化适配 |
| `agent-invest-service/` | 分析准入与历史、验证、预警、通知、策略、自选股、MCP、Skill 和工具实现 |
| `agent-invest-web/` | Controller、Form/VO、SSE、认证配置与 Flyway 迁移 |
| `agent-invest-frontend/` | Vue 页面、组件、按模块组织的 API 和前端单元测试 |
| `.github/workflows/` | 后端及前端 CI |
| `CODE_QUALITY.md` | 检查命令、CI 依赖来源与验证边界 |

数据库结构以 [Flyway 迁移](agent-invest-web/src/main/resources/db/migration/) 为准。Docker 初始化脚本只准备扩展，业务建表和升级由后端启动时的 Flyway 执行。

## Agent 与工具

| 角色 | 默认内置数据工具 |
|---|---|
| 研究员 | 行情、研报、新闻搜索、财务指标、股东集中度 |
| 技术分析师 | 行情、K 线、技术指标 |
| 舆情分析师 | 股吧舆情、热门评论、行情 |
| 投资经理 | 综合上游结论、持仓和记忆；不直接查询行情工具 |

内置模型接口包括 `get_stock_quote`、`get_kline_data`、`get_technical_indicators`、`get_financial_indicators`、`get_shareholder_concentration`、`get_research_reports`、`search_stock_news`、`get_stock_sentiment` 和 `get_stock_guba_hot_comments`。实现见 [tool 目录](agent-invest-service/src/main/java/com/agentinvest/tool/)。

工具通过 `@AgentToolBinding → SpringToolRegistrationAdapter → AgentScopeToolkitFactory` 注册；MCP 工具按本地白名单授权，动态 Skill 通过 runtime 配置加载。工具参数在边界执行白名单校验，外部内容标注为不可信数据；这些措施不代表已消除提示注入风险。

补充角色并发度和共享阶段超时由 `app.agent.supplemental` 配置，默认并发 2、阶段超时 8 分钟。超时取消和迟到结果保护不等于供应商侧停止计费。

## 技术栈

- 后端：JDK 25（不启用 preview）、Spring Boot 4.1.3、AgentScope Java 2.x、MyBatis-Plus、PostgreSQL、Redis、Caffeine、Sa-Token、Resilience4j、Micrometer。
- 行情：外部 `stock-crawler` 模块、OkHttp、ta4j。
- 前端：Vue、Vite、Element Plus、Pinia、Vue Router、Axios、lightweight-charts。
- 构建：仓库 Maven Wrapper（Maven 3.9.x）和 pnpm。

准确依赖版本见 [pom.xml](pom.xml)、[package.json](agent-invest-frontend/package.json) 和锁文件，避免文档中的版本表与代码漂移。

## 本地运行

### 环境与爬虫依赖

需要 JDK 25、Node.js 22.12–22.x 或 24+（推荐 24）、Docker 与 Docker Compose。pnpm 版本以 `agent-invest-frontend/package.json` 的 `packageManager` 为准。后端构建请使用 `./mvnw`，JDK/Maven 版本由 Enforcer 校验。

克隆仓库并启用[提交前敏感信息检查与提交消息检查](.githooks/README.md)，需要 Python 3 和 Perl。

```bash
git clone https://github.com/Snailclimb/agent-invest.git
cd agent-invest
git config core.hooksPath .githooks
```

`com.stock:stock-crawler:1.0-SNAPSHOT` 源码在独立仓库，首次运行前必须安装。下面固定到 CI 使用的公开提交，避免依赖本机遗留 JAR：

```bash
# 在 AgentInvest 根目录执行；.ci-deps 已被忽略
git clone https://github.com/xiaojin99/a-stock-crawler.git .ci-deps/a-stock-crawler
git -C .ci-deps/a-stock-crawler checkout 561768fe07273c6d55e5de9187143fe5127f0cca
./mvnw -f .ci-deps/a-stock-crawler/pom.xml -pl stock-crawler -am install -DskipTests
```

已有独立爬虫源码时，也可以用 `./mvnw -f /你的路径/a-stock-crawler/pom.xml -pl stock-crawler -am install` 安装本地改动。爬虫 JAR 更新后必须重启 AgentInvest 后端；运行中的 JVM 不会自动加载新 JAR。

### 配置与启动

```bash
cp .env.example .env
```

编辑 `.env`，设置 `DB_PASSWORD`、`REDIS_PASSWORD`、`APP_SECURITY_ENCRYPTION_KEY` 和要使用的模型/搜索 API Key。系统环境变量优先于 `.env`；模型也可通过界面配置。不要提交真实凭据。

首次启动前，请在 `.env` 中设置 `APP_BOOTSTRAP_ADMIN_PASSWORD`。请使用独立口令，至少 12 个字符且不超过 72 个 UTF-8 字节。使用 `admin` 登录成功后即可从 `.env` 移除该项。请妥善保存 `APP_SECURITY_ENCRYPTION_KEY`，直接更换会导致已有加密配置无法读取。

```bash
# 启动 PostgreSQL、Redis、后端和前端
./scripts/dev.sh start

# 查看地址、状态及日志
./scripts/dev.sh status
./scripts/dev.sh logs

# 停止，保留数据卷
./scripts/dev.sh stop
```

对应 Make 目标为 `make dev-start`、`make dev-status`、`make dev-restart`、`make dev-stop`。日志和进程状态位于 `.dev/`。默认会安装当前内部 Maven 模块，确认依赖模块未变更时可用 `DEV_SKIP_COMPILE=1 ./scripts/dev.sh start` 跳过。

分别启动时：

```bash
docker compose up -d
make backend-run
```

另开终端启动前端：

```bash
cd agent-invest-frontend
pnpm install --frozen-lockfile
pnpm dev
```

默认地址：前端 `http://127.0.0.1:3000`，后端 `http://127.0.0.1:8888`，PostgreSQL 5432，Redis 6379。

`make backend-run` 先安装内部依赖，再运行 Web 模块。不要使用 `./mvnw -pl agent-invest-web -am spring-boot:run`，它会尝试在没有入口类的根项目执行启动目标。

Compose 只向本机回环地址映射 PostgreSQL 和 Redis 端口。请为两个服务分别设置独立口令。

## 接口与页面索引

Controller 是接口契约的真源，见 [controller 目录](agent-invest-web/src/main/java/com/agentinvest/controller/)。

| 入口 | 用途与鉴权边界 |
|---|---|
| `/api/auth/*` | 登录、注册和当前用户；具体公开端点见 `SaTokenConfig` |
| `GET /api/market/*` | 行情、K 线、指标、资讯及财务等能力；要求登录，共享行情入口读取额度 |
| `POST /api/market/news/analyze` | 登录后快讯 AI 解读，计入共享分析次数 |
| `POST /api/analysis/initiate` | 登录后创建分析会话并获取 ticket，计入共享分析次数 |
| `GET /api/analysis/stream/{meetingId}?ticket=...` | 消耗一次性 ticket 后建立 SSE 并启动任务 |
| `POST /api/analysis/session/{meetingId}/resume?after=...` | 登录后校验归属，返回恢复 ticket 或已提交终态结果；不扣分析次数 |
| `GET /api/analysis/stream/{meetingId}/resume?ticket=...&after=...` | 消耗绑定会话及游标的一次性恢复 ticket，只订阅，不启动任务 |
| `/api/analysis/*` 其他入口 | 登录后查询会话、历史、证据或导出报告，并校验用户数据边界 |
| 策略、Skill、MCP、自选股、预警和通知接口 | 登录后按所有权与权限处理；验证手工补跑限制为管理员 |

`/api/market/**`（含 GET、HEAD 和快讯 AI 解读入口）要求登录，并共享每用户行情入口额度。首次请求开启 60 秒窗口，默认 240 次；缓存命中也计次，超限返回 `Result.code=429`。Redis 故障、计数损坏或缺少过期时间时返回 `Result.code=503`，不进入行情 Controller。OPTIONS 预检不扣次数，SSE 仍由 ticket 验证。

通过 `APP_MARKET_ACCESS_REQUESTS_PER_MINUTE` 调整额度，必须大于 0。不同用户独立计数，多实例共用同一个 Redis 计数；拒绝请求不延长窗口。指标 `agentinvest.market.admission` 使用 `accepted`、`limited`、`unavailable` 三种结果标签。快讯 AI 解读还需通过原有分析次数准入。

此限制只覆盖行情 HTTP 入口，不对内部工具调用和后台任务计次，也不是上游总调用量或全局并发硬限制。公开注册、多账号和窗口边界突发仍需网关及上游访问保护；爬虫数据源仍没有商业授权或 SLA 承诺。

| 路由 | 页面 |
|---|---|
| `/` | 市场总览 |
| `/research` | 个股研究、K 线与 Agent 讨论 |
| `/portfolio` | 持仓与自选股 |
| `/strategy` | 策略与 Prompt 配置 |
| `/skill` | Skill 管理 |
| `/history` | 历史分析、证据与验证状态 |
| `/analysis-review/:stockCode` | 个股分析复盘 |
| `/alerts` | 预警管理 |
| `/news` | 市场快讯与 AI 解读 |
| `/login` | 登录与注册 |

## 分析次数准入

`AnalysisAdmissionService` 为股票分析和快讯 AI 解读提供共享的用户次数额度。默认每个自然分钟 10 次、每天 200 次；日期按应用实例时区划分，多实例应保持相同时区。

Redis Lua 脚本原子检查两项额度、扣减并设置过期时间。超限返回 `Result.code=429`；Redis 异常、计数损坏或未知返回值返回 `Result.code=503`，不会启动新的分析。响应沿用项目的 `Result` 业务码约定。

准入后即消耗一次额度，即使后续分析失败或 ticket 未使用也不退款；被拒绝的请求不增加次数。沿用旧版计数 key，升级不重置当天已使用次数。模型内部多轮、重试和工具调用不逐次扣减此额度，因此它不能替代 token/金额预算。

| 环境变量 | 默认值 | 用途 |
|---|---|---|
| `APP_ANALYSIS_RATE_LIMIT_PER_MINUTE` | `10` | 每用户每分钟准入次数，必须大于 0 |
| `APP_ANALYSIS_DAILY_BUDGET_MAX_CALLS` | `200` | 每用户每日准入次数，必须大于 0 |
| `APP_SECURITY_ENCRYPTION_KEY` | 无 | 敏感配置加密密钥 |
| `DB_HOST` / `DB_PORT` / `DB_NAME` | `localhost` / `5432` / `agentinvest` | PostgreSQL 连接 |
| `DB_USER` / `DB_PASSWORD` | 用户名见 `.env.example`，密码必填 | PostgreSQL 凭据 |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Redis 连接 |
| `DEEPSEEK_API_KEY` / `GLM_API_KEY` / `OPENAI_API_KEY` | 无 | 所使用模型的凭据 |
| `BOCHA_API_KEY` / `TAVILY_API_KEY` / `DEEPSEEK_SEARCH_API_KEY` | 无 | 所选网页搜索服务的凭据，也可在「全局设置 → 搜索配置」填写 |

准入指标为 `agentinvest.analysis.admission`，按 `accepted`、`minute_limit`、`daily_limit`、`unavailable` 记录结果，不使用用户 ID 作为指标标签。Actuator 默认暴露 `health`、`info`、`metrics`、`prometheus`。

## 取消分析

研究页可取消当前分析。登录用户通过 `POST /api/analysis/session/{meetingId}/cancel` 操作自己的会话。取消和完成竞争同一持久化终态，重复请求返回已保存的终态。取消提交后，SSE 向所有订阅者发送 `session-cancelled`，历史和续看均显示 `CANCELLED`。已保存的角色输出和工具证据保留，页面已接收的流式片段在当前视图保留。

排队中的任务会释放队列位置。执行中的任务停止批准新模型和工具调用并取消受预算保护的流式等待；已发出的同步 I/O 仍由各自超时约束。准入次数沿用扣次规则。取消终态不会启动观点验证、写入决策记忆或发送失败通知。取消次数通过 `agentinvest.analysis.cancellations` 记录。

## 分析断线续看

客户端按事件序号去重，发现序号缺口时从最后连续游标恢复；带序号的合法重复文本仍保留。正文、角色状态和游标一起保存到本地缓存，刷新时先确认服务端会话状态。旧缓存没有游标时从零重放，不把残稿与全量重放直接拼接。

恢复使用普通鉴权接口领取 30 秒一次性凭证，再建立原生 EventSource。凭证绑定会话和游标，并与首次启动凭证隔离。恢复不会再次准入、领取运行状态或提交执行器；两个页面独立订阅，关闭一个页面不取消后台任务。完成或失败已经落库时，恢复接口直接返回该会话的持久结果，即使内存会话已清理也能读取。

| 配置 | 默认值 | 说明 |
|---|---|---|
| `app.analysis.replay.max-events` | `2048` | 每会话最多保留事件数 |
| `app.analysis.replay.max-characters` | `2000000` | 每会话保留正文、推理、部分输出和工具文本的字符总数上限 |
| `app.analysis.replay.retention` | `15m` | 事件可补发时长；发布或恢复时检查，内存对象仍由会话清理回收 |

任一缓存限制触发后淘汰最旧事件；过期游标返回 `Result.code=3006`。凭证签发后发生淘汰，则通过 `stream-unavailable` 事件告知客户端。无法完整恢复时保留已显示内容并提示查看分析记录，不静默跳过片段。无新增有效事件的连续恢复最多尝试 6 次，指数退避最多 5 秒；鉴权失败、无会话和过期游标立即停止重试。恢复终态时以数据库为准，不重新执行 Agent。

设置 JDK 25 的 `JAVA_HOME` 后，可运行 `./scripts/test-analysis-resume.sh` 执行隔离 HTTP 与三视口浏览器验收；需要本机 Chrome 及可导入的 Playwright（也可通过 `PLAYWRIGHT_MODULE` 指定模块路径）。脚本仅使用空闲的 18888/3001 端口，并在退出时关闭自身测试进程。

这项能力限定在单实例进程持续运行期间，不是 Agent 断点续跑。同步 SSE 发送仍受客户端读速影响，没有慢消费者隔离保证。浏览器与 HTTP 验收入口为 `agent-invest-frontend/tests/browser/analysis-resume-live-acceptance.mjs`，后端隔离夹具为 `agent-invest-web/src/test/java/com/agentinvest/fixture/AnalysisResumeHttpFixture.java`；夹具运行真实 MVC、鉴权、SSE 和执行生命周期，Agent 输出与持久化受控，不连接真实模型或用户数据库。

## 股票分析实例容量

SSE 建连并成功领取会话后，`AnalysisTaskExecutor` 使用独立有界执行器承接股票分析。默认同时执行 2 个会话、最多排队 4 个，排队等待不超过 30 秒；这些是可调整的保护值，尚未经真实 Provider 容量压测。运行槽覆盖编排、终态提交和后处理，因此慢后处理仍占用槽位。排队中的持久化状态沿用 RUNNING，startedAt 包含等待时间，不新增 QUEUED 状态。

| 环境变量 | 默认值 | 约束 |
|---|---|---|
| `APP_ANALYSIS_MAX_CONCURRENT` | `2` | 实例级股票分析运行槽，1—64 |
| `APP_ANALYSIS_QUEUE_CAPACITY` | `4` | 等待任务数，0—1000；0 表示不排队 |
| `APP_ANALYSIS_QUEUE_TIMEOUT` | `30s` | 从提交到获准执行的最长等待，必须大于 0、不超过 1h |

队列满、排队超时、执行器停止分别保存 `outputs.failureCode=ANALYSIS_CAPACITY_FULL / ANALYSIS_QUEUE_TIMEOUT / ANALYSIS_EXECUTOR_STOPPED`，先提交 FAILED，再发送现有 `session-error` 并清理订阅和 MCP 会话缓存。开始执行与排队超时只允许一个分支获胜；超时后移除排队任务，不会迟到启动模型。客户端断连不取消这些限制。沿用 initiate 扣次且不退款的规则，容量拒绝不是入口次数准入拒绝。

正常关闭时在 Spring 生命周期停止阶段处理未开始的任务，并中断运行线程、限时等待退出；进程崩溃或不响应中断的外部调用不具备恢复保证。排队期限控制能否进入编排，失败状态提交仍受数据库可用性和回调耗时影响。新增指标 `agentinvest.analysis.capacity.running / queued / rejections / wait.duration / execution.duration`；标签仅含有限的原因或结果，不含会话和用户 ID。

本限制不包含快讯 AI 解读、CREATED 会话数和后台预热任务，也不是跨实例配额或股票会话的模型/工具次数预算。

## 股票会话共享执行预算

会话取得运行槽后创建独占的 `AnalysisExecutionBudget`，在 `AnalysisContext` 中显式传递；研究员、并行补充角色、投资经理、辩手及研报检索词生成共享同一对象。排队时间由容量配置单独控制，预算从编排开始计时，到终态提交前封闭，不包含终态数据库事务和完成后处理。持续收到流式增量不会延长截止时间。

| 环境变量 | 默认值 | 含义 |
|---|---|---|
| `APP_ANALYSIS_BUDGET_TIMEOUT` | `12m` | 执行授权和事件流等待的总期限，大于 0、不超过 1h |
| `APP_ANALYSIS_MAX_MODEL_CALLS` | `96` | 模型尝试预占数，1—10000，含首响应前重试 |
| `APP_ANALYSIS_MAX_TOOL_CALLS` | `128` | AgentScope 工具请求预占数，1—10000，含 Skill/MCP 请求 |

模型在进入韧性准入前预占，因此熔断、限流或隔离仓拒绝也不退还预算；这个计数不等于供应商实际收到的 HTTP 次数。工具按 SDK 派发批次整体预占，额度不足时整批不执行；之后因权限、参数或工具不存在而拒绝的请求也不退还。工具内部爬虫重试、多个 HTTP 子请求和 MCP 连接发现不按此计数逐个扣减。MCP 仍实时检查权限，预算不会授予工具权限。

三类预算失败使用 `ANALYSIS_DEADLINE_EXCEEDED`、`ANALYSIS_MODEL_BUDGET_EXHAUSTED`、`ANALYSIS_TOOL_BUDGET_EXHAUSTED` 原因码。共享停止信号取消正在等待的事件流，后续阶段不再批准调用；已有完整角色正文和中断正文保留，整次会话落 FAILED，成功提交后再发 session-error。`outputs.executionBudget` 保存配置、预占计数、耗时和失败原因的快照，不保存 Reactor 运行对象。客户端断开连接后预算继续生效。

预算拒绝不计为模型供应商故障；新增 `agentinvest.analysis.budget.executions{outcome}`，标签为三种预算原因、COMPLETED 或 FAILED。默认 SSE 时限为 15 分钟，覆盖默认排队 30 秒和执行 12 分钟并留出收尾时间；调整配置时应同步保证 SSE 时限覆盖正常预算。

同步准备、数据库操作及不响应取消的工具 I/O 仍依赖各自超时；总截止时间不承诺在精确时刻完成终态落库，也不保证已发出请求立即停止计费。

## 验证与 CI

```bash
# 需要 JDK 25、已安装的爬虫依赖和可用 Docker
./mvnw verify

cd agent-invest-frontend
pnpm test:unit
pnpm build
```

[CI 工作流](.github/workflows/ci.yml) 在主分支 push、pull request 和手工触发时运行：后端固定爬虫源码提交后执行测试、Testcontainers 和 SpotBugs；前端按锁文件安装后执行单测与构建体积检查。CI 不需要真实模型密钥。Gitleaks 会在 CI 中检查提交历史，扫描日志对命中的敏感值做脱敏处理。

前端改动请按[浏览器验收说明](BROWSER_ACCEPTANCE.md)检查真实交互。当前检查策略和限制见 [CODE_QUALITY.md](CODE_QUALITY.md)。

## 许可证

[MIT License](LICENSE)

## 浏览器核心功能验收

工作台顶部提供可展开的研究辅助说明，导出 Markdown 也保留用途与数据限制。完整浏览器验收提示词见 [BROWSER_ACCEPTANCE.md](BROWSER_ACCEPTANCE.md)，覆盖实际路由、真实分析、异常模拟、访问边界及截图报告规范。执行前必须确认运行中的后端已经加载当前代码；真实通过、模拟通过与未执行必须分别记录。

### Sa-Token 会话格式升级

当前版本使用登录域 `agentinvest-login-v2`，隔离旧版 Redis 中无法被 Jackson 3 读取的会话对象。HTTP 仍使用 `Authorization`，用户、策略、历史记录等业务数据不变；部署后所有用户需要重新登录一次，旧 Redis 会话保留至原 TTL 到期。不应回滚登录域或同时运行仍接受旧登录域的服务实例，否则可能再次遇到旧会话读取错误或继续接受旧 token。

完整流水线、包含投资经理的定向任务和辩论模式，仍要求投资经理状态为 `COMPLETED` 且正文非空；仅指定非投资经理角色时，要求全部请求角色成功，任一失败则保留已有输出并记录 `FAILED`。包含投资经理的任务仍允许技术或舆情单角色失败后降级完成。辩论模式暂不支持定向角色，会在创建会话前拒绝。历史错误终态不自动回写。辩论中的 `REFINE` 只有在该辩手上一轮存在有效投资方向时才能沿用该方向，界面注明继承，原文继续保留。

### 决策记忆准入与召回

会话终态提交后，同步执行观点提取与质量核验。只有本次观点成功提交、`extraction_status=SUCCESS` 且 `qualityCheck.status=MATCHED` 时，应用服务才调用决策记忆写入；写入端还会核对持久化来源的用户、股票及 `COMPLETED` 终态。核验失败、无结果、已存在的观点都不触发自动补写，记忆失败不反转会话终态，也不删除原始分析。

普通召回、可选向量召回和摘要查询共用来源过滤条件，通过 `source_session` 关联观点和会话。旧 `memory.summary` 不再直接注入，摘要每次从当前符合准入条件的最近观点重建。历史数据不回填 MATCHED，无核验信息的条目默认排除。

Prompt 将内容标为“历史模型观点”，附会话、分析时间、核验状态和核对字段（过长时省略）；MATCHED 仅代表已声明字段与当时证据一致，不代表全文、预测或投资决策正确。普通召回仍按时间排序，`importance_score=0.8` 不参与排序，原有用户配置和 Prompt 长度上限保留。当前通过已有表关联过滤，未新增表结构或自动补偿。

### 分析会话收尾与未启动过期

`AnalysisExecutionService` 统一领取、执行和收尾。数据库使用 `CREATED → RUNNING`、`RUNNING → COMPLETED/FAILED` 的条件更新；最终输出、工具证据和终态在短事务内提交后，才发布 `session-complete`。观点提取、通知和记忆属于隔离的后处理，失败不会反转已提交终态；这不提供通知恰好一次保证。纯角色定向分析不创建投资经理观点、价格验证任务或决策记忆。

SSE ticket 仍为 30 秒一次性凭证，任务仍在建连后启动。`app.analysis.created-timeout-seconds` 默认 60 秒，`session-cleanup-interval-ms` 默认 60000，`session-cleanup-batch-size` 默认 200；大量积压可能需要多个批次收敛。超时未启动的会话保存 `outputs.failureCode=START_TIMEOUT` 和错误说明，保留已有 JSONB 元数据。状态查询按用户所有权读取持久记录，内存对象清理后仍可查询。已扣次数不退款；历史终态不自动重算。

后台指标：`analysis.session.expired` 统计过期数，`analysis.session.cleanup.failures` 统计清理失败。上线与回滚无需新增表结构；旧客户端继续识别 FAILED。

## 验证收益口径

`horizonDays` 仍表示分析日之后的日 K 根数。基准取分析日或之前最后一根收盘价作为起点，必须取个股第 N 根日 K 当天的收盘价作为终点；起止缺失或查询失败时基准收益为空，并保存原因。标的已完成验证不因基准缺失回退，本版也不自动补算基准。

新结果在 JSONB `detail` 中保存 `ALIGNED_UNADJUSTED_WINDOW_V3`、窗口、参考报价时点和来源，以及不复权的价格变化口径。当前新结果为 `NOT_COMPARABLE`，保留标的参考价收益与评分。读取时保留历史 V2 窗口元数据，无可识别版本的旧 VERIFIED 记录标为 `LEGACY_UNKNOWN`，在历史详情、复盘和 Markdown 导出中明确说明。严格超额聚合只计可比且有值的记录，无有效样本时均值为 NULL，并返回可比、排除及旧记录数量。

V27 历史补价以首条成功工具行情为候选。可在只读事务内运行 [参考价筛查 SQL](scripts/audit-v27-reference-prices.sql)，按状态统计异股、证据标的未知和口径冲突的记录。匹配项需要原始证据复核后才能决定补价或重算。

## 验证任务并发与失租保护

管理员可在自己的历史详情中，对「验证异常」或「数据不足」的单条记录执行「补跑验证」。`POST /api/analysis/verification/session/{sessionId}/retry` 使用已保存的观点和参考价，重新查询日 K 并检查复权口径。历史详情分别显示行情限流和行情口径不匹配。已验证结果保留。

日 K 查询失败时，验证记录保留最近一次失败的行情来源、限流来源、首次与最近失败时间，以及可用的建议重试时间。历史详情区分本地令牌桶限流和上游限流或冷却。建议重试时间仅作诊断参考，定时验证仍按原计划执行。旧记录没有采集到的诊断字段显示「未记录」。

定时验证、管理员手工批次和单条补跑统一使用 `AnalysisVerificationRunCoordinator`。续租返回失败或抛出异常时，本批次的执行信号永久失效：不再推进下一条记录，在标的/基准行情请求前后和结果写入前检查信号。已经发出的行情请求不强行中断，返回后丢弃未提交的结果。

所有验证结果分支（VERIFIED、FAILED、SKIPPED、PENDING 延期及错误详情）统一走 `updateResultIfCurrent`，数据库同时匹配记录 ID、读取时的状态和 `version`，写入时版本加一。影响 0 行计为过期结果，不无条件重试。`processed` 统计实际保存的记录数，不等于验证通过数量。

失租批次记录 `LEASE_LOST`，定时日志不再打印完成；手工接口返回业务冲突，已保存记录保留。Micrometer 新增 `agentinvest.analysis.verification.runs{outcome=COMPLETED|LEASE_UNAVAILABLE|LEASE_LOST|FAILED}` 和 `agentinvest.analysis.verification.stale_results`。

上线需要执行 V28 迁移，新增 `analysis_verification.version BIGINT NOT NULL DEFAULT 0`，历史结果不重算。部署时应停止旧版定时和手工验证写入者、完成迁移后切换新版；旧代码的无条件写入不会维护版本，不能混跑并宣称 CAS 保护有效。本轮仅在测试数据库验证迁移，未修改现有运行数据库。

本版是“发现失租后协作停止 + 旧快照写入检测”，不是严格 fencing：续租尚未发现失效、或通过本地检查后到 SQL 提交之间仍有窗口；B 仅获得租约但尚未更新记录时，A 仍可能提交。更强接管需要数据库领取代次。

## 流式重试边界

模型流仅在首个响应之前按配置重试；收到任意响应（包括思考、工具片段、元数据）后断流，角色直接失败，不将第二次答案拼入已有输出。SDK 尝试次数统一为 1，前置重试由 Resilience4j 装饰器控制；每次尝试仍经过限流、隔离与熔断。取消会停止订阅和退避。

异常判定由 `LlmRetryExceptionPredicate` 识别 SDK 包装：HTTP 429 / 5xx、已知 SDK 或异步包装下的 IOException / TimeoutException 可重试；其他 HTTP 状态、解析/参数错误、普通业务 RuntimeException、取消/中断和 Error 不重试。有 HTTP 状态码时以该状态为准，不因内层 IO 放行 401。股票、快讯和研报检索词生成均使用路由模型的单层流式重试；检索词生成失败会使用默认词，失败片段不拼入新一轮。该行为已有真实本地 HTTP → 生产 transport → AgentScope → 实际 YAML 的回归。

中断正文以 FAILED 状态保留，SSE、页面缓存和历史恢复均带中断说明。失败角色及失败直接调用的 token、费用为空，usageMethod 为 UNKNOWN_INCOMPLETE；逐尝试日志不代表完整费用账本，成功结果的已返回 usage 也不能证明涵盖此前失败尝试的消耗。

## 舆情 Stream 的最佳努力预热

`stream:stock:crawl` 用于自选股加入后的研报与股吧缓存预热。`prefetchData` 返回两个来源的结果：CACHED、FETCHED、PARTIAL、FAILED、CACHE_FAILED、TIMED_OUT 或 INTERRUPTED；只有两个来源都是 CACHED/FETCHED 才算完整成功。合法空列表属于成功响应，抓取异常和缺失响应不能伪装成合法空结果。股吧部分评论失败时，本次前台仍可使用帖子，但不把不完整结果缓存为新鲜数据。

两来源先并发启动，再共享 `app.sentiment.prefetch-timeout=90s` 等待预算。超时/中断会取消未完成任务，保留原有爬虫请求策略和评论并发限制；取消是协作式的，已发出的 I/O 或缓存写入可能晚完成。缓存复用分别检查研报与股吧的 fetchedAt 和有效期，不因一个来源新鲜而跳过另一来源；未实现跨实例进行中请求去重。预热失败后，前台仍按需回源。

ACK 只表示这次最佳努力尝试结束。部分失败、失败、非法及过期消息也会 ACK；没有自动重试、pending 接管或死信队列。ACK 失败或消费者崩溃可能留下 pending，不能称为至少一次可靠消费。

生产者使用原子 `XADD MAXLEN =`，`app.sentiment.stream-max-length` 默认 10000；消费者启动时也裁剪已有正文积压。允许丢弃尚未投递的旧预热任务。`stream-task-max-age` 默认 30m，消费时按 Redis 消息 ID 的时间检查，超过年龄则跳过抓取并 ACK。10000 是可调整的默认保护值，应按入队频率和可容忍排队窗口调整，未经过生产容量压测。正文条数上限不是整个 Stream 内存上限，尤其不会自动清理旧 pending 元数据。

指标包括 publish、received、attempt、来源结果和 ACK 结果计数；`retained` 表示正文长度，`lag` 表示消费组尚未投递量，`pending` 表示已投递未确认量。每 30s 后台采样（`stream-metrics-interval-ms` 可配置），未知值使用 NaN；ACK 不删除正文，裁剪也不等于清理 pending。

## 模型调用与费用完整性

快讯 AI 解读在共享次数准入后，经路由模型的单层韧性保护执行。首个响应之后不重试；`app.analysis.news-timeout`（环境变量 `APP_ANALYSIS_NEWS_TIMEOUT`）默认 180s，限制整个模型流的等待时间，包含重试退避，持续输出不延长等待。取消订阅不代表供应商立即停止计费，也不覆盖后续数据库记账时间。

`llm_usage_log` 用 `request_kind`、`record_scope` 区分以下粒度：

| 入口 | request_kind / record_scope | 关联 |
|---|---|---|
| 股票 ReAct 每轮模型、BaseAgent 直调、每轮辩手直调 | STOCK_ANALYSIS / MODEL_CALL | userId、sessionId、role、callId |
| 研报检索词生成 | RESEARCH_QUERY / MODEL_CALL | 原上下文的 userId、sessionId、callId |
| 快讯 AI 解读 | MARKET_NEWS / REQUEST_CALL | userId、独立 requestId、callId，sessionId 为空 |
| 既有历史记录 | LEGACY_UNKNOWN 或此前 ROLE_SUMMARY / DIRECT_CALL | 保持历史粒度，不补造 callId 或尝试数 |

新股票路径每个模型流订阅只写一条逻辑调用，不再另写角色汇总费用；一个角色经过两轮模型产生两条明细。重试共用同一 callId，关联尝试数和模型流 onError 次数。attempt 只统计通过韧性准入后进入模型的次数，不证明供应商接收了多少 HTTP 请求。股票流取消记 CANCELLED，取消本身不增加失败尝试数；完成/错误与取消竞争时至多记录一次。模型订阅前的路由或准备失败不伪造调用；已订阅但被预算、隔离仓等拒绝时可以记录 0 attempt 的失败。模型流成功与角色解析、工具执行、会话最终成功分别判断。

股票与研报的新 MODEL_CALL 只有在单次尝试成功且提供完整 token usage 时采用 Provider 用量；同一流多次返回 usage 时取最后一份，不把累计快照相加。重试恢复、失败、取消或缺失 usage 时记 UNKNOWN_INCOMPLETE，token 和费用为空，不用角色最终正文猜测多轮输入成本。快讯成功但缺失完整 usage 的字符估算路径及历史估算记录保留；快讯流失败或重试成功前存在失败尝试时同样标记未知。未知 provider 定价也返回空费用。

聚合新增 unknownUsageCallCount 和 unknownCostCallCount；只要组内有未知费用，组费用就为空。Token 是已有记录的合计，有未知用量时页面标“部分”，费用显示“未知”。记录数包含不同统计粒度，不能当作底层 HTTP 请求数。费用仍按 provider 配置单价粗估，未实现模型/缓存定价、预留结算或金额硬预算。

`agentinvest.llm.calls` / `duration` 使用 role、request_kind、scope、outcome 标签，不使用可动态扩张的 provider/model。股票与研报 duration 现在表示单次逻辑调用等待时间，不再表示整个角色耗时；历史窗口不可直接作同口径比较。attempts、failed_attempts 覆盖快讯、股票和研报检索词，在逻辑调用记账成功后汇入指标，并非实时请求计数。存储失败会记录关联日志与 usage_record_failures，不重试模型、不覆盖成功结果；新股票记账不保存 prompt、输出正文或供应商错误正文。数据库故障、进程崩溃及取消收尾尚未完成时仍可能有账目缺口，没有 outbox 补偿。

上线须先执行 V29、V30；V30 为 MODEL_CALL 增加 callId 唯一索引及关联字段约束，不改写历史记录。部署时停止旧股票写入者，避免同一会话混用角色汇总与调用明细。现有运行库未迁移，仅在隔离数据库验证。C2 已补股票分析的实例容量、有界排队、共享预算和逐调用费用完整性标记（含研报检索词生成）；完整阶段计时和执行快照已补充，真实供应商容量验证仍待运行。

## 执行快照与对照评测

股票会话将脱敏配置证据写入 `outputs.executionSnapshot`，记录冻结的 Prompt 版本、实际模型和参数、Skill 内容依据、召回记忆、预算及完整性原因。快照不提供自动重放，MCP 权限仍实时校验。模型能力标签和价格按 `app.llm.routing.models` 的具体 provider/model 配置，缺失能力标签显示 UNKNOWN。

[离线评测目录](evaluation/README.md) 提供固定合成输入、结果契约和汇总自检；自检不调用真实模型，不能用于声称多 Agent 质量提升。
