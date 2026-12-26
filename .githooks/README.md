# Git 提交检查

首次克隆仓库后，在仓库根目录执行以下命令。敏感信息检查使用 Python 3 标准库，提交消息检查使用 Perl。

```bash
git config core.hooksPath .githooks
```

## 敏感信息检查

`pre-commit` 检查即将提交的文件名和暂存区新增的文本行。重命名按新增文件检查。即使工作区已经删除密钥，只要暂存区还有密钥，提交仍会被拦截。

- 拦截本地 `.env`、`.env.*`、私钥和密钥库文件。`.env.example` 等模板允许提交，内容仍需检查。
- 检查常见 API Key、访问令牌、私钥、Webhook、带口令的连接串和配置中的明文凭据。凭据可以留空或引用环境变量，例如 `${DB_PASSWORD}`。请勿在表达式中设置明文默认值。
- 在本机内存中比对根目录 `.env` 和 `agent-invest-frontend/.env.development.local` 中至少 8 个字符的凭据，帮助发现复制到文档或代码中的值。检查不会运行这些文件或上传内容。

拦截提示仅列出文件、行号和原因。请将真实值移至本地配置，用 `git add -- <文件>` 重新暂存修改。误暂存的本地文件可用 `git restore --staged -- <文件>` 撤出暂存区，保留本地文件。

可以直接运行 `.githooks/pre-commit` 检查当前暂存区。该检查依赖本地 Git Hook，无法覆盖未启用 Hook 的克隆、被跳过的检查、二进制文件内容或所有自定义密钥格式。

## 提交消息格式

```text
feat: 中文标题

- 分条说明具体改动
- 分条说明验证或兼容性影响
```

允许的类型为 `feat`、`fix`、`refactor`、`perf`、`test`、`docs`、`chore`、`build`、`ci`、`revert`，可使用英文 scope，例如 `fix(calendar): 修复刷新阻塞`。

## 本地验证

```bash
bash scripts/test-pre-commit-hook.sh
bash scripts/test-commit-msg-hook.sh
```
