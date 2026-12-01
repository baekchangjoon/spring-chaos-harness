#!/usr/bin/env bash
# shellcheck disable=SC2034  # action·ctr·TOOL·MARK 는 pidtool.sh 가 쓴다
# stress-ng 자원 어댑터(3단계 설계 5.5). 정적 바이너리(fetchTools 가 tools.lock 의 stressng.image 에서 꺼낸다)를
# stack 범위 prepare 훅에서 대상 컨테이너에 한 번 복사하고, inject 는 setsid 로 띄운다. 원복은 PID 파일 + cmdline 확인.
#   stress-ng.sh prepare <container>
#   stress-ng.sh inject <container> cpu <workers>
#   stress-ng.sh inject <container> mem <bytes> <pct>     (pct 는 인자 계약만 맞추고 쓰지 않는다)
#   stress-ng.sh recover|status <container>
set -euo pipefail
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

U="stress-ng.sh <prepare|inject|recover|status> <container> [cpu <workers> | mem <bytes> <pct>]"
[ $# -ge 2 ] || usage "$U"
action="$1"; ctr="$2"
TOOL=stress-ng
BIN=/tmp/chaos-stress-ng
MARK=chaos-stress-ng

cmd_for() {
  case "${1:-}" in
    cpu) is_count "${2:-}" || return 1; echo "1|$BIN --cpu $2 --cpu-load 100 --timeout 120s" ;;
    mem) is_count "${2:-}" || return 1; echo "1|$BIN --vm 1 --vm-bytes $2 --vm-keep --timeout 120s" ;;
    *) return 1 ;;
  esac
}

pre_inject() {
  docker exec "$ctr" test -x "$BIN" || die "stress-ng: 대상 컨테이너에 $BIN 이 없다(prepare 실패?)"
}

do_prepare() {
  local arch src out
  arch="$(server_arch)" || die "stress-ng: Docker 서버 아키텍처 조회 실패"
  src="$LIB_ROOT/build/tools/stress-ng-${arch}/stress-ng"
  [ -x "$src" ] || die "stress-ng 바이너리가 없다: $src (./gradlew fetchTools 를 먼저 실행한다)"
  out="$(docker cp "$src" "$ctr:$BIN" 2>&1)" || die "stress-ng: 바이너리 복사 실패: $out"
}

. "$(dirname "${BASH_SOURCE[0]}")/pidtool.sh"
