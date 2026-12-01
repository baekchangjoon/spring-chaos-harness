#!/usr/bin/env bash
# tc netem + iptables 어댑터(2단계 설계 6.4). 의존성 컨테이너의 netns 에 일회성 netshoot 컨테이너로 장애를 건다.
#   netem.sh latency|refuse|reset|blackhole <depContainer> <depPort> <runId> <stackId> [ms]
#   netem.sh recover <depContainer> <depPort> <runId> <stackId>
#   netem.sh status  <depContainer> <depPort> <runId> <stackId> <latency|refuse|reset|blackhole>
# refuse 와 reset 은 같은 규칙(REJECT --reject-with tcp-reset)이다 — iptables 로는 둘을 구분할 수 없다(spike 기록).
set -euo pipefail
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

U="netem.sh <latency|refuse|reset|blackhole|recover|status> <depContainer> <depPort> <runId> <stackId> [ms|kind]"
[ $# -ge 5 ] || usage "$U"
action="$1"; dep="$2"; port="$3"; run="$4"; stack="$5"; arg="${6:-}"

nx() { # netshoot 를 의존성 netns 에서 실행(라벨: 실패 경로에서 남으면 스윕 대상)
  docker run --rm --label "test-run=$run" --label "chaos.stack=$stack" --label chaos.helper=true \
    --net "container:$dep" --cap-add NET_ADMIN -e PORT="$port" -e MS="$arg" "$(lock netshoot.image)" sh -c "$1"
}
IFACE='IF=$(ip route show default | awk "{print \$5}" | head -1); [ -n "$IF" ] || IF=eth0'
REJECT='-p tcp --dport $PORT -j REJECT --reject-with tcp-reset'
DROP='-p tcp --dport $PORT -j DROP'

state() { # latency/reject/drop 존재를 "L R D" 형태로(1/0)
  nx "$IFACE; l=0; r=0; d=0; tc qdisc show dev \$IF | grep -q netem && l=1; iptables -C INPUT $REJECT 2>/dev/null && r=1; iptables -C INPUT $DROP 2>/dev/null && d=1; echo \$l \$r \$d"
}

status_of() { # $1=kind → active|clean|mismatch
  local s l r d
  s="$(state)" || die "netem: 상태 조회 실패: $s"
  l="${s%% *}"; r="$(echo "$s" | cut -d' ' -f2)"; d="${s##* }"
  if [ "$l$r$d" = "000" ]; then echo clean; return; fi
  case "$1" in
    latency) [ "$l$r$d" = "100" ] && echo active || echo mismatch ;;
    refuse|reset) [ "$l$r$d" = "010" ] && echo active || echo mismatch ;;
    blackhole) [ "$l$r$d" = "001" ] && echo active || echo mismatch ;;
    *) usage "$U" ;;
  esac
}

case "$action" in
  latency)
    [ -n "$arg" ] || usage "$U"
    nx "$IFACE; tc qdisc replace dev \$IF root netem delay \${MS}ms" ;;
  refuse|reset)
    nx "iptables -I INPUT $REJECT" ;;
  blackhole)
    nx "iptables -I INPUT $DROP" ;;
  recover)
    # 걸려 있지 않아도 성공(멱등). docker 자체 오류는 실패로 전파된다.
    nx "$IFACE; tc qdisc del dev \$IF root 2>/dev/null || true; while iptables -D INPUT $REJECT 2>/dev/null; do :; done; while iptables -D INPUT $DROP 2>/dev/null; do :; done" ;;
  status)
    [ -n "$arg" ] || usage "$U"
    status_of "$arg" ;;
  *) usage "$U" ;;
esac
