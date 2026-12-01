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

# ---- 3단계 자원 어댑터 공용(설계 5.5). 상태 파일은 호스트에 둔다 — 대상 컨테이너가 죽어도 recover 가 지울 수 있게.
STATE_DIR="${CHAOS_STATE_DIR:-$LIB_ROOT/build/chaos-state}"
# 테스트용 재정의: 컨테이너 안 /proc 위치와 kill 명령(가짜 docker 가 스크립트를 로컬에서 실행할 때 쓴다)
PROC_ROOT="${CHAOS_PROC_ROOT:-/proc}"
KILL_CMD="${CHAOS_KILL:-kill}"

# $1=도구 이름, $2=컨테이너 → 상태 파일 경로
state_file() { echo "$STATE_DIR/$1-$(echo "$2" | cut -c1-12).state"; }

# 컨테이너가 실행 중이면 0. 없거나 멈췄으면 1, Docker 오류(데몬 미가용 등)는 실패.
is_running() {
  local out
  if out="$(docker inspect -f '{{.State.Running}}' "$1" 2>&1)"; then [ "$out" = true ]; return; fi
  case "$out" in
    *"No such"*|*"no such"*) return 1 ;;
    *) die "docker 오류: $out" ;;
  esac
}

# $1=컨테이너, $2=표식, 나머지=PID. 각 PID 의 cmdline 에 표식이 있을 때만 그 프로세스 그룹과 PID 에 TERM 을 보낸다
# (재기동 뒤 PID 가 재사용되면 다른 프로세스를 죽이지 않게, REQ-131).
kill_marked() {
  local ctr="$1" marker="$2" p list=""
  shift 2
  for p in "$@"; do
    case "$p" in ''|*[!0-9]*) ;; *) list="$list $p" ;; esac
  done
  [ -n "$list" ] || return 0
  docker exec "$ctr" sh -c "for p in$list; do if tr '\\000' ' ' < $PROC_ROOT/\$p/cmdline 2>/dev/null | grep -q -- '$marker'; then $KILL_CMD -TERM -\$p 2>/dev/null; $KILL_CMD -TERM \$p 2>/dev/null; fi; done; true"
}

# $1=컨테이너, $2=표식, 나머지=PID → 표식이 맞는 살아 있는 PID 가 있으면 0.
# exec 실패는 "살아 있는 PID 없음"이 아니다 — status 가 clean 을 내지 않게 진단과 함께 실패한다(리뷰 I3)
any_marked_alive() {
  local ctr="$1" marker="$2" out
  shift 2
  [ $# -gt 0 ] || return 1
  out="$(docker exec "$ctr" sh -c "for p in $*; do tr '\\000' ' ' < $PROC_ROOT/\$p/cmdline 2>/dev/null | grep -q -- '$marker' && echo alive; done; true")" \
    || die "docker exec 실패($ctr): 표식 프로세스를 확인할 수 없다"
  echo "$out" | grep -q alive
}

# $1=컨테이너, $2=개수, $3=명령(sh 문법) → 컨테이너 안에서 setsid 로 개수만큼 띄우고 PID 를 한 줄씩 출력한다.
# setsid 로 새 세션(프로세스 그룹)을 만들어 recover 가 파이프라인 자식까지 그룹 단위로 끝낼 수 있게 한다.
launch_detached() {
  local ctr="$1" n="$2" cmd="$3" script="" i=0
  while [ "$i" -lt "$n" ]; do
    script="$script setsid $cmd </dev/null >/dev/null 2>&1 & echo \$!;"
    i=$((i + 1))
  done
  docker exec "$ctr" sh -c "command -v setsid >/dev/null 2>&1 || { echo '대상 컨테이너에 setsid 가 없다' >&2; exit 3; };$script"
}

# 양의 정수인가
is_count() { case "$1" in ''|*[!0-9]*|0) return 1 ;; *) return 0 ;; esac; }
