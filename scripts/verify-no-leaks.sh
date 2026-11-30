#!/usr/bin/env bash
# 스위트 종료 후 누수 검증 게이트(REQ-049). build/chaos/run-ids.txt 의 실행 ID 마다
# test-run=<id> 라벨이 붙은 컨테이너·네트워크·이미지가 0 인지 확인한다. 이 테스트가 만든 것만 본다.
#   --all-labels : 전용 러너(CI)에서 키 단독 필터(label=test-run)도 0 인지 추가 확인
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
  echo "run-ids.txt 없음 — 이번 빌드에서 스택을 띄우지 않았다"
fi

if [[ "${1:-}" == "--all-labels" ]]; then
  check "label=test-run"
fi

if [[ "$leaks" != "0" ]]; then
  echo "누수 검증 실패" >&2
  exit 1
fi
echo "누수 0"
