# AgentInvest 代码质量检查

项目已配置本地检查和 GitHub Actions 工作流：

- GitHub Actions 工作流见 `.github/workflows/ci.yml`，推送后以实际 Actions 运行结果为准。
- SpotBugs 在 Maven `verify` 阶段自动执行。
- SonarQube 使用 Maven Scanner 按需上传分析结果，不在仓库保存服务地址或令牌。
- SpotBugs 报告中等级及以上问题，首阶段只用高等级问题阻断构建。
- SonarQube 开启 Maven `scanAll`，除多模块 Java 源码外，也纳入前端和根目录配置文件。

## SpotBugs

执行完整校验：

```bash
./mvnw verify
```

只做编译和 SpotBugs 扫描：

```bash
./mvnw -DskipTests compile spotbugs:check
```

各模块的 XML 报告生成在：

```text
<module>/target/spotbugsXml.xml
```

过滤规则位于 `config/spotbugs-exclude.xml`。当前只过滤 Spring 容器共享依赖被
误判为“暴露内部状态”的构造器注入告警，以及一个由 Spring 配置创建的只读计算器。
新增过滤项必须限定到具体框架语义、类或告警类型，并写明为什么不能通过代码修复。

如需临时诊断与 SpotBugs 无关的构建问题，可以显式使用
`-Dspotbugs.skip=true`；正式 CI 不应跳过。

## SonarQube

先在 SonarQube Server 或 SonarQube Cloud 创建项目。默认项目键为
`com.agentinvest:agent-invest`，可通过 `-Dsonar.projectKey=...` 覆盖。

令牌和服务地址只通过环境变量提供：

```bash
export SONAR_HOST_URL=https://sonarqube.example.com
export SONAR_TOKEN=replace-with-a-project-analysis-token
./mvnw clean verify sonar:sonar
```

SonarQube Cloud 还需要组织标识：

```bash
export SONAR_HOST_URL=https://sonarcloud.io
export SONAR_TOKEN=replace-with-a-project-analysis-token
./mvnw clean verify sonar:sonar -Dsonar.organization=your-organization
```

不要把 `SONAR_TOKEN`、私有 SonarQube 地址或其他凭据写入 POM、脚本、README
示例值之外的仓库文件。

首阶段建议启用以下 Quality Gate：

- 新增 Blocker/Critical 问题为 0。
- 新增 Security Hotspot 全部完成审查。
- 新增代码重复率低于 3%。

当前尚未接入 JaCoCo，因此暂时不要启用覆盖率阻断条件。接入覆盖率报告后，再对
新增代码启用覆盖率门禁。

## 验证证据

### RED

- 首次运行 SpotBugs 中等级扫描时，`agent-invest-common` 因 2 个问题失败：
  `PageResult` 保存外部可变列表，以及 `SensitiveDataEncryptor` 每次临时创建
  `SecureRandom`。
- 新增回归测试后，`PageResultTest` 的“构造器快照”和“setter 快照”两个测试
  按预期失败，证明测试覆盖了原问题。
- 完整扫描进一步发现 `AnalysisContext` 声明了无效的 Java 原生序列化契约，
  以及部分 Spring 构造器注入误报。

### GREEN

- `./mvnw test -pl agent-invest-common -Dspotbugs.skip=true`：
  5 个测试全部通过，无失败或跳过。
- `./mvnw verify`：459 个测试全部通过，无失败、错误或跳过；以下六个
  Maven 项目全部构建成功：
  `agent-invest`、`agent-invest-common`、`agent-invest-data`、
  `agent-invest-agent`、`agent-invest-service`、`agent-invest-web`
  全部通过 SpotBugs 高等级门禁。
- SonarQube Scanner for Maven `5.7.0.6970` 的插件描述符已完成本地解析，
  Maven/Java 版本要求与当前构建环境兼容。
- 中等级历史问题仍写入各模块 XML 报告，便于后续分批治理。

### 已知缺口

- 当前环境没有 SonarQube 服务地址和项目令牌，因此只验证了 Scanner 版本与
  Maven 配置，没有实际上传分析结果。
- 当前没有 JaCoCo XML 报告，SonarQube 暂时不会展示可靠的 Java 覆盖率数据。


## GitHub Actions

工作流在 `master` / `main` push、pull request 和手工触发时执行，默认只有 `contents: read` 权限，不使用 `pull_request_target` 或真实模型密钥。

- `Backend verify`：JDK 25、仓库 Maven Wrapper，先从公开仓库 `xiaojin99/a-stock-crawler` 固定提交 `29dc22ff55dcb8bbfcc1ad9e870a22292b4b2e7a` 安装 `stock-crawler:1.0-SNAPSHOT`，再执行 `./mvnw -B -ntp verify`。Testcontainers 使用 runner 的 Docker，未配置跳过集成测试。
- CI 将各模块的 Surefire 测试和 SpotBugs 问题数量写入 Actions 运行摘要，不上传报告制品。缺失报告以 `—` 标记。排查失败时查看 Maven 步骤日志，或在本地运行 `./mvnw -B -ntp verify` 后查看各模块的 `target/surefire-reports/` 和 `target/spotbugsXml.xml`。
- `Frontend test and build`：Node.js 24，pnpm 版本从 `package.json` 读取，执行锁定安装、`pnpm test:unit` 与 `pnpm build`（含构建体积检查）。
- Actions 依赖固定提交 SHA。爬虫提交升级必须确认远端可访问并重新运行完整后端检查，不能只更新本地 SNAPSHOT。

本地可按 README 的固定爬虫安装步骤复现。测试使用容器和模拟模型，不调用真实 LLM；这不能代替真实供应商冒烟、浏览器交互验收或压力测试。JaCoCo 和 SonarQube 服务端门禁尚未接入。

## 分析准入回归测试

新增准入测试验证 Redis 故障、空响应和异常状态时拒绝请求，正常额度与超限响应、指标记录，以及两个分析入口在调用模型或创建会话前执行准入。

`AnalysisAdmissionRedisIntegrationTest` 使用独立 Redis 容器验证 Lua 脚本：40 个并发请求仅允许 10 个、计数 TTL、跨分钟日额度、已有计数兼容和损坏计数拒绝。它不接触开发 Redis 数据。

定向命令：

```bash
./mvnw test -pl agent-invest-web -am \
  -Dtest=AnalysisAdmissionServiceTest,AnalysisAdmissionRedisIntegrationTest,MarketNewsAnalysisServiceTest,AnalysisControllerSecurityTest,AnalysisControllerHistoryDateTest,AnalysisControllerSummaryTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```


### 本轮验证记录（2026-09-28）

- 本地使用 Temurin 25.0.2、仓库 Maven 3.9.16 执行验证，满足 JDK 25 / Maven 3.9.x 基线。
- 将 CI 固定的爬虫提交从源码构建到临时 Maven 仓库（隔离 `com.stock`，复用其他依赖缓存），再执行 `clean verify`：631 项测试通过，0 失败、0 错误、0 跳过，所有模块通过 SpotBugs 高等级门禁。已有中等级提示仍保留在报告中。
- 新增 17 项准入相关测试；上述定向命令连同已有 Controller 测试共执行 30 项，全部通过。
- 使用 pnpm 12.6.0 锁定安装，前端 129 项单测通过；构建和体积门禁通过，总览首屏 179.3 KB gzip，研究页初始依赖 248.4 KB gzip。这些是产物体积，不是加载时间或吞吐压测结果。
- actionlint 1.7.12 校验 `.github/workflows/ci.yml` 通过，Git diff 空白检查通过。
- 本轮未修改前端页面，未执行浏览器交互验收、真实 LLM 调用或服务部署。GitHub runner 尚未实际运行，远端 CI 结果需在推送后确认。

## 结论质量检查的边界

新增的质量检查只覆盖 `verdict_json.quoteFacts` 明确引用的现价、涨跌幅、PE，以及结构化参考价。成功且未截断的本轮同股票行情快照是核对依据，参考价优先使用本轮冻结行情；不以模型自报价格或事后补查价格补齐历史依据。预测目标价不按行情事实核对。

缺失有效研究角色、结构化提取不完整、证据不足或数字冲突时，结构化动作和置信度置空，原始输出及原始动作、自评置信度仍保存在记录中供复核。核对结果写入现有 `data_snapshot.qualityCheck`，旧记录展示为尚未核验。事实冲突、提取失败或缺少可信参考价时不创建延期验证任务；仅缺角色但有参考价的记录仍可做方向回看，不能据此认定策略有效。

实时流和导出报告保留模型原文，并提示未做全文核验。该检查不能发现所有未按约定声明的正文数字，不保证投资建议正确，不包含手续费、滑点或可成交性验证。浏览器质量状态验收可使用固定测试响应，必须与真实后端联调及真实模型端到端测试分别报告。

### 本轮验证记录（2026-09-28，证据核对）

- JDK 25.0.2 / Maven Wrapper 执行 `./mvnw verify`：644 项测试通过，0 失败、0 错误、0 跳过，SpotBugs 高等级门禁通过；随后补充行情工具真实格式与证据解析的契约测试、Prompt 资源占位符测试，9 项定向测试通过。
- 前端 131 项单测通过；构建及首屏体积门禁通过。
- 浏览器使用本地 Playwright + Chrome，验收构建产物 `http://127.0.0.1:3002/history`、`/analysis-review/sz002594`、`/research`，视口为 1440×900、1024×768、390×844。覆盖四种质量状态、旧记录提示、弹窗和抽屉开关、直达刷新及研究页提示；未观察到 console error、Vue warning 或请求失败。
- 浏览器 API 使用固定测试响应，未调用真实模型、未修改业务数据；这不是新后端部署后的全链路联调。未重启已有后端，新 Prompt 会在后端下次启动时初始化。3000 端口旧开发服务存在 `__SERVER_FORWARD_CONSOLE__ is not defined`，已保留原服务，验收使用独立构建预览。
- 截图和浏览器结果保存在 `screenshots/20260928-analysis-quality/`，该目录不进入版本控制。

## 行情入口访问控制（2026-09-29）

`SaTokenConfig` 不再匿名放行行情 GET。登录校验后，由独立 MVC 路径拦截器对 `/api/market` 和 `/api/market/**` 统一调用 `MarketReadAdmissionService`；使用框架路径匹配处理部署前缀和路径参数，HEAD 与 POST 也受限。OPTIONS 预检、已有登录接口及 SSE ticket 入口保持原有边界。

行情额度独立于付费分析额度，默认每用户从首个请求起 60 秒内 240 次，通过 `APP_MARKET_ACCESS_REQUESTS_PER_MINUTE` 配置。Redis 单 key Lua 原子计数；被拒绝的请求不增加计数、不延长窗口。缓存命中也计次，Redis 异常、损坏计数、无过期时间或未知执行结果均拒绝访问。结果沿用 `Result.code=429/503` 业务码约定，不改变全局 HTTP 状态码策略。Micrometer 指标 `agentinvest.market.admission` 仅使用有限结果标签。

- 新增 20 项测试：9 项准入单测、4 项真实 Redis 容器集成测试、7 项 MVC 拦截器测试。覆盖匿名拒绝、登录先于准入、HEAD、部署前缀、路径参数、预检与公开路由、超限及不可用响应、并发额度、计数损坏、TTL、窗口到期和用户隔离。
- JDK 25.0.2 / Maven Wrapper 执行 `./mvnw verify`：666 项测试通过，0 失败、0 错误、0 跳过，所有模块通过 SpotBugs 高等级门禁。Git diff 空白检查通过。
- 未修改前端，未重启正在运行的后端，未做浏览器或真实供应商联调；MVC 测试模拟 Sa-Token 登录状态，Redis 集成测试使用隔离容器。
- 该限制只覆盖行情 HTTP 入口。内部 Agent 工具与后台任务仍依赖各自的上游保护；公开注册、多账号和全局流量仍需单独治理。它不代表全局供应商配额、付费模型 token/金额预算或多实例分析恢复能力。
- 配套教程目录保持只读；旧教程中匿名调用行情的示例在启用本次改动后需携带登录凭据。

## 研究辅助说明与浏览器验收入口（2026-09-29）

- 工作台新增可展开的研究辅助说明，支持原生键盘操作、深浅主题和手机布局；导出报告同步标注个人研究用途、模型与第三方数据局限。此说明不构成对产品合规性的认定。
- 前端 131 项单测、构建和体积门禁通过；后端 service 及依赖模块编译通过。本轮后端只增加导出文案，没有重复执行全量测试。
- 本地 Playwright 驱动 Chrome，使用构建预览 `http://127.0.0.1:3002` 检查 `/history`、`/analysis-review/sz002594`、`/research`；视口 1440×900、1024×768、390×844。检查说明展开/收起、键盘操作、两种主题、弹窗/抽屉和直达刷新，未观察到 console error、Vue warning 或请求失败。
- API 使用固定测试响应，未执行真实模型调用或新后端完整联调。截图、结果和脚本位于 `screenshots/20260929-research-notice/`。
- `BROWSER_ACCEPTANCE.md` 提供 Cursor 可直接执行的核心功能验收提示词，要求记录版本、区分真实/模拟/失败/阻塞/未执行，并约束测试数据及外部副作用。

## Cursor 验收反馈修复（2026-09-29）

- 模板变量作为字面数据处理，只在原始模板上检查占位符格式和缺失变量；不再把替换后 JSON 的 `}}` 或变量里的 `{{...}}` 重新解释为模板。
- 投资经理必须存在成功且非空的最终输出，编排器才发布完成事件、持久化完成状态并写入成功记忆；否则发布会话错误，上游证据由失败路径保留。补充角色仍允许降级。
- 辩论输出新增独立数据库模板 `DEBATER_OUTPUT_CONTRACT`，兼容已有激活模板而不覆盖用户模板。REFINE 仅在该辩手上一轮有有效方向时规范化为原方向，并注明继承；其他非法方向、首轮 REFINE 和没有有效前轮方向仍拒绝。
- Sa-Token 改用 `agentinvest-login-v2` 登录域，避免反序列化旧会话。所有用户需重新登录，不删除旧 Redis 数据，Authorization 协议不变；不能和接受旧登录域的实例混跑。测试覆盖旧键隔离及新域真实 Sa-Token token 创建、解析和注销（隔离内存 DAO，不是生产 Redis 联调）。
- 页面退出先调用服务端登出，成功后再清理本地状态；失败提示重试。持仓股票改为研究页链接，支持键盘。
- 全量 `./mvnw verify` 671 项测试通过，SpotBugs 高等级门禁通过；随后补充身份生命周期与失败/空输出边界，7 项定向回归通过。前端 131 项单测及构建通过。
- 本地 Playwright + Chrome 使用固定响应在 `http://127.0.0.1:3002/portfolio` 验证 1440×900、1024×768、390×844，覆盖研究页跳转及退出成功/失败路径；无 console error、Vue warning 或失败请求。截图和结果在 `screenshots/20260929-cursor-fixes/`。
- 未重启现有业务后端，未再次调用付费模型，未回写旧会话。真实旧账号登录、退出后持 token 访问、真实流水线和辩论复测仍需更新运行服务后完成，不能把固定响应验收记为真实业务通过。
