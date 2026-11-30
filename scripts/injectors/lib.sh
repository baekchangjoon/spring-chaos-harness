# 어댑터 스크립트 공용(2단계 설계 6.4). bash 3.2 호환. source 해서 쓴다.
# 규약: status 는 active | clean | mismatch 한 단어, 알 수 없는 action 은 exit 2.
LIB_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
LOCK="${TOOLS_LOCK:-$LIB_ROOT/scripts/tools.lock}"
WAIT_ACTIVE="${CHAOS_WAIT_ACTIVE_SECONDS:-20}"

lock() { grep "^$1=" "$LOCK" | head -1 | cut -d= -f2-; }

die() { echo "$*" >&2; exit 1; }

usage() { echo "usage: $1" >&2; exit 2; }

# 컨테이너 존재 여부. 없으면 1, Docker 오류(데몬 미가용 등)는 그대로 실패시킨다.
exists() {
  local out
  if out="$(docker inspect -f '{{.Id}}' "$1" 2>&1)"; then return 0; fi
  case "$out" in
    *"No such"*|*"no such"*) return 1 ;;
    *) die "docker 오류: $out" ;;
  esac
}

# $1=상한(초), 나머지=명령. 명령이 성공할 때까지 0.5초 간격으로 기다린다.
wait_until() {
  local limit="$1"; shift
  local i=0
  while [ "$i" -lt $((limit * 2)) ]; do
    if "$@"; then return 0; fi
    sleep 0.5
    i=$((i + 1))
  done
  return 1
}

# Docker 서버 아키텍처(arm64|amd64)
server_arch() { docker version -f '{{.Server.Arch}}'; }
