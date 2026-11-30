#!/usr/bin/env bash
# 대상 서비스 이미지 빌드 — ./gradlew buildImages 의 하위호환 래퍼(REQ-044).
#
# 빌드 근거는 설정 파일(-Pchaos.config, 기본 chaos-harness.yaml)의 targets[].source 하나다.
# 대상 서비스 레포는 이 저장소와 같은 부모 디렉터리(sibling)에 둔다. petclinic 은 PETCLINIC_DIR 로 바꿀 수 있다.
#
# 사용법: ./scripts/build-images.sh [대상이름 ...]   (인자 없으면 전체, 옛 이름 authuser 는 auth-user)
#   CHAOS_CONFIG=config/ci-public.yaml ./scripts/build-images.sh petclinic
set -euo pipefail

HARNESS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
targets=()
for t in "$@"; do
  [[ "$t" == "authuser" ]] && t="auth-user"
  targets+=("$t")
done
csv="$(IFS=,; echo "${targets[*]:-}")"

args=(buildImages "-Pchaos.targets=${csv}")
[[ -n "${CHAOS_CONFIG:-}" ]] && args+=("-Pchaos.config=${CHAOS_CONFIG}")
cd "$HARNESS_DIR"
exec ./gradlew "${args[@]}"
