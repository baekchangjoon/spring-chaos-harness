#!/usr/bin/env bash
# 2단계 도구 받기(REQ-085): ChaosBlade tarball 을 받아 tools.lock 의 sha256 으로 확인하고 풀고, 도구 이미지를 받는다.
# 3단계: stress-ng 정적 바이너리(build/tools/stress-ng-<arch>/stress-ng)를 꺼내고 Pumba stress 이미지를 받는다.
# 아키텍처는 호스트가 아니라 Docker 서버 아키텍처로 고른다(Docker Desktop arm64 / CI amd64).
# 재정의: TOOLS_LOCK(lock 경로), TOOLS_BASE_URL(tarball 기준 URL, file:// 허용), TOOLS_DIR(출력, 기본 build/tools),
#         TOOLS_SKIP_PULL=1(이미지 받기 생략).
# bash 3.2 호환(macOS 기본 bash), sha256 은 sha256sum 이 없으면 shasum -a 256.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOCK="${TOOLS_LOCK:-$ROOT/scripts/tools.lock}"
OUT="${TOOLS_DIR:-$ROOT/build/tools}"
BASE="${TOOLS_BASE_URL:-https://github.com/chaosblade-io/chaosblade/releases/download}"

lock() { grep "^$1=" "$LOCK" | head -1 | cut -d= -f2-; }
sha256() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }

arch="$(docker version -f '{{.Server.Arch}}')"
case "$arch" in
  arm64|amd64) ;;
  *) echo "지원하지 않는 Docker 서버 아키텍처: $arch" >&2; exit 1 ;;
esac
ver="$(lock chaosblade.version)"
want="$(lock "chaosblade.linux_${arch}.sha256")"
[ -n "$ver" ] && [ -n "$want" ] || { echo "tools.lock 에 chaosblade.version / chaosblade.linux_${arch}.sha256 이 없다" >&2; exit 1; }
name="chaosblade-${ver}-linux_${arch}"
dest="$OUT/$name"

mkdir -p "$OUT"
if [ -x "$dest/blade" ] && [ "$(cat "$dest/.sha256" 2>/dev/null || true)" = "$want" ]; then
  echo "있음: $dest"
else
  tmp="$(mktemp -d "$OUT/.fetch.XXXXXX")"
  trap 'rm -rf "$tmp"' EXIT
  url="$BASE/v${ver}/${name}.tar.gz"
  echo "받기: $url"
  curl -fsSL -o "$tmp/cb.tgz" "$url"
  got="$(sha256 "$tmp/cb.tgz")"
  if [ "$got" != "$want" ]; then
    echo "sha256 불일치: $name (기대 $want, 실제 $got)" >&2
    exit 1
  fi
  mkdir "$tmp/x"
  tar xzf "$tmp/cb.tgz" -C "$tmp/x" --strip-components=1
  echo "$want" > "$tmp/x/.sha256"
  rm -rf "$dest"
  mv "$tmp/x" "$dest"
  echo "풀기: $dest"
fi

if [ -z "${TOOLS_SKIP_PULL:-}" ]; then
  # 3단계: stress-ng 정적 바이너리를 stressng.image 에서 꺼낸다(서버 아키텍처, 이미지 다이제스트가 같으면 재사용)
  simg="$(lock stressng.image)"
  [ -n "$simg" ] || { echo "tools.lock 에 stressng.image 가 없다" >&2; exit 1; }
  sdest="$OUT/stress-ng-${arch}"
  if [ -x "$sdest/stress-ng" ] && [ "$(cat "$sdest/.image" 2>/dev/null || true)" = "$simg" ]; then
    echo "있음: $sdest"
  else
    stmp="$(mktemp -d "$OUT/.fetch.XXXXXX")"
    cid="$(docker create --platform "linux/${arch}" "$simg" /stress-ng)"
    if ! docker cp "$cid:/stress-ng" "$stmp/stress-ng"; then
      docker rm -f "$cid" >/dev/null; rm -rf "$stmp"
      echo "stress-ng 바이너리 추출 실패: $simg" >&2; exit 1
    fi
    docker rm -f "$cid" >/dev/null
    chmod 755 "$stmp/stress-ng"
    echo "$simg" > "$stmp/.image"
    rm -rf "$sdest"
    mv "$stmp" "$sdest"
    echo "추출: $sdest/stress-ng"
  fi
  for k in netshoot.image pumba.image pumba.tcImage pumba.stressImage curl.image ctk.image; do
    img="$(lock "$k")"
    echo "이미지: $img"
    docker pull -q "$img" >/dev/null
  done
fi
