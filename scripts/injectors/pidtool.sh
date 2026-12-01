# shellcheck shell=bash disable=SC2154  # TOOL·MARK·U·ctr·action 은 source 하는 어댑터가 정한다
# PID 파일 방식 자원 어댑터 공용 본문(shell-stress·stress-ng). 호출 전에 TOOL, MARK, U, ctr, action 과
# cmd_for <cpu|mem> <args…> 함수(명령 문자열과 개수 "n|cmd" 를 출력)를 정한다.
SF="$(state_file "$TOOL" "$ctr")"

# 이전 inject 의 PID 파일이 남았으면(중단된 실행) 그 프로세스를 먼저 정리한다 — 두 배 부하 방지(Review Focus 4)
cleanup_previous() {
  if [ -f "$SF" ]; then
    if is_running "$ctr"; then
      # shellcheck disable=SC2046
      kill_marked "$ctr" "$MARK" $(cat "$SF") || die "$TOOL: 이전 부하 정리 실패"
    fi
    rm -f "$SF"
  fi
}

pid_inject() {
  local spec n cmd out pids count
  spec="$(cmd_for "$@")" || usage "$U"
  n="${spec%%|*}"; cmd="${spec#*|}"
  is_running "$ctr" || die "$TOOL: 대상 컨테이너 $ctr 가 실행 중이 아니다"
  cleanup_previous
  pre_inject
  out="$(launch_detached "$ctr" "$n" "$cmd" 2>&1)" || die "$TOOL: 부하 실행 실패: $out"
  pids="$(echo "$out" | grep -E '^[0-9]+$' | tr '\n' ' ')"
  count="$(echo "$pids" | wc -w | tr -d ' ')"
  if [ "$count" != "$n" ]; then
    # shellcheck disable=SC2086
    kill_marked "$ctr" "$MARK" $pids || true
    die "$TOOL: 부하 프로세스 $n 개 중 $count 개만 시작됐다: $out"
  fi
  mkdir -p "$STATE_DIR"
  echo "$pids" > "$SF"
}

pid_recover() {
  if ! is_running "$ctr"; then
    rm -f "$SF" # 컨테이너가 없거나 멈췄다 — 프로세스도 없다. 원복 실패로 번지지 않게 성공으로 끝낸다
    return 0
  fi
  if [ -f "$SF" ]; then
    # shellcheck disable=SC2046
    kill_marked "$ctr" "$MARK" $(cat "$SF") || die "$TOOL: 부하 프로세스 정리 실패"
    rm -f "$SF"
  fi
}

pid_status() {
  # shellcheck disable=SC2046
  if [ -f "$SF" ] && is_running "$ctr" && any_marked_alive "$ctr" "$MARK" $(cat "$SF"); then
    echo active
  else
    echo clean
  fi
}

case "$action" in
  inject) shift 2; pid_inject "$@" ;;
  recover) pid_recover ;;
  status) pid_status ;;
  prepare) shift 2; do_prepare "$@" ;;
  *) usage "$U" ;;
esac
