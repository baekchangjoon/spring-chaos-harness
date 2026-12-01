#!/usr/bin/env bash
# 빌드 계약 검증(REQ-021/044/048, REQ-042 selftest 저널). Gradle 동작 자체를 out-of-process 로 확인한다 —
# 게이트(./gradlew test) 안에서 Gradle 을 중첩 실행하지 않기 위해서다(설계 5.14-6).
# 전제: 직전에 게이트(./gradlew test …)가 실행되어 build/test-results/test 가 있다.
set -euo pipefail

HARNESS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$HARNESS_DIR"
WORK="$HARNESS_DIR/build/contract"
RUN_TAG="contract-$$-$(date +%s)"
fail=0

cleanup() {
  # 이 스크립트가 만든 이미지는 라벨이 아니라 태그로 식별한다(buildImages 는 test-run 라벨을 붙이지 않는다)
  docker rmi -f "chaos-contract-ok:$RUN_TAG" "chaos-contract-ok:$RUN_TAG-keep" "chaos-contract-alias:$RUN_TAG" \
    >/dev/null 2>&1 || true
  [ -n "${tcc:-}" ] && docker rm -f "$tcc" >/dev/null 2>&1 || true
  docker rmi -f "chaos-contract-tc:$RUN_TAG" >/dev/null 2>&1 || true
  [ -n "${stc:-}" ] && docker rm -f "$stc" >/dev/null 2>&1 || true
  docker rmi -f "chaos-contract-stress:$RUN_TAG" >/dev/null 2>&1 || true
  rm -rf "$WORK"
}
trap cleanup EXIT INT TERM

pass() { echo "PASS  $1"; }
bad() { echo "FAIL  $1" >&2; fail=1; }
expect_fail() { # $1=설명, 나머지=명령
  local what="$1"; shift
  if "$@" >"$WORK/out.log" 2>&1; then bad "$what (성공해 버림)"; else pass "$what"; fi
}
checksum() {
  { find docs/reports docs/resilience-gap-report.md docs/injector-journal -type f 2>/dev/null || true; } \
    | sort | xargs -r shasum | shasum | cut -d' ' -f1
}

rm -rf "$WORK" && mkdir -p "$WORK"

# 1) 잘못된 설정 → test/chaosReport/buildImages 모두 non-zero, 리포트·저널 불변(REQ-021)
printf 'version: 1\nbogus: true\n' > "$WORK/invalid.yaml"
before="$(checksum)"
for task in test chaosReport buildImages; do
  expect_fail "잘못된 설정으로 $task 실패" ./gradlew -q "$task" "-Pchaos.config=build/contract/invalid.yaml"
done
[[ "$(checksum)" == "$before" ]] && pass "잘못된 설정 실행 후 docs 리포트·저널 불변" || bad "docs 가 바뀌었다"

# 2) 게이트 커버리지 검증(REQ-048)
if ! ls build/test-results/test/*.xml >/dev/null 2>&1; then
  echo "FAIL  gate results missing — 게이트(./gradlew test)를 먼저 실행한다" >&2
  exit 1
fi
if ./gradlew -q verifyGateCoverage >"$WORK/out.log" 2>&1; then pass "verifyGateCoverage 양성 대조"; else bad "verifyGateCoverage 양성 대조"; cat "$WORK/out.log" >&2; fi
# 서비스 self-test 는 기본 게이트에서 돌지 않는다(REQ-086)
if grep -qs 'classname="com.chaos.selftest.ServiceInjectorSelfTest"' build/test-results/test/*.xml; then
  bad "기본 게이트에서 ServiceInjectorSelfTest 가 실행됨"
else
  pass "기본 게이트에 ServiceInjectorSelfTest testcase 0건"
fi
expect_fail "기대 클래스 누락 시 verifyGateCoverage 실패" \
  ./gradlew -q verifyGateCoverage -Pchaos.extraExpected=com.chaos.DoesNotExistTest

# 3) buildImages 부분 실패·필터·별칭(REQ-044)
repo="$WORK/repo"
mkdir -p "$repo" && printf 'FROM alpine:3.20\nCOPY . /src\n' > "$repo/Dockerfile"
git -C "$repo" init -q -b main
git -C "$repo" -c user.email=t@t -c user.name=t add . >/dev/null
git -C "$repo" -c user.email=t@t -c user.name=t commit -qm init
target_yaml() { # $1=이름 $2=이미지 $3=dir
  cat <<Y
  - name: $1
    image: $2
    port: 1
    profile: p
    health: /h
    baseline: /b
    stimulus: /s
    db: { kind: mysql, schema: s }
    source: { dir: "$3", build: docker-build }
Y
}
{
  echo "version: 1"; echo "targets:"
  target_yaml missing chaos-contract-missing:test "$WORK/does-not-exist"
  target_yaml ok "chaos-contract-ok:$RUN_TAG" "$repo"
  echo "injectors:"; echo "  toxiproxy: { type: toxiproxy }"
  echo "runs:"; echo "  - { targets: [missing, ok], injectors: [toxiproxy], domains: [DB] }"
} > "$WORK/missing-source.yaml"
if ./gradlew -q buildImages -Pchaos.config=build/contract/missing-source.yaml >"$WORK/out.log" 2>&1; then
  bad "부분 실패인데 성공으로 끝남"
else
  grep -q "실패: \[missing\]" "$WORK/out.log" && pass "부분 실패 시 실패 목록과 non-zero" || bad "실패 목록 출력 없음"
fi
docker image inspect "chaos-contract-ok:$RUN_TAG" >/dev/null 2>&1 && pass "실패 대상이 있어도 나머지 대상은 빌드됨" || bad "성공 대상 이미지 없음"
docker image tag "chaos-contract-ok:$RUN_TAG" "chaos-contract-ok:$RUN_TAG-keep" >/dev/null 2>&1 || true
docker rmi -f "chaos-contract-ok:$RUN_TAG" "chaos-contract-ok:$RUN_TAG-keep" >/dev/null 2>&1 || true
if ./gradlew -q buildImages -Pchaos.config=build/contract/missing-source.yaml -Pchaos.targets=ok >"$WORK/out.log" 2>&1 \
   && ! grep -q "^BUILD missing" "$WORK/out.log"; then pass "-Pchaos.targets 필터"; else bad "-Pchaos.targets 필터"; fi
docker rmi -f "chaos-contract-ok:$RUN_TAG" >/dev/null 2>&1 || true
{
  echo "version: 1"; echo "targets:"
  target_yaml auth-user "chaos-contract-alias:$RUN_TAG" "$repo"
  echo "injectors:"; echo "  toxiproxy: { type: toxiproxy }"
  echo "runs:"; echo "  - { targets: [auth-user], injectors: [toxiproxy], domains: [DB] }"
} > "$WORK/alias.yaml"
if CHAOS_CONFIG=build/contract/alias.yaml scripts/build-images.sh authuser >"$WORK/out.log" 2>&1 \
   && grep -q "OK  auth-user" "$WORK/out.log"; then pass "build-images.sh 옛 이름 authuser 별칭"; else bad "build-images.sh 별칭"; fi
docker rmi -f "chaos-contract-alias:$RUN_TAG" >/dev/null 2>&1 || true

# 7) --tc-image 누수 검사 양성·음성 대조(REQ-099): 가짜 tc 이미지(alpine 재태그)로
docker image tag alpine:3.20 "chaos-contract-tc:$RUN_TAG" >/dev/null
printf 'pumba.tcImage=chaos-contract-tc:%s\n' "$RUN_TAG" > "$WORK/tc.lock"
if TOOLS_LOCK="$WORK/tc.lock" scripts/verify-no-leaks.sh --allow-empty --tc-image >"$WORK/out.log" 2>&1; then
  pass "--tc-image 양성: 보조 컨테이너 없으면 통과"; else bad "--tc-image 양성"; cat "$WORK/out.log" >&2; fi
tcc="$(docker run -d --rm --label "test-run=$RUN_TAG" "chaos-contract-tc:$RUN_TAG" sleep 60)"
if TOOLS_LOCK="$WORK/tc.lock" scripts/verify-no-leaks.sh --allow-empty --tc-image >"$WORK/out.log" 2>&1; then
  bad "--tc-image 음성: 보조 컨테이너가 있는데 통과"
else grep -q "ancestor=chaos-contract-tc" "$WORK/out.log" && pass "--tc-image 음성: 보조 컨테이너 검출" || bad "--tc-image 음성 메시지"; fi
docker rm -f "$tcc" >/dev/null 2>&1 || true
docker rmi -f "chaos-contract-tc:$RUN_TAG" >/dev/null 2>&1 || true

# 7b) --stress-image 누수 검사 양성·음성 대조(REQ-153): Pumba stress 보조 컨테이너는 test-run 라벨이 없다.
#     가짜 stress 이미지(alpine 재태그) + Pumba 가 붙이는 라벨만 단 컨테이너로 재현한다
docker image tag alpine:3.20 "chaos-contract-stress:$RUN_TAG" >/dev/null
printf 'pumba.stressImage=chaos-contract-stress:%s\n' "$RUN_TAG" > "$WORK/stress.lock"
if TOOLS_LOCK="$WORK/stress.lock" scripts/verify-no-leaks.sh --allow-empty --stress-image >"$WORK/out.log" 2>&1; then
  pass "--stress-image 양성: stress 보조 컨테이너 없으면 통과"; else bad "--stress-image 양성"; cat "$WORK/out.log" >&2; fi
stc="$(docker run -d --rm --label com.gaiaadm.pumba.kind=stress --label "com.gaiaadm.pumba.target=$RUN_TAG" \
  "chaos-contract-stress:$RUN_TAG" sleep 60)"
if TOOLS_LOCK="$WORK/stress.lock" scripts/verify-no-leaks.sh --allow-empty --stress-image >"$WORK/out.log" 2>&1; then
  bad "--stress-image 음성: stress 보조 컨테이너가 있는데 통과"
else grep -q "com.gaiaadm.pumba.kind=stress" "$WORK/out.log" && pass "--stress-image 음성: 라벨 없는 stress 보조 컨테이너 검출" \
  || bad "--stress-image 음성 메시지"; fi
docker rm -f "$stc" >/dev/null 2>&1 || true
docker rmi -f "chaos-contract-stress:$RUN_TAG" >/dev/null 2>&1 || true

# 6) compareReport 는 -Pchaos.config 없이 시작하지 않는다(REQ-094): 의존 태스크도 돌지 않고 docs 불변
runs_before="$(ls build/chaos 2>/dev/null | wc -l | tr -d ' ')"; before="$(checksum)"
if ./gradlew -q compareReport >"$WORK/out.log" 2>&1; then bad "compareReport 가 설정 없이 성공"
elif grep -q "compareReport 는 -Pchaos.config 가 필요하다" "$WORK/out.log" && [[ "$(checksum)" == "$before" ]] \
     && [[ "$(ls build/chaos 2>/dev/null | wc -l | tr -d ' ')" == "$runs_before" ]]; then pass "compareReport 설정 누락 시 즉시 실패(docs·실행 디렉터리 불변)"
else bad "compareReport 설정 누락 처리"; cat "$WORK/out.log" >&2; fi

# 5) fetch-tools 오프라인 계약(REQ-085): 가짜 tarball·임시 lock, 실제 build/tools 는 건드리지 않는다
tools_sum() { { find build/tools -maxdepth 2 2>/dev/null || true; } | sort | shasum | cut -d' ' -f1; }
tools_before="$(tools_sum)"
arch="$(docker version -f '{{.Server.Arch}}')"
fake="$WORK/fake/v1.8.2"; mkdir -p "$fake/chaosblade-1.8.2-linux_$arch"
printf '#!/bin/sh
echo fake
' > "$fake/chaosblade-1.8.2-linux_$arch/blade"; chmod +x "$fake/chaosblade-1.8.2-linux_$arch/blade"
tar czf "$fake/chaosblade-1.8.2-linux_$arch.tar.gz" -C "$fake" "chaosblade-1.8.2-linux_$arch"
if command -v sha256sum >/dev/null 2>&1; then fsha="$(sha256sum "$fake/chaosblade-1.8.2-linux_$arch.tar.gz" | cut -d' ' -f1)"
else fsha="$(shasum -a 256 "$fake/chaosblade-1.8.2-linux_$arch.tar.gz" | cut -d' ' -f1)"; fi
printf 'chaosblade.version=1.8.2\nchaosblade.linux_%s.sha256=%s\n' "$arch" "$fsha" > "$WORK/good.lock"
printf 'chaosblade.version=1.8.2\nchaosblade.linux_%s.sha256=%s\n' "$arch" "$(printf '0%.0s' $(seq 64))" > "$WORK/bad.lock"
if TOOLS_LOCK="$WORK/good.lock" TOOLS_BASE_URL="file://$WORK/fake" TOOLS_DIR="$WORK/tools" TOOLS_SKIP_PULL=1 \
     scripts/fetch-tools.sh >"$WORK/out.log" 2>&1 && [ -x "$WORK/tools/chaosblade-1.8.2-linux_$arch/blade" ]; then
  pass "fetch-tools 양성: Docker 서버 아키텍처($arch) 디렉터리에 풀림"
else bad "fetch-tools 양성"; cat "$WORK/out.log" >&2; fi
if TOOLS_LOCK="$WORK/bad.lock" TOOLS_BASE_URL="file://$WORK/fake" TOOLS_DIR="$WORK/tools-bad" TOOLS_SKIP_PULL=1 \
     scripts/fetch-tools.sh >"$WORK/out.log" 2>&1; then
  bad "fetch-tools sha256 불일치인데 성공"
else
  left="$(find "$WORK/tools-bad" -mindepth 1 2>/dev/null | wc -l | tr -d ' ')"
  [ "$left" = "0" ] && grep -q "sha256 불일치" "$WORK/out.log" && pass "fetch-tools sha256 불일치 시 실패하고 잔존물 0" \
    || bad "fetch-tools 불일치 처리(잔존 $left)"
fi
[ "$(tools_sum)" = "$tools_before" ] && pass "계약 단계가 실제 build/tools 를 건드리지 않음" || bad "build/tools 가 바뀌었다"

# 8) --tests=X(등호 형식) 필터 실행에서도 verifyGateCoverage 는 생략된다(REQ-048).
#    게이트 결과와 누수 점검 범위(run-ids.txt, test 가 doFirst 에서 비운다)는 보존했다가 복원한다
rm -rf "$WORK/gate-results" && cp -R build/test-results/test "$WORK/gate-results"
had_ids=0; [ -f build/chaos/run-ids.txt ] && { cp build/chaos/run-ids.txt "$WORK/run-ids.txt"; had_ids=1; }
if ./gradlew -q test --tests=com.chaos.support.HelperSweeperTest -Pchaos.config=config/ci-public.yaml \
     >"$WORK/out.log" 2>&1; then
  pass "--tests=X 필터 실행이면 verifyGateCoverage 생략"
else bad "--tests=X 필터 실행에서 verifyGateCoverage 가 실패"; tail -5 "$WORK/out.log" >&2; fi
rm -rf build/test-results/test && cp -R "$WORK/gate-results" build/test-results/test
if [ "$had_ids" = 1 ]; then cp "$WORK/run-ids.txt" build/chaos/run-ids.txt; else rm -f build/chaos/run-ids.txt; fi

# 4) 게이트가 남긴 selftest 저널(REQ-042)
if grep -qs '"source":"selftest"' build/chaos/*/journal.jsonl; then pass "게이트 저널에 source=selftest 행"; else bad "selftest 저널 행 없음"; fi

[[ "$fail" == "0" ]] && echo "빌드 계약 검증 통과" || { echo "빌드 계약 검증 실패" >&2; exit 1; }
