#!/usr/bin/env bash
# 대상 서비스 6개의 카오스 테스트용 Docker 이미지를 빌드한다.
#
# 전제: 대상 서비스 레포들이 이 저장소와 같은 부모 디렉터리(sibling)에 클론돼 있어야 한다.
#
#   <workspace>/
#     ├── spring-chaos-harness/        (이 저장소)
#     ├── tainted-spring-diary/
#     ├── tainted-spring-analytics/
#     ├── tainted-spring-mindgraph/
#     ├── tainted-spring-auth-user/
#     └── tainted-spring-community/
#
# petclinic 은 기본적으로 sibling `spring-petclinic/` 을 찾고, 없으면 PETCLINIC_DIR 로 지정한다.
#   PETCLINIC_DIR=/path/to/spring-petclinic ./scripts/build-images.sh
#
# 사용법: ./scripts/build-images.sh [서비스명 ...]   (인자 없으면 전체)

set -euo pipefail

HARNESS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORKSPACE_DIR="$(dirname "$HARNESS_DIR")"
PETCLINIC_DIR="${PETCLINIC_DIR:-$WORKSPACE_DIR/spring-petclinic}"

# 이미지태그:소스디렉터리 (Targets.java 의 image 값과 반드시 일치해야 한다)
TAINTED_SERVICES=(
  "chaos-diary:tainted-spring-diary"
  "chaos-analytics:tainted-spring-analytics"
  "chaos-mindgraph:tainted-spring-mindgraph"
  "chaos-authuser:tainted-spring-auth-user"
  "chaos-community:tainted-spring-community"
)

build_tainted() {
  local image_name="$1" source_dir="$2"
  local abs_dir="$WORKSPACE_DIR/$source_dir"

  if [[ ! -d "$abs_dir" ]]; then
    echo "SKIP  $image_name — 소스 디렉터리 없음: $abs_dir" >&2
    return 1
  fi
  echo "BUILD $image_name:local  <-  $abs_dir"
  docker build -t "$image_name:local" "$abs_dir"
}

build_petclinic() {
  if [[ ! -d "$PETCLINIC_DIR" ]]; then
    echo "SKIP  chaos-petclinic — 소스 디렉터리 없음: $PETCLINIC_DIR (PETCLINIC_DIR 로 지정 가능)" >&2
    return 1
  fi

  echo "BUILD chaos-petclinic:local  <-  $PETCLINIC_DIR"
  # buildpacks(spring-boot:build-image)는 Boot 4.0.0 플러그인 버그로 실패하므로 jar 를 먼저 만든다.
  (cd "$PETCLINIC_DIR" && ./mvnw -q -DskipTests package)

  local jar
  jar="$(find "$PETCLINIC_DIR/target" -maxdepth 1 -name 'spring-petclinic-*.jar' ! -name '*sources*' | head -1)"
  if [[ -z "$jar" ]]; then
    echo "ERROR chaos-petclinic — jar 를 찾지 못했습니다" >&2
    return 1
  fi

  local ctx
  ctx="$(mktemp -d)"
  trap 'rm -rf "$ctx"' RETURN
  cp "$jar" "$ctx/app.jar"
  cp "$HARNESS_DIR/docker/petclinic/Dockerfile" "$ctx/Dockerfile"
  docker build -t chaos-petclinic:local "$ctx"
}

targets=("$@")
if [[ ${#targets[@]} -eq 0 ]]; then
  targets=(diary analytics mindgraph authuser community petclinic)
fi

failed=()
for target in "${targets[@]}"; do
  if [[ "$target" == "petclinic" ]]; then
    build_petclinic || failed+=("$target")
    continue
  fi

  matched=""
  for entry in "${TAINTED_SERVICES[@]}"; do
    image_name="${entry%%:*}"
    source_dir="${entry##*:}"
    if [[ "$image_name" == "chaos-$target" ]]; then
      matched="yes"
      build_tainted "$image_name" "$source_dir" || failed+=("$target")
    fi
  done
  if [[ -z "$matched" ]]; then
    echo "ERROR 알 수 없는 서비스: $target" >&2
    failed+=("$target")
  fi
done

echo
echo "== 빌드된 이미지 =="
docker images --format '{{.Repository}}:{{.Tag}}\t{{.Size}}' | grep '^chaos-' | sort || true

if [[ ${#failed[@]} -gt 0 ]]; then
  echo
  echo "실패/건너뜀: ${failed[*]}" >&2
  exit 1
fi
