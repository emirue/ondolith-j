#!/usr/bin/env bash
# 릴리즈 묶음을 로컬에서 만든다(4-H, U1 (가) — 공개 저장소에 릴리즈 workflow 를 두지 않는다).
#   scripts/release.sh <판>  → release/<판>/ondolith-j-<판>.jar, ondolith-j-front-<판>.zip, SHA256SUMS
# 막는 것에 하나라도 걸리면 아무것도 만들지 않고 exit 1. 만들다 실패하면 release/<판> 은 생기지 않고 release/.building-<판> 이 남는다. 태그·Release·S3 올리기·CloudFront 무효화는 하지 않는다.
# 시험은 다시 돌리지 않는다 — CI 와 mise run test 로 끝났다고 본다. 사용법은 docs/deploy.md 「릴리즈 만들기」.
# MVNW·NPM·JAVA·OSV 는 tests/release.test.sh 가 가짜로 바꿔 끼운다. 검사를 끄는 스위치는 없다.

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
MVNW=${MVNW:-./mvnw}
NPM=${NPM:-npm}
JAVA=${JAVA:-java}
OSV=${OSV:-osv-scanner}

die() { echo "release: $*" >&2; exit 1; }

# 맥은 shasum, 리눅스는 sha256sum. 둘 다 "<해시>  <파일>" 꼴이라 -c 로 서로의 파일을 읽는다.
sha256() { if command -v sha256sum >/dev/null; then sha256sum "$@"; else shasum -a 256 "$@"; fi; }

# 판 글자는 ShellSource.VERSION·vite.config.ts 와 같은 규칙이다(bash 에 lookahead 가 없어 . .. 을 따로 막는다).
# 기본 판(…SNAPSHOT)·dev 판으로 운영 묶음이 만들어지지 않게 막는다(4-G 의 남은 위험).
check() {
	local v=$1 re='^[0-9A-Za-z.+-]{1,64}$' up
	[[ $v =~ $re && $v != . && $v != .. ]] || die "판 글자가 규칙(영문·숫자·.+- 1~64자, . .. 제외) 밖이다: '$v'"
	up=$(printf '%s' "$v" | tr '[:lower:]' '[:upper:]')
	[[ $up != *SNAPSHOT && $up != *DEV ]] || die "SNAPSHOT·dev 판으로는 릴리즈를 만들지 않는다: $v"
	[ -z "$(git -C "$ROOT" status --porcelain)" ] || die "작업 트리가 깨끗하지 않다(git status)"
	[ "$(git -C "$ROOT" symbolic-ref --short -q HEAD)" = main ] || die "main 브랜치에서만 만든다"
	# 로컬 태그만 본다 — 먼저 git fetch --tags
	if git -C "$ROOT" rev-parse -q --verify "refs/tags/v$v" >/dev/null || git -C "$ROOT" rev-parse -q --verify "refs/tags/$v" >/dev/null; then
		die "태그 v$v(또는 $v)가 이미 있다"
	fi
	compgen -G "$ROOT/src/back/src/main/resources/db/migration/V31__*.sql" >/dev/null ||
		die "V31 마이그레이션이 없다 — 첫 릴리즈는 3-D·3-E·3-H3(V31)가 든 main 커밋에서만 만든다"
	# 이 스크립트는 시험을 돌리지 않는다 — CI 를 거친(원격 main 에 올라간) 커밋에서만 만든다(4-H 검토 I3). 먼저 git fetch
	git -C "$ROOT" merge-base --is-ancestor HEAD refs/remotes/origin/main 2>/dev/null ||
		die "HEAD 가 origin/main 에 올라가 있지 않다 — push·CI 를 거친 main 커밋에서만 만든다(먼저 git fetch)"
	# 판 경로는 1년 불변 캐시라 같은 판을 다시 내지 않는다. zip -r 은 있던 zip 에 덧붙인다.
	[ ! -e "$ROOT/release/$v" ] || die "release/$v 가 이미 있다 — 확인하고 지운 뒤 다시 실행한다"
	[ ! -e "$ROOT/release/.building-$v" ] || die "release/.building-$v 가 남아 있다(지난 실패) — 확인하고 지운 뒤 다시 실행한다"
}

# 취약점 게이트(R10). 0 만 통과한다 — 1 발견, 128 읽은 패키지 없음, 127 오류 모두 막는다.
scan() {
	local osv
	osv=$(command -v "$OSV") || die "취약점 검사 도구 osv-scanner 가 없다 — 건너뛸 수 없다. docs/deploy.md 「릴리즈 만들기」로 설치한다"
	echo "release: 취약점 검사 $osv ($("$osv" --version 2>&1 | head -1))"
	"$osv" scan source --lockfile="$ROOT/src/back/pom.xml" --lockfile="$ROOT/src/front/package-lock.json" ||
		die "취약점 검사가 통과하지 않았다(osv-scanner 종료 코드 $?)"
}

# release/.building-<판> 에 만들고 자기 확인이 끝나면 release/<판> 으로 옮긴다 — 중간에 실패하면 release/<판> 은 생기지 않는다(4-H 검토 I2)
build_release() {
	local v=$1 out=$ROOT/release/.building-$1
	mkdir -p "$out"
	(cd "$ROOT/src/back" && "$MVNW" -B -q -Drevision="$v" -DskipTests clean package)
	# clean — target/ 은 gitignored 라 깨끗한 트리 검사가 못 본다. 다른 브랜치에서 남은 target/classes(예: 아직 없는 마이그레이션)가 jar 에 묶이지 않게(4-H 검토 C1)
	# target/ 에 두 번째 jar 가 남으면 e2e 의 jar 찾기(e2e/stack.ts)가 헷갈린다 — 옮긴다
	mv "$ROOT/src/back/target/ondolith-j-$v.jar" "$out/"
	# OSV 가 본 package-lock.json 그대로 받아 빌드한다
	(cd "$ROOT/src/front" && "$NPM" ci && ONDOLITHJ_VERSION=$v "$NPM" run build)
	(cd "$ROOT/src/front/dist" && zip -q -r -X "$out/ondolith-j-front-$v.zip" .)
	(cd "$out" && sha256 "ondolith-j-$v.jar" "ondolith-j-front-$v.zip" > SHA256SUMS)
}

# 실패하면 release/.building-<판> 이 남는다(스크립트는 지우지 않는다) — 쓰지 말라고 알린다.
verify_release() {
	local v=$1 out=$ROOT/release/.building-$1 names bad="— release/.building-$1 은 쓰지 말고 지운다"
	[ "$("$JAVA" -jar "$out/ondolith-j-$v.jar" --version)" = "ondolith-j $v" ] || die "jar --version 이 'ondolith-j $v' 가 아니다 $bad"
	names=$(unzip -Z1 "$out/ondolith-j-front-$v.zip")
	grep -qxF "assets/shell/$v/index.html" <<<"$names" || die "zip 에 assets/shell/$v/index.html 이 없다 $bad"
	if grep -q '\.map$' <<<"$names"; then die "zip 에 소스맵(.map)이 있다 $bad"; fi
	(cd "$out" && sha256 -c SHA256SUMS >/dev/null) || die "SHA256SUMS 검증이 실패했다 $bad"
}

main() {
	set -euo pipefail
	[ $# -eq 1 ] || die "사용: scripts/release.sh <판>"
	check "$1"
	scan
	build_release "$1"
	# 빌드(npm ci 등)가 추적 파일을 바꿨다면 OSV 가 본 것과 다른 것을 만든 것이다
	[ -z "$(git -C "$ROOT" status --porcelain)" ] || die "빌드가 추적 파일을 바꿨다 — release/.building-$1 은 쓰지 말고 지운다(git status 확인)"
	verify_release "$1"
	mv "$ROOT/release/.building-$1" "$ROOT/release/$1"
	cat <<EOF
release: 만들었다 — release/$1/ (ondolith-j-$1.jar, ondolith-j-front-$1.zip, SHA256SUMS), 커밋 $(git -C "$ROOT" rev-parse HEAD)
손으로 할 일(이 스크립트는 하지 않는다):
  1. 태그: git tag -a v$1 -m "ondolith-j $1" 뒤 git push origin v$1 (push 는 승인 뒤)
  2. GitHub Release 는 U2 의 답이 나온 뒤에 만든다(첨부: jar·zip·SHA256SUMS)
  3. S3 올리기·CloudFront 무효화는 설치처가 한다(docs/aws-config.md 6절, U3)
EOF
}

if [ "${BASH_SOURCE[0]}" = "$0" ]; then main "$@"; fi
