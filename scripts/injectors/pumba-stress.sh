#!/usr/bin/env bash
# Pumba stress 자원 어댑터(3단계 설계 5.5·5.6). Pumba 를 -d 로 띄우면 stress-ng 보조 컨테이너(tools.lock pumba.stressImage)가
# 생긴다. --inject-cgroup 을 붙여 보조 컨테이너의 cg-inject 가 stress-ng 를 대상 컨테이너 cgroup 안에서 돌리게 한다(같은 cgroup
# = 자원 회계 공유). 기본 모드(--cgroup-parent 로 대상 아래 자식 cgroup)는 Docker Desktop 에서는 대상 docker stats 에 합산됐지만
# GitHub runner(cgroup v2·systemd 드라이버, CI run 46677508304)에서는 합산되지 않아 verifyActive 가 INACTIVE 였다. 보조 컨테이너에는
# test-run 라벨을 붙일 수 없고 Pumba 가 com.gaiaadm.pumba.kind=stress·com.gaiaadm.pumba.target=<대상 ID> 를 붙인다.
# 원복은 2단계 pumba.sh 와 같이 docker stop -t 20(SIGTERM 에 Pumba 가 보조 컨테이너를 지운다) → rm, 남은 보조 컨테이너는
# 그 두 라벨로만 찾아 지운다.
#   pumba-stress.sh inject <container> <runId> <stackId> cpu <workers>
#   pumba-stress.sh inject <container> <runId> <stackId> mem <bytes> <pct>     (pct 는 인자 계약만 맞추고 쓰지 않는다)
#   pumba-stress.sh recover|status <container> <runId> <stackId>
set -euo pipefail
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

U="pumba-stress.sh <inject|recover|status> <container> <runId> <stackId> [cpu <workers> | mem <bytes> <pct>]"
[ $# -ge 4 ] || usage "$U"
action="$1"; ctr="$2"; run="$3"; stack="$4"
pname="pumba-stress-${stack}-$(echo "$ctr" | cut -c1-12)"

target_id() { docker inspect -f '{{.Id}}' "$ctr" 2>/dev/null || echo "$ctr"; }

helpers() {
  docker ps -aq --filter label=com.gaiaadm.pumba.kind=stress --filter "label=com.gaiaadm.pumba.target=$1"
}

helper_running() {
  [ -n "$(docker ps -q --filter label=com.gaiaadm.pumba.kind=stress --filter "label=com.gaiaadm.pumba.target=$1")" ]
}

# Pumba 는 SIGTERM 을 받아야 보조 컨테이너를 지운다 — rm -f(SIGKILL)만 하면 부하가 남는다
stop_pumba() {
  if exists "$pname"; then
    docker stop -t 20 "$pname" >/dev/null || true
    docker rm -f "$pname" >/dev/null
  fi
}

sweep_helpers() {
  local ids
  ids="$(helpers "$1")" || die "pumba-stress: 보조 컨테이너 조회 실패"
  if [ -n "$ids" ]; then
    # shellcheck disable=SC2086
    docker rm -f $ids >/dev/null
  fi
}

case "$action" in
  inject)
    case "${5:-}" in
      cpu) is_count "${6:-}" || usage "$U"; stressors="--cpu $6 --cpu-load 100" ;;
      mem) is_count "${6:-}" || usage "$U"; stressors="--vm 1 --vm-bytes $6 --vm-keep" ;;
      *) usage "$U" ;;
    esac
    tid="$(target_id)"
    target="$(docker inspect -f '{{.Name}}' "$ctr" | sed 's#^/##')" || die "pumba-stress: 대상 $ctr 이름 조회 실패"
    stop_pumba
    sweep_helpers "$tid"
    out="$(docker run -d --name "$pname" --label "test-run=$run" --label "chaos.stack=$stack" --label chaos.helper=true \
      -v /var/run/docker.sock:/var/run/docker.sock "$(lock pumba.image)" \
      stress --duration 120s --inject-cgroup --stress-image "$(lock pumba.stressImage)" --stressors "$stressors" "$target" 2>&1)" \
      || die "pumba-stress: pumba 실행 실패: $out"
    if ! wait_until "$WAIT_ACTIVE" helper_running "$tid"; then
      docker logs "$pname" 2>&1 | tail -5 >&2 || true
      stop_pumba
      sweep_helpers "$tid"
      die "pumba-stress: ${WAIT_ACTIVE}s 안에 stress 보조 컨테이너가 관측되지 않았다"
    fi ;;
  recover)
    stop_pumba
    sweep_helpers "$(target_id)" ;;
  status)
    if helper_running "$(target_id)"; then echo active; else echo clean; fi ;;
  *) usage "$U" ;;
esac
