#!/usr/bin/env bash
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
DIR=$(mktemp -d)
trap 'rm -rf "$DIR"' EXIT
# Keep even an inherited alternate index away from the real checkout.
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_COMMON_DIR
cd "$DIR"
git init -q
git config core.hooksPath "$ROOT/.githooks"
git config user.name 'Hook Test'
git config user.email 'hook@example.invalid'
git config commit.gpgSign false

commit() {
  git commit -qm 'test: 验证提交前检查' -m '- 使用隔离仓库检查暂存内容'
}

probe="probe-${RANDOM}-${RANDOM}-not-a-real-credential"
reject() {
  local path=$1 content=$2 expected=$3
  printf '%s\n' "$content" > "$path"
  git add -f -- "$path"
  # A clean working copy must not conceal unsafe staged content.
  printf 'safe\n' > "$path"
  if commit > result 2>&1; then
    echo "FAIL: 未拦截 $path ($expected)" >&2
    exit 1
  fi
  if ! grep -Fq -- "$expected" result || grep -Fq -- "$probe" result; then
    echo "FAIL: 未报告预期位置或回显了敏感内容 ($expected)" >&2
    exit 1
  fi
  git restore --staged -- "$path"
}

# Check the initial commit, template values, partial staging and commit-msg together.
cat > .env.example <<'EOF'
BOCHA_API_KEY=
DB_PASSWORD=
EOF
printf '%s\n' 'password: ${DB_PASSWORD}' 'api-key: ${BOCHA_API_KEY:}' \
  'REDIS_PASSWORD: ${REDIS_PASSWORD:?请设置密码}' > application.yml
git add .env.example application.yml
printf 'DB_PASSWORD=%s\n' "$probe" >> .env.example
commit

reject '.env' 'ANYTHING=value' '本地配置或密钥文件'
reject '.env.development.local' 'ANYTHING=value' '本地配置或密钥文件'
reject '.env.example' "APP_SECURITY_ENCRYPTION_KEY=$probe" "'.env.example':1"
reject '.env.example' "BOCHA_API_KEY=$probe" '硬编码凭据'
reject 'application.yml' "password: \${DB_PASSWORD:$probe}" '明文默认值'
reject 'setup config.json' "{\"apiKey\":\"$probe\"}" "'setup config.json':1"
reject 'settings.properties' "db.password=$probe" '硬编码凭据'
reject 'notes.md' "token sk-$probe" '访问令牌'
reject 'notes.md' "ghp_0123456789${RANDOM}0123456789" '访问令牌'
reject 'connect.txt' "postgresql://user:$probe@localhost/db" '带口令的连接串'
reject 'search.md' "https://example.invalid/search?api_key=$probe" 'URL 中的凭据'
reject 'auth.txt' "Authorization: Bearer $probe" '认证头'
reject 'bot.txt' "https://open.feishu.cn/open-apis/bot/v2/hook/$probe" 'Webhook'
reject 'cert.pem' "-----BEGIN RSA ""PRIVATE KEY-----" '私钥'
reject 'binary.p12' 'data' '本地配置或密钥文件'

printf '%s="%s"\n' DB_PASSWORD "$probe" > .env
mkdir agent-invest-frontend
printf '%s=%s\n' LOCAL_LOGIN_PASSWORD "local-$RANDOM-$RANDOM" > agent-invest-frontend/.env.development.local
reject 'login.md' "$(cut -d= -f2 agent-invest-frontend/.env.development.local)" '与本机凭据相同'
reject '说明.md' $'标题\n'"普通正文 $probe" "'说明.md':2"
reject 'copy.txt' "$probe" '与本机凭据相同'

git mv .env.example .env.production
if commit > result 2>&1 || ! grep -Fq '本地配置或密钥文件' result; then
  echo 'FAIL: 未拦截重命名后的环境配置' >&2
  exit 1
fi
git mv .env.production .env.example
git rm -qf -- application.yml
commit
echo 'PASS: 暂存内容拦截、脱敏、环境变量引用和删除检查通过'
