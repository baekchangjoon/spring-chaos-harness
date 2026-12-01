#!/usr/bin/env bash
# ChaosBlade JVM 어댑터(2단계 설계 6.4). 서비스 컨테이너(-cbjvm 변형, /opt/chaosblade)에서 blade 로 attach 한다.
# 전용 mysql 플러그인은 connector-j 9.5 에서 success 를 돌려주고도 무효였다(spike) — 일반 jvm 액션으로
# com.mysql.cj.jdbc.ClientPreparedStatement#executeQuery 를 직접 지정한다. 확인 방식은 도구 자기 보고(self-reported).
# 대상 클래스는 JDBC 드라이버마다 다르다 — db.kind(mysql|postgres)로 고른다(3단계 설계 5.7).
#   chaosblade-jvm.sh prepare <serviceContainer>
#   chaosblade-jvm.sh latency <serviceContainer> <ms> <db.kind>
#   chaosblade-jvm.sh error <serviceContainer> <db.kind>
#   chaosblade-jvm.sh recover <serviceContainer>
#   chaosblade-jvm.sh status <serviceContainer> <latency|error>
set -euo pipefail
. "$(dirname "${BASH_SOURCE[0]}")/lib.sh"

U="chaosblade-jvm.sh <prepare|latency|error|recover|status> <serviceContainer> [ms] [db.kind|kind]"
[ $# -ge 2 ] || usage "$U"
action="$1"; svc="$2"; arg="${3:-}"

# $1=db.kind → blade jvm 대상 지정 인자
target_for() {
  local cls
  case "$1" in
    mysql) cls=com.mysql.cj.jdbc.ClientPreparedStatement ;;
    postgres) cls=org.postgresql.jdbc.PgPreparedStatement ;;
    *) die "chaosblade-jvm: 지원하지 않는 db.kind: $1 (mysql|postgres)" ;;
  esac
  echo "--classname $cls --methodname executeQuery --pid 1"
}
TARGET=""

blade() { docker exec -e JAVA_HOME=/opt/java/openjdk "$svc" /opt/chaosblade/blade "$@"; }

create() {
  local out uid
  out="$(blade create jvm "$@" $TARGET)" || die "chaosblade create 실패: $out"
  echo "$out" | grep -q '"success":true' || die "chaosblade create 실패: $out"
  uid="$(echo "$out" | sed -n 's/.*"result":"\([^"]*\)".*/\1/p')"
  docker exec "$svc" sh -c "echo $uid >> /tmp/cb-uids"
}

case "$action" in
  prepare)
    out="$(blade prepare jvm --pid 1)" || die "blade prepare jvm 실패: $out"
    echo "$out" | grep -q '"success":true' || die "blade prepare jvm 실패: $out" ;;
  latency)
    [ -n "$arg" ] && [ -n "${4:-}" ] || usage "$U"
    TARGET="$(target_for "$4")" || exit 1
    create delay --time "$arg" ;;
  error)
    [ -n "$arg" ] || usage "$U"
    TARGET="$(target_for "$arg")" || exit 1
    create throwCustomException --exception java.sql.SQLTransientConnectionException --exception-message chaos ;;
  recover)
    for u in $(docker exec "$svc" sh -c 'cat /tmp/cb-uids 2>/dev/null || true'); do
      blade destroy "$u" >/dev/null 2>&1 || true
    done
    docker exec "$svc" sh -c ': > /tmp/cb-uids' ;;
  status)
    [ -n "$arg" ] || usage "$U"
    blade status --type create | python3 -c '
import json, sys
kind = sys.argv[1]
d = json.load(sys.stdin)
res = d.get("result") or []
live = [r for r in res if r.get("Status") == "Success" and r.get("Command") == "jvm"]
want = {"latency": "delay", "error": "throwCustomException"}[kind]
if not live:
    print("clean")
elif all(r.get("SubCommand") == want for r in live):
    print("active")
else:
    print("mismatch")
' "$arg" ;;
  *) usage "$U" ;;
esac
