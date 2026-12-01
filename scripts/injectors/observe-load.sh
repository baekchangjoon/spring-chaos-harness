#!/usr/bin/env bash
# 자원 장애 확인(3단계 설계 5.4). 도구 자기 보고가 아니라 하니스 밖 `docker stats` 로 서비스 컨테이너 부하를 본다.
#   observe-load.sh <cpu|mem> <container> <expect-active|expect-clean> <threshold>
# cpu 임계값은 제한 대비 %, mem 임계값은 MiB 다.
#   expect-active: 임계값 이상이 2회 연속이면 active. 벽시계 기한 안에 못 보면 clean.
#   expect-clean : 임계값 미만이 3회 연속이면 clean. 벽시계 기한 안에 못 보면 active.
# 컨테이너가 없거나 멈췄으면 clean(사망 처리는 하니스가 따로 한다). "--"·빈 샘플은 임계값 미만으로 본다
# (컨테이너 시작 직후 docker stats 가 값을 못 낸다).
# 재정의(테스트용): OBSERVE_DEADLINE_SEC(기본 25), OBSERVE_INTERVAL_SEC(기본 1).
set -euo pipefail
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

U="observe-load.sh <cpu|mem> <container> <expect-active|expect-clean> <threshold>"
[ $# -eq 4 ] || usage "$U"
metric="$1"; ctr="$2"; mode="$3"; threshold="$4"
case "$metric" in cpu|mem) ;; *) usage "$U" ;; esac
case "$mode" in expect-active) need=2 ;; expect-clean) need=3 ;; *) usage "$U" ;; esac
echo "$threshold" | grep -Eq '^[0-9]+(\.[0-9]+)?$' || usage "$U"
deadline="${OBSERVE_DEADLINE_SEC:-25}"
interval="${OBSERVE_INTERVAL_SEC:-1}"

# 컨테이너 실행 여부. 없으면 1, Docker 오류는 실패.
running() {
  local out
  if out="$(docker inspect -f '{{.State.Running}}' "$ctr" 2>&1)"; then [ "$out" = true ]; return; fi
  case "$out" in
    *"No such"*|*"no such"*) return 1 ;;
    *) die "observe-load: docker 오류: $out" ;;
  esac
}

# 샘플 1개를 수치로(cpu %, mem MiB). 값이 없으면 빈 문자열.
sample() {
  local line
  line="$(docker stats --no-stream --format '{{.CPUPerc}}|{{.MemUsage}}' "$ctr" 2>/dev/null)" || { echo ""; return; }
  if [ "$metric" = cpu ]; then
    echo "${line%%|*}" | awk '{ v=$0; sub(/%.*/, "", v); if (v ~ /^[0-9]+(\.[0-9]+)?$/) print v }'
  else
    echo "${line#*|}" | awk '{
      split($0, p, "/"); v=p[1]; gsub(/ /, "", v)
      if (match(v, /^[0-9]+(\.[0-9]+)?/)) {
        n=substr(v, 1, RLENGTH); u=substr(v, RLENGTH + 1)
        if (u == "B") n=n/1048576; else if (u == "KiB" || u == "kB" || u == "KB") n=n/1024;
        else if (u == "GiB" || u == "GB") n=n*1024; else if (u != "MiB" && u != "MB") exit
        print n
      }
    }'
  fi
}

above() { awk -v a="$1" -v b="$threshold" 'BEGIN { exit !(a >= b) }'; }

start="$(date +%s)"
streak=0
while :; do
  if ! running; then echo clean; exit 0; fi
  v="$(sample)"
  hit=0
  if [ -n "$v" ] && above "$v"; then hit=1; fi
  if [ "$mode" = expect-active ]; then
    if [ "$hit" = 1 ]; then streak=$((streak + 1)); else streak=0; fi
  else
    if [ "$hit" = 0 ]; then streak=$((streak + 1)); else streak=0; fi
  fi
  if [ "$streak" -ge "$need" ]; then
    [ "$mode" = expect-active ] && echo active || echo clean
    exit 0
  fi
  if [ $(( $(date +%s) - start )) -ge "$deadline" ]; then
    [ "$mode" = expect-active ] && echo clean || echo active
    exit 0
  fi
  sleep "$interval"
done
