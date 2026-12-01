#!/usr/bin/env bash
# ChaosBlade network 어댑터(2단계 설계 6.4). 의존성 netns 를 공유하는 사이드카(netshoot)에 blade 를 넣고 실행한다.
# 실험 상태(chaosblade.dat)는 사이드카 안에 있어 실행끼리 섞이지 않는다. 원복은 기록해 둔 UID 로 destroy.
# ChaosBlade network 에는 연결 거부(reject) 액션이 없다 — drop(블랙홀)과 delay 만 쓴다.
# 액션마다 포트 플래그 이름이 다르다: delay 는 --local-port, drop 은 --destination-port(spike 기록).
#   chaosblade-net.sh prepare|cleanup <depContainer> <depPort> <runId> <stackId>
#   chaosblade-net.sh latency <depContainer> <depPort> <runId> <stackId> <ms>
#   chaosblade-net.sh blackhole|recover <depContainer> <depPort> <runId> <stackId>
#   chaosblade-net.sh status <depContainer> <depPort> <runId> <stackId> <latency|blackhole>
set -euo pipefail
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

U="chaosblade-net.sh <prepare|cleanup|latency|blackhole|recover|status> <depContainer> <depPort> <runId> <stackId> [ms|kind]"
[ $# -ge 5 ] || usage "$U"
action="$1"; dep="$2"; port="$3"; run="$4"; stack="$5"; arg="${6:-}"
side="cb-${stack}-$(echo "$dep" | cut -c1-12)"
IFACE='IF=$(ip route show default | awk "{print \$5}" | head -1); [ -n "$IF" ] || IF=eth0'

sx() { docker exec "$side" sh -c "$1"; }

create() { # blade create ... → UID 를 사이드카에 기록
  local out uid
  out="$(sx "$IFACE; /opt/cb/blade create $1")" || die "chaosblade create 실패: $out"
  echo "$out" | grep -q '"success":true' || die "chaosblade create 실패: $out"
  uid="$(echo "$out" | sed -n 's/.*"result":"\([^"]*\)".*/\1/p')"
  sx "echo $uid >> /opt/cb/uids"
}

status_of() {
  local s
  s="$(sx "$IFACE; l=0; d=0; tc qdisc show dev \$IF | grep -q netem && l=1; iptables -S INPUT | grep -q -- '--dport $port -j DROP' && d=1; echo \$l\$d")" || die "chaosblade-net: 사이드카 상태 조회 실패: $s"
  case "$s" in
    00) echo clean ;;
    10) [ "$1" = latency ] && echo active || echo mismatch ;;
    01) [ "$1" = blackhole ] && echo active || echo mismatch ;;
    *) echo mismatch ;;
  esac
}

case "$action" in
  prepare)
    arch="$(server_arch)" || die "chaosblade-net: Docker 서버 아키텍처 조회 실패"
    ver="$(lock chaosblade.version)" || die "chaosblade-net: tools.lock 에 chaosblade.version 이 없다"
    src="$LIB_ROOT/build/tools/chaosblade-${ver}-linux_${arch}"
    [ -x "$src/blade" ] || die "ChaosBlade 가 없다: $src (./gradlew fetchTools 를 먼저 실행한다)"
    if exists "$side"; then docker rm -f "$side" >/dev/null; fi
    docker run -d --name "$side" --label "test-run=$run" --label "chaos.stack=$stack" --label chaos.helper=true \
      --net "container:$dep" --cap-add NET_ADMIN "$(lock netshoot.image)" sleep infinity >/dev/null
    docker cp "$src/." "$side:/opt/cb" >/dev/null ;;
  cleanup)
    if exists "$side"; then docker rm -f "$side" >/dev/null; fi ;;
  latency)
    [ -n "$arg" ] || usage "$U"
    exists "$side" || die "사이드카 $side 가 없다(prepare 실패?)"
    create "network delay --time $arg --interface \$IF --local-port $port" ;;
  blackhole)
    exists "$side" || die "사이드카 $side 가 없다(prepare 실패?)"
    create "network drop --destination-port $port --network-traffic in" ;;
  recover)
    # 사이드카가 없으면 장애(의존성 netns 의 tc/iptables)를 지울 수단이 없다 — 성공으로 넘기지 않는다
    exists "$side" || die "사이드카 $side 가 없어 원복할 수 없다(장애가 남았을 수 있다)"
    sx 'for u in $(cat /opt/cb/uids 2>/dev/null); do /opt/cb/blade destroy "$u" >/dev/null 2>&1 || true; done; : > /opt/cb/uids' ;;
  status)
    [ -n "$arg" ] || usage "$U"
    exists "$side" || { echo mismatch; exit 0; }
    status_of "$arg" ;;
  *) usage "$U" ;;
esac
