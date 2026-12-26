## 对照评测的执行边界

本目录交付可重复的评测输入、结果契约、汇总脚本和盲评表。`selftest` 只检验评测管线，不调用模型，不证明单 Agent、流水线或辩论的质量优劣。

正式实验使用 `single`、`pipeline`、`debate` 三组，每组每案例重复两次。模型、as-of 数据和可用工具必须一致；记忆关闭或每次全新隔离。后续价格不得进入生成输入。先保留所有失败记录，再统计完成率和费用完整性。

运行 `python3 evaluation/evaluate.py selftest --out evaluation/results/selftest` 执行五个固定夹具的自检；运行 `python3 evaluation/evaluate.py manifest --out evaluation/results/proposed` 生成探索实验清单（30 个案例 × 3 组 × 2 次 = 180 个会话）。清单标记为 synthetic，正式质量实验前必须换成审核过的历史数据快照，不能把这些合成案例称为真实 A 股实证。

正式输出保存为 JSONL：`caseId, group, repeat, datasetHash, model, status, output, calls, inputTokens, outputTokens, cost, usageComplete, elapsedMs, evidenceMatched, evidenceTotal, humanScore`。cost 为同一币种的估算金额；未知必须为 null，不能填零。模型返回失败、部分正文、断连全部保留。humanScore 由不知道组别的人工评分者依据 rubric.csv 填写；没有人工评分时留空，禁止自动编造。

`python3 evaluation/evaluate.py summarize --input PATH --manifest MANIFEST --out DIR` 验证唯一运行键、数据哈希、模型同一性和完整运行矩阵，输出每组的完成率、已知费用、未知费用条数、延迟分位数与评分覆盖率。清单未跑完则拒绝生成完整实验报告。

真实模型实验和供应商容量试验需要确认 provider/model、单价、费用上限与运行时段后运行；该脚本不读取应用凭据，不发起网络请求。系统实例保护默认值 2 个运行 / 4 个排队不能作为供应商容量结论。

## 实际编排的离线执行入口

设置 JDK 25 的 `JAVA_HOME` 后运行：

```bash
python3 evaluation/run_offline.py --out /tmp/agent-invest-offline-run
python3 -m unittest discover -s evaluation -p 'test_*.py'
```

输出目录必须尚不存在，避免覆盖原始记录。默认运行 5 个案例 × 3 组 × 2 次，生成 manifest、冻结的 runs、原始 raw.jsonl、report 和 Maven 日志。`--manifest` 可传入相同协议的合成清单；定向角色案例当前明确拒绝，不能直接执行包含该案例的 proposed 清单。

Java 测试适配器执行生产 `AgentScopePipelineExecutionStrategy`、`DebateExecutionStrategy` 和并发补充角色调度；single 使用单研究员基线。BaseAgent、Model、工具边界和 Prompt 管理器使用测试夹具，无 Spring 服务、行情连接或外部模型调用。这比静态 selftest 多验证了真实策略编排，但尚未覆盖真实 ReAct 工具决策、生产 Prompt 渲染和供应商生成参数。记录的 parameters 是后续适配器的冻结契约，本地 mock 不产生采样行为，不能据此声称真实模型参数已经验收。

每次运行建立新 AnalysisContext 和唯一会话标识，不加载记忆。Python 入口核对完整矩阵、配置哈希、代码版本、数据哈希、工具白名单和证据时间；记忆与未来价格标记从生成输入移除。各角色及辩手接收同一基础证据，上游输出按实际策略传递。时间校验不能识别新闻正文里隐藏的未来信息，历史数据仍需人工审核。该测试入口不是可接受不可信调用者的生产安全边界。

报告保留失败和部分输出，增加终态分布、失败类别、工具重复请求、按角色/输出字符长度分桶的模拟调用延迟。重复按同一次运行中 `(tool, inputHash)` 计数，包含跨角色请求，不自动判定浪费或错误。输入哈希指基础证据，不代表含上游内容的完整模型消息。延迟来自本地 mock，不能推导真实模型耗时；事实、引用和错误传播评估为 null，token 和费用未知，没有人工分数与质量结论。
