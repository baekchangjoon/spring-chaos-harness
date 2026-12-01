#!/usr/bin/env bash
# Chaos Monkey for Spring Boot 어댑터(2단계 설계 6.4). 서비스 netns 를 공유하는 일회성 curl 컨테이너로 actuator 를 부른다.
# CM4SB_BASE_URL 이 있으면 호스트 curl 로 그 URL 을 부른다(단위 테스트용).
# status 는 enabled 만이 아니라 assault 내용까지 비교한다 — 잘못된 요청 뒤에도 이전 assault 가 남기 때문(spike 기록).
#   cm4sb.sh latency <svc> <port> <ms>
#   cm4sb.sh error   <svc> <port>
#   cm4sb.sh recover <svc> <port>
#   cm4sb.sh status  <svc> <port> <latency|error> [ms]
set -euo pipefail
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

U="cm4sb.sh <latency|error|recover|status> <serviceContainer> <port> [ms | kind [ms]]"
[ $# -ge 3 ] || usage "$U"
action="$1"; svc="$2"; port="$3"; a4="${4:-}"; a5="${5:-}"

call() { # $1=method $2=path [$3=json]
  local data=()
  [ -n "${3:-}" ] && data=(-H 'Content-Type: application/json' --data "$3")
  if [ -n "${CM4SB_BASE_URL:-}" ]; then
    curl -fsS -X "$1" ${data[@]+"${data[@]}"} "$CM4SB_BASE_URL$2"
  else
    docker run --rm --net "container:$svc" "$(lock curl.image)" -fsS -X "$1" ${data[@]+"${data[@]}"} \
      "http://localhost:$port$2"
  fi
}

OFF='"killApplicationActive":false,"memoryActive":false,"cpuActive":false'

status_of() { # $1=kind $2=ms
  local st as
  st="$(call GET /actuator/chaosmonkey/status)" || die "cm4sb: chaosmonkey/status 조회 실패"
  as="$(call GET /actuator/chaosmonkey/assaults)" || die "cm4sb: chaosmonkey/assaults 조회 실패"
  python3 -c '
import json, sys
st, a, kind, ms = json.loads(sys.argv[1]), json.loads(sys.argv[2]), sys.argv[3], sys.argv[4]
if not st.get("enabled"):
    print("clean")
elif kind == "latency" and a.get("latencyActive") and not a.get("exceptionsActive") \
        and (ms == "" or (str(a.get("latencyRangeStart")) == ms and str(a.get("latencyRangeEnd")) == ms)):
    print("active")
elif kind == "error" and a.get("exceptionsActive") and not a.get("latencyActive"):
    print("active")
else:
    print("mismatch")
' "$st" "$as" "$1" "${2:-}"
}

is_active() { [ "$(status_of "$1" "${2:-}")" = active ]; }

case "$action" in
  latency)
    [ -n "$a4" ] || usage "$U"
    call POST /actuator/chaosmonkey/assaults "{\"level\":1,\"latencyActive\":true,\"latencyRangeStart\":$a4,\"latencyRangeEnd\":$a4,\"exceptionsActive\":false,$OFF}" >/dev/null
    call POST /actuator/chaosmonkey/enable >/dev/null
    wait_until "$WAIT_ACTIVE" is_active latency "$a4" || die "cm4sb: latency 가 관측되지 않았다" ;;
  error)
    call POST /actuator/chaosmonkey/assaults "{\"level\":1,\"latencyActive\":false,\"exceptionsActive\":true,\"exception\":{\"type\":\"org.springframework.dao.DataAccessResourceFailureException\",\"arguments\":[{\"type\":\"java.lang.String\",\"value\":\"chaos\"}]},$OFF}" >/dev/null
    call POST /actuator/chaosmonkey/enable >/dev/null
    wait_until "$WAIT_ACTIVE" is_active error || die "cm4sb: error 가 관측되지 않았다" ;;
  recover)
    call POST /actuator/chaosmonkey/disable >/dev/null
    call POST /actuator/chaosmonkey/assaults "{\"latencyActive\":false,\"exceptionsActive\":false,$OFF}" >/dev/null ;;
  status)
    [ -n "$a4" ] || usage "$U"
    status_of "$a4" "$a5" ;;
  *) usage "$U" ;;
esac
