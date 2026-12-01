#!/usr/bin/env bash
# 스위트 종료 후 누수 검증 게이트(REQ-049). build/chaos/run-ids.txt 의 실행 ID 마다
# test-run=<id> 라벨이 붙은 컨테이너·네트워크·이미지가 0 인지 확인한다. 이 테스트가 만든 것만 본다.
#   --all-labels  : 전용 러너(CI)에서 키 단독 필터(label=test-run)도 0 인지 추가 확인
#   --allow-empty : run-ids.txt 가 없어도 통과(스택을 띄우지 않은 빌드). 기본은 실패 — 공허한 통과를 막는다
#   --tc-image    : 전용 러너(CI)에서 Pumba tc 보조 이미지(tools.lock pumba.tcImage, TOOLS_LOCK 로 재정의) 컨테이너가 0 인지
#                   추가 확인(Pumba 가 라벨 없이 띄우므로 라벨 검사로 잡히지 않는다, REQ-099). 호스트 전역이라 로컬에서는 쓰지 않는다
#   --stress-image: Pumba stress 보조 컨테이너가 0 인지 추가 확인(REQ-153). test-run 라벨을 붙일 수 없어 Pumba 가 붙이는
#                   com.gaiaadm.pumba.kind=stress 라벨과 stress 이미지(tools.lock pumba.stressImage, TOOLS_LOCK 로 재정의)
#                   조상으로 찾는다. 호스트 전역 검사다 — 같은 호스트에서 다른 Pumba stress 를 돌리는 중이면 쓰지 않는다
set -euo pipefail

HARNESS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
IDS_FILE="$HARNESS_DIR/build/chaos/run-ids.txt"
leaks=0

count() { # $1=kind $2=filter
  case "$1" in
    container) docker ps -aq --filter "$2" | wc -l ;;
    network)   docker network ls -q --filter "$2" | wc -l ;;
    image)     docker images -q --filter "$2" | wc -l ;;
  esac
}

check() { # $1=filter
  for kind in container network image; do
    n=$(count "$kind" "$1" | tr -d ' ')
    if [[ "$n" != "0" ]]; then
      echo "LEAK  $kind × $n  ($1)" >&2
      leaks=1
    fi
  done
}

if [[ -f "$IDS_FILE" ]]; then
  while IFS= read -r id; do
    [[ -z "$id" ]] && continue
    check "label=test-run=$id"
  done < "$IDS_FILE"
else
  if [[ " $* " == *" --allow-empty "* ]]; then
    echo "run-ids.txt 없음 — 이번 빌드에서 스택을 띄우지 않았다(--allow-empty)"
  else
    echo "run-ids.txt 없음 — 점검할 실행 ID 가 없다. 테스트를 먼저 실행하거나 --allow-empty 를 쓴다" >&2
    exit 1
  fi
fi

if [[ " $* " == *" --all-labels "* ]]; then
  check "label=test-run"
fi

if [[ " $* " == *" --tc-image "* ]]; then
  lockf="${TOOLS_LOCK:-$HARNESS_DIR/scripts/tools.lock}"
  tc="$(grep '^pumba.tcImage=' "$lockf" | head -1 | cut -d= -f2-)"
  if [[ -n "$tc" ]] && tcid="$(docker image inspect -f '{{.Id}}' "$tc" 2>/dev/null)"; then
    n=$(docker ps -aq --filter "ancestor=$tcid" | wc -l | tr -d ' ')
    if [[ "$n" != "0" ]]; then
      echo "LEAK  container × $n  (ancestor=$tc)" >&2
      leaks=1
    fi
  fi
fi

if [[ " $* " == *" --stress-image "* ]]; then
  n=$(docker ps -aq --filter label=com.gaiaadm.pumba.kind=stress | wc -l | tr -d ' ')
  if [[ "$n" != "0" ]]; then
    echo "LEAK  container × $n  (label=com.gaiaadm.pumba.kind=stress)" >&2
    leaks=1
  fi
  lockf="${TOOLS_LOCK:-$HARNESS_DIR/scripts/tools.lock}"
  si="$(grep '^pumba.stressImage=' "$lockf" | head -1 | cut -d= -f2- || true)"
  if [[ -n "$si" ]] && siid="$(docker image inspect -f '{{.Id}}' "$si" 2>/dev/null)"; then
    n=$(docker ps -aq --filter "ancestor=$siid" | wc -l | tr -d ' ')
    if [[ "$n" != "0" ]]; then
      echo "LEAK  container × $n  (ancestor=$si)" >&2
      leaks=1
    fi
  fi
fi

if [[ "$leaks" != "0" ]]; then
  echo "누수 검증 실패" >&2
  exit 1
fi
echo "누수 0"
