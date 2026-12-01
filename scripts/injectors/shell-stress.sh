#!/usr/bin/env bash
# shellcheck disable=SC2034  # action·ctr·TOOL·MARK 는 pidtool.sh 가 쓴다
# 기준 자원 어댑터 shell-stress(3단계 설계 5.5): 도구 없이 대상 컨테이너의 sh 로 부하를 건다.
# CPU 는 워커 수만큼 `while :; do :; done`, 메모리는 `head -c <bytes> /dev/zero | tail | sleep 3600`(tail 이 개행 없는 입력
# 전체를 쥔 채 sleep 에 쓰려다 막혀 점유가 유지된다). PID 는 호스트 상태 파일에 두고, recover 는 cmdline 표식을 확인한 뒤
# 프로세스 그룹째 끝낸다. 대상 이미지에 sh·head·tail·sleep·setsid 가 있어야 한다.
#   shell-stress.sh inject <container> cpu <workers>
#   shell-stress.sh inject <container> mem <bytes> <pct>     (pct 는 인자 계약만 맞추고 쓰지 않는다)
#   shell-stress.sh recover|status <container>
set -euo pipefail
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

U="shell-stress.sh <inject|recover|status> <container> [cpu <workers> | mem <bytes> <pct>]"
[ $# -ge 2 ] || usage "$U"
action="$1"; ctr="$2"
TOOL=shell-stress
MARK=chaos-shell-stress

cmd_for() {
  case "${1:-}" in
    cpu) is_count "${2:-}" || return 1; echo "$2|sh -c 'while :; do :; done' $MARK" ;;
    mem) is_count "${2:-}" || return 1; echo "1|sh -c 'head -c $2 /dev/zero | tail | sleep 3600' $MARK" ;;
    *) return 1 ;;
  esac
}
pre_inject() { :; }
do_prepare() { usage "$U"; }
[ "$action" = prepare ] && usage "$U"

. "$(dirname "${BASH_SOURCE[0]}")/pidtool.sh"
