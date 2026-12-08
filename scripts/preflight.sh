#!/usr/bin/env bash
# preflight.sh · 开工环境自检（只读，不修改任何文件）
# 用法： bash scripts/preflight.sh 或 bash scripts/preflight.sh --repo
# 对应 docs/governance/START-CHECKLIST.md 第 1~5 项
set -u

RED=''; YEL=''; GRN=''; NC=''
if [ -t 1 ]; then RED=$'\033[31m'; YEL=$'\033[33m'; GRN=$'\033[32m'; NC=$'\033[0m'; fi

ok(){ printf "  %s[OK]%s   %s\n" "$GRN" "$NC" "$1"; }
warn(){ printf "  %s[WARN]%s %s\n" "$YEL" "$NC" "$1"; }
bad(){ printf "  %s[FAIL]%s %s\n" "$RED" "$NC" "$1"; }
hdr(){ printf "\n%s\n" "===== $1 ====="; }

FAILED=0

check_budget(){
  if [ ! -f "$1" ]; then bad "$1 不存在"; FAILED=1; return; fi
  local lines
  lines=$(awk 'END {print NR}' "$1")
  if [ "$lines" -le "$2" ]; then ok "$1 = $lines 行（预算 $2）"; else bad "$1 = $lines 行，超出预算 $2"; FAILED=1; fi
}

repo_gate(){
  check_budget AGENTS.md 400
  check_budget STATUS.md 150
  check_budget TODO.md 250
  check_budget HANDOFF.md 150
  check_budget DECISIONS.md 300
  check_budget .workbuddy-ai/memory/INDEX.md 120

  local artifacts
  artifacts=$(git ls-files -- _logs backend/target frontend/dist frontend/test-results frontend/e2e-report \
    frontend/playwright-report frontend/run-artifacts frontend/lighthouse-report frontend/.lighthouseci \
    ':(glob)**/node_modules/**' ':(glob)frontend/public/assets/repair-models/*.glb' ':(glob)**/*.blend') || {
    bad "无法读取 Git 跟踪清单"
    FAILED=1
    return
  }
  if [ -n "$artifacts" ]; then
    bad "Git 跟踪了本地产物"
    printf '%s\n' "$artifacts"
    FAILED=1
  else
    ok "Git 未跟踪本地构建与验收产物"
  fi

  if git diff --check && git diff --cached --check; then ok "差异格式通过"; else FAILED=1; fi
}

if [ "${1:-}" = "--repo" ]; then
  ROOT=$(git rev-parse --show-toplevel) || exit 1
  cd "$ROOT" || exit 1
  hdr "仓库治理检查"
  repo_gate
  exit "$FAILED"
fi

hdr "1. 仓库与目录"
if [ -d .git ]; then ok "git 仓库存在"; else bad "当前目录不是 git 仓库"; FAILED=1; fi
ROOT=$(pwd)
printf "  工作目录: %s\n" "$ROOT"
REMOTE=$(git remote get-url origin 2>/dev/null || echo "")
case "$REMOTE" in
  *BrokenHeart31/wxxm*) ok "origin = $REMOTE" ;;
  "") bad "未配置 origin"; FAILED=1 ;;
  *) warn "origin 非预期: $REMOTE" ;;
esac

hdr "2. 分支与工作区"
BRANCH=$(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo "?")
printf "  当前分支: %s\n" "$BRANCH"
if [ "$BRANCH" = "main" ] || [ "$BRANCH" = "develop" ]; then
  warn "当前在受保护分支（禁止直接提交），请先切到 feat/ fix/ docs/ 分支"
fi
DIRTY=$(git status --porcelain 2>/dev/null | wc -l | tr -d ' ')
if [ "$DIRTY" = "0" ]; then ok "工作区干净"; else warn "工作区有 $DIRTY 个改动，逐项确认后再动手"; fi
printf "  HEAD: %s\n" "$(git log -1 --format='%h %ad %s' --date=short 2>/dev/null)"

hdr "3. 参考仓库（应只读且干净）"
if [ -d _reference/lims/.git ]; then
  REF_HEAD=$(git -C _reference/lims rev-parse --short HEAD 2>/dev/null)
  REF_DIRTY=$(git -C _reference/lims status --porcelain 2>/dev/null | wc -l | tr -d ' ')
  ok "参考仓库存在 @ $REF_HEAD"
  if [ "$REF_DIRTY" = "0" ]; then ok "参考仓库干净"; else bad "参考仓库有 $REF_DIRTY 个改动（不应修改上游）"; FAILED=1; fi
else
  warn "未找到 _reference/lims（如需考古请克隆，但禁止提交）"
fi

hdr "4. 工具链"
chk_ver(){ # name cmd
  if command -v "$2" >/dev/null 2>&1; then ok "$1: $($2 $3 2>&1 | head -1)"; else bad "$1 未安装"; fi
}
chk_ver "git"    git    --version
chk_ver "node"   node   --version
chk_ver "npm"    npm    --version
chk_ver "python" python --version

if command -v java >/dev/null 2>&1; then ok "java: $(java -version 2>&1 | head -1)"; else bad "java 未安装（后端无法构建/测试）"; FAILED=1; fi
if command -v mvn >/dev/null 2>&1; then ok "maven: $(mvn -v 2>&1 | head -1)"; else bad "maven 未安装（后端无法构建/测试）"; FAILED=1; fi
if command -v mysql >/dev/null 2>&1; then ok "mysql: $(mysql --version 2>&1 | head -1)"; else warn "mysql 未安装（数据库无法初始化）"; fi

hdr "5. Git 身份（提交前提）"
GNAME=$(git config user.name 2>/dev/null || echo "")
GMAIL=$(git config user.email 2>/dev/null || echo "")
if [ -n "$GNAME" ] && [ -n "$GMAIL" ]; then
  ok "user.name=$GNAME  user.email=$GMAIL"
else
  bad "Git 身份未配置 → commit 会失败。在本仓库执行： git config --local user.name <名字> && git config --local user.email <邮箱>"
  FAILED=1
fi

hdr "6. 服务与端口"
# 只统计本机 LISTENING 套接字，避免把到远端的 ESTABLISHED 连接误判为端口占用
port_line(){ netstat -ano 2>/dev/null | grep -E ":$1[[:space:]]" | grep -i "LISTENING" | head -2; }
# 8081 = 本项目后端（ADR-0018）；8080 常被他人实例占用，仅作对照
for p in 8080 8081 3306 5173 5174 11434; do
  L=$(port_line "$p")
  if [ -n "$L" ]; then warn "端口 $p 已被本机监听"; echo "$L" | sed 's/^/         /'; else ok "端口 $p 空闲"; fi
done
if command -v curl >/dev/null 2>&1; then
  TAGS=$(curl -s -m 2 http://127.0.0.1:11434/api/tags 2>/dev/null || echo "")
  if [ -n "$TAGS" ]; then
    if echo "$TAGS" | grep -q '"models":\[\]'; then warn "Ollama 在线但零模型（需 ollama pull）"; else ok "Ollama 在线且已有模型"; fi
  else
    warn "Ollama 未响应"
  fi
fi

hdr "7. 治理文件与规模预算"
repo_gate

hdr "8. 敏感信息快扫（仅提示，不修改）"
HITS=$(grep -rniE '(password|passwd|secret|api[_-]?key)\s*[:=]\s*[^ <]{6,}' \
        --include='*.md' --include='*.sql' --include='*.yml' --include='*.yaml' \
        --exclude-dir=_reference --exclude-dir=node_modules --exclude-dir=.git . 2>/dev/null | head -5)
if [ -z "$HITS" ]; then ok "未发现疑似明文凭据"; else warn "发现疑似明文凭据（请人工确认，勿在报告中抄录值）"; echo "$HITS" | sed 's/^/         /'; fi

hdr "结论"
if [ "$FAILED" = "0" ]; then
  printf "  %s环境满足开工条件（仍须完成 START-CHECKLIST B~E 组）%s\n" "$GRN" "$NC"
else
  printf "  %s存在阻塞项，请在 STATUS.md「未决与风险」登记后再决定是否开工%s\n" "$RED" "$NC"
fi
exit 0
