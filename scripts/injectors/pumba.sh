#!/usr/bin/env bash
# Pumba 어댑터(2단계 설계 6.4). Pumba 를 -d 로 띄워 의존성 컨테이너에 netem 을 건다. 원복은 docker stop(SIGTERM 에
# Pumba 가 qdisc 를 지운다). Pumba 기본 지터(10ms·20%)를 없애려 --jitter 0 을 준다(spike 기록).
#   pumba.sh latency <depContainer> <runId> <stackId> <ms>
#   pumba.sh blackhole <depContainer> <runId> <stackId>
#   pumba.sh recover <depContainer> <runId> <stackId>
#   pumba.sh status <depContainer> <runId> <stackId> <latency|blackhole>
#   pumba.sh qdisc  <depContainer> <runId> <stackId>        (원시 qdisc 출력, self-test 용)
set -euo pipefail
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

U="pumba.sh <latency|blackhole|recover|status|qdisc> <depContainer> <runId> <stackId> [ms|kind]"
[ $# -ge 4 ] || usage "$U"
action="$1"; dep="$2"; run="$3"; stack="$4"; arg="${5:-}"
pname="pumba-${stack}-$(echo "$dep" | cut -c1-12)"

qdisc() {
  docker run --rm --label "test-run=$run" --label "chaos.stack=$stack" --label chaos.helper=true \
    --net "container:$dep" --cap-add NET_ADMIN "$(lock netshoot.image)" tc qdisc show dev eth0
}

status_of() {
  local q
  q="$(qdisc)" || die "pumba: qdisc 조회 실패: $q"
  if ! echo "$q" | grep -q netem; then echo clean; return; fi
  case "$1" in
    latency) echo "$q" | grep -q "delay" && ! echo "$q" | grep -q "loss" && echo active || echo mismatch ;;
    blackhole) echo "$q" | grep -q "loss 100%" && echo active || echo mismatch ;;
    *) usage "$U" ;;
  esac
}

is_active() { [ "$(status_of "$1")" = active ]; }

# Pumba 는 SIGTERM 을 받아야 qdisc 를 지운다 — rm -f(SIGKILL)만 하면 장애가 남는다
stop_pumba() {
  if exists "$pname"; then
    docker stop -t 20 "$pname" >/dev/null || true
    docker rm -f "$pname" >/dev/null
  fi
}

start() { # $1=kind, 나머지=pumba netem 하위 명령
  local kind="$1"; shift
  local target
  target="$(docker inspect -f '{{.Name}}' "$dep" | sed 's#^/##')" || die "pumba: 대상 $dep 이름 조회 실패"  # Pumba 는 이름(또는 re2:)으로 대상을 찾는다
  stop_pumba
  docker run -d --name "$pname" --label "test-run=$run" --label "chaos.stack=$stack" --label chaos.helper=true \
    -v /var/run/docker.sock:/var/run/docker.sock "$(lock pumba.image)" \
    netem --duration 10m --tc-image "$(lock pumba.tcImage)" "$@" "$target" >/dev/null
  if ! wait_until "$WAIT_ACTIVE" is_active "$kind"; then
    docker logs "$pname" 2>&1 | tail -5 >&2 || true
    stop_pumba
    die "pumba: ${WAIT_ACTIVE}s 안에 $kind 가 관측되지 않았다"
  fi
}

case "$action" in
  latency)
    [ -n "$arg" ] || usage "$U"
    start latency delay --time "$arg" --jitter 0 ;;
  blackhole)
    start blackhole loss --percent 100 ;;
  recover)
    stop_pumba ;;
  status)
    [ -n "$arg" ] || usage "$U"
    status_of "$arg" ;;
  qdisc)
    qdisc ;;
  *) usage "$U" ;;
esac
