#!/usr/bin/env bash
# ChaosBlade 자원 어댑터(3단계 설계 5.5). blade 를 stack 범위 prepare 훅에서 대상 컨테이너에 한 번 복사하고(2단계
# chaosblade-net 방식), cpu fullload / mem load 실험을 만든다. 원복은 기록한 UID 로 destroy(1.8.2 는 --target/--action
# 형식 destroy 가 실패한다, spike 기록). mem load 의 --mem-percent 는 호스트 전체 사용률(MemTotal 기준) 목표라
# 컨테이너 바이트 목표를 맞출 수 없어 비교 설정은 MEM_PRESSURE 를 unsupported 로 선언한다(decisions.md). mem 하위 명령은
# 수동 확인용으로 남긴다.
#   chaosblade-res.sh prepare <container>
#   chaosblade-res.sh inject <container> cpu <workers>
#   chaosblade-res.sh inject <container> mem <bytes> <pct>     (bytes 는 인자 계약만 맞추고 쓰지 않는다)
#   chaosblade-res.sh recover|status <container>
set -euo pipefail
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

U="chaosblade-res.sh <prepare|inject|recover|status> <container> [cpu <workers> | mem <bytes> <pct>]"
[ $# -ge 2 ] || usage "$U"
action="$1"; ctr="$2"
DIR=/tmp/chaosblade-res
SF="$(state_file chaosblade-res "$ctr")"

blade() { docker exec "$ctr" "$DIR/blade" "$@"; }

destroy_recorded() {
  local u out
  for u in $(cat "$SF"); do
    out="$(blade destroy "$u" 2>&1)" || die "chaosblade destroy 실패($u): $out"
  done
  rm -f "$SF"
}

create() {
  local out uid
  is_running "$ctr" || die "chaosblade-res: 대상 컨테이너 $ctr 가 실행 중이 아니다"
  if [ -f "$SF" ]; then destroy_recorded; fi # 중단된 실행의 실험이 남았으면 먼저 끝낸다(두 배 부하 방지)
  docker exec "$ctr" test -x "$DIR/blade" || die "chaosblade-res: 대상 컨테이너에 $DIR/blade 가 없다(prepare 실패?)"
  out="$(blade create "$@" 2>&1)" || die "chaosblade create 실패: $out"
  echo "$out" | grep -q '"success":true' || die "chaosblade create 실패: $out"
  uid="$(echo "$out" | sed -n 's/.*"result":"\([^"]*\)".*/\1/p')"
  [ -n "$uid" ] || die "chaosblade create 결과에 UID 가 없다: $out"
  mkdir -p "$STATE_DIR"
  echo "$uid" > "$SF"
}

case "$action" in
  prepare)
    arch="$(server_arch)" || die "chaosblade-res: Docker 서버 아키텍처 조회 실패"
    ver="$(lock chaosblade.version)" || die "chaosblade-res: tools.lock 에 chaosblade.version 이 없다"
    src="$LIB_ROOT/build/tools/chaosblade-${ver}-linux_${arch}"
    [ -x "$src/blade" ] || die "ChaosBlade 가 없다: $src (./gradlew fetchTools 를 먼저 실행한다)"
    out="$(docker cp "$src/." "$ctr:$DIR" 2>&1)" || die "chaosblade-res: 복사 실패: $out" ;;
  inject)
    case "${3:-}" in
      cpu) is_count "${4:-}" || usage "$U"; create cpu fullload --cpu-count "$4" --cpu-percent 100 ;;
      mem) is_count "${5:-}" || usage "$U"; create mem load --mode ram --mem-percent "$5" ;;
      *) usage "$U" ;;
    esac ;;
  recover)
    if ! is_running "$ctr"; then rm -f "$SF"; exit 0; fi
    if [ -f "$SF" ]; then destroy_recorded; fi ;;
  status)
    # 실험 조회 실패를 clean 으로 보지 않는다 — 진단과 함께 실패한다(리뷰 I3)
    if [ -f "$SF" ] && is_running "$ctr"; then
      out="$(blade status "$(head -1 "$SF")" 2>&1)" || die "chaosblade status 실패: $out"
      if echo "$out" | grep -q '"Status":"Success"'; then echo active; exit 0; fi
    fi
    echo clean ;;
  *) usage "$U" ;;
esac
