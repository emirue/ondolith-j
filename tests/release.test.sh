#!/usr/bin/env bash
# scripts/release.sh 검증(4-H). 임시 폴더의 가짜 저장소(진짜 git)에 가짜 mvnw·npm·java·osv-scanner 를 끼워 돈다.
# Docker·네트워크·실제 빌드가 필요 없다. zip·unzip·shasum/sha256sum 은 진짜를 쓴다.
set -u
cd "$(dirname "$0")/.." || exit 2
# 훅 안에서 돌 때 바깥 저장소의 git 변수가 가짜 저장소 명령을 이 저장소로 돌리지 않게 한다
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
pass=0; fail=0
bin=$tmp/bin; mkdir -p "$bin"

# 가짜 mvnw: -Drevision=<판> 을 읽어 target/ondolith-j-<판>.jar 를 만든다(내용은 판 글자). FAKE_MVNW_FAIL=1 이면 jar 를 만든 뒤 3 으로 끝난다(set -e 가 꺼지면 성공으로 이어진다)
cat > "$bin/mvnw" <<'EOF'
#!/usr/bin/env bash
echo "mvnw $*" >> "$CALLS"
for a; do case $a in -Drevision=*) v=${a#-Drevision=} ;; esac; done
mkdir -p target && printf '%s' "$v" > "target/ondolith-j-$v.jar"
[ -z "${FAKE_MVNW_FAIL:-}" ] || exit 3
EOF
# 가짜 npm: run build 면 dist/ 와 판별 경로 껍데기를 만든다. FAKE_MAP=1 이면 .map, FAKE_NO_SHELL=1 이면 껍데기를 빼먹는다
cat > "$bin/npm" <<'EOF'
#!/usr/bin/env bash
echo "npm $*" >> "$CALLS"
[ "$1" = run ] || exit 0
mkdir -p dist/assets && echo '<html>' > dist/index.html && echo js > dist/assets/app.js
[ -n "${FAKE_NO_SHELL:-}" ] || { mkdir -p "dist/assets/shell/$ONDOLITHJ_VERSION" && cp dist/index.html "dist/assets/shell/$ONDOLITHJ_VERSION/"; }
[ -z "${FAKE_MAP:-}" ] || echo map > dist/assets/app.js.map
[ -z "${FAKE_DIRTY:-}" ] || echo x >> package-lock.json
[ -z "${FAKE_NPM_FAIL:-}" ] || exit 4
EOF
# 가짜 java: java -jar <jar> --version 에 jar 안의 판(또는 FAKE_JAVA_SAYS)을 찍는다
cat > "$bin/java" <<'EOF'
#!/usr/bin/env bash
echo "${FAKE_JAVA_SAYS:-ondolith-j $(cat "$2")}"
EOF
# 가짜 osv-scanner: 인자를 적고 FAKE_OSV_EXIT 로 끝난다
cat > "$bin/osv-scanner" <<'EOF'
#!/usr/bin/env bash
[ "$1" = --version ] && { echo "osv-scanner version: fake"; exit 0; }
echo "$*" > "$OSV_ARGS"
exit "${FAKE_OSV_EXIT:-0}"
EOF
chmod +x "$bin"/*
export CALLS=$tmp/calls OSV_ARGS=$tmp/osv-args MVNW=$bin/mvnw NPM=$bin/npm JAVA=$bin/java OSV=$bin/osv-scanner

# fresh: 막는 조건이 하나도 없는 새 가짜 저장소를 만들고 R 에 둔다(main, 깨끗, 태그 없음, V31 있음)
n=0
fresh() {
	n=$((n+1)); R=$tmp/r$n
	mkdir -p "$R/scripts" "$R/src/back/src/main/resources/db/migration" "$R/src/front"
	cp scripts/release.sh "$R/scripts/"
	echo v31 > "$R/src/back/src/main/resources/db/migration/V31__return_split.sql"
	echo pom > "$R/src/back/pom.xml"; echo lock > "$R/src/front/package-lock.json"
	printf '/release/\n/src/back/target/\n/src/front/dist/\n' > "$R/.gitignore"
	git -C "$R" init -q -b main && git -C "$R" add -A && commit init
	git -C "$R" update-ref refs/remotes/origin/main HEAD
}
commit() { git -C "$R" -c user.name=t -c user.email=t@example.invalid -c commit.gpgsign=false commit -q --no-verify -m "$1"; }

# rel <판> [이름=값...]: 가짜 저장소 R 에서 release.sh 를 돌린다. OUT 에 출력, CODE 에 종료코드
rel() {
	local v=$1; shift
	: > "$CALLS"; : > "$OSV_ARGS"
	OUT=$(env "$@" "$BASH" "$R/scripts/release.sh" "$v" 2>&1); CODE=$?
}

# blocked <이름> <판> <이유 조각> [이름=값...]: exit 1, 이유 문구, 빌드 명령 안 불림, release/ 없음
blocked() {
	local name=$1 v=$2 why=$3; shift 3
	rel "$v" "$@"
	if [ "$CODE" -eq 1 ] && [[ $OUT == *"$why"* ]] && [ ! -s "$CALLS" ] && [ ! -e "$R/release" ]; then pass=$((pass+1))
	else fail=$((fail+1)); echo "FAIL: $name (종료 $CODE, 빌드 호출 [$(tr '\n' ' ' < "$CALLS")], 출력: $OUT)"; fi
}

# ok <이름> <종료코드>: 바로 앞 조건의 결과를 센다
ok() { if [ "$2" -eq 0 ]; then pass=$((pass+1)); else fail=$((fail+1)); echo "FAIL: $1"; fi; }

# --- 판 글자(ShellSource·vite.config.ts 와 같은 규칙)와 기본 판
fresh
blocked "규칙 밖 글자(/)"   'a/b'   "판 글자"
blocked "빈 판"            ''      "판 글자"
blocked "점 하나"           '.'     "판 글자"
blocked "점 둘"             '..'    "판 글자"
blocked "65자"              "$(printf '1%.0s' {1..65})" "판 글자"
blocked "공백"              '1.0 0' "판 글자"
blocked "ASCII 밖 글자"       '1.0-é' "판 글자"
blocked "SNAPSHOT 으로 끝남" '1.0.0-SNAPSHOT' "SNAPSHOT"
blocked "기본 판"            '0.0.1-SNAPSHOT' "SNAPSHOT"
blocked "소문자 snapshot"    '1.0.0-snapshot' "SNAPSHOT"
blocked "dev"               'dev'   "dev"
blocked "dev 로 끝남"        '1.0.0-dev' "dev"

# --- 저장소 상태(조건 하나씩만 어긴다)
fresh; echo x >> "$R/src/back/pom.xml"
blocked "고친 파일이 있음" '1.2.3' "깨끗하지"
fresh; echo x > "$R/new.txt"
blocked "추적 안 하는 파일이 있음" '1.2.3' "깨끗하지"
fresh; git -C "$R" checkout -q -b feat/x
blocked "main 이 아님" '1.2.3' "main"
fresh; git -C "$R" checkout -q --detach
blocked "detached HEAD" '1.2.3' "main"
fresh; git -C "$R" tag v1.2.3
blocked "태그 v<판> 있음" '1.2.3' "태그"
fresh; git -C "$R" tag 1.2.3
blocked "태그 <판> 있음" '1.2.3' "태그"
fresh; git -C "$R" mv src/back/src/main/resources/db/migration/V31__return_split.sql src/back/src/main/resources/db/migration/V30__x.sql; commit "no v31"
blocked "V31 없음" '1.2.3' "V31"

fresh; echo y > "$R/y.txt"; git -C "$R" add -A; commit "local only"
blocked "HEAD 가 origin/main 에 없음(push·CI 전)" '1.2.3' "origin/main"
fresh; git -C "$R" update-ref -d refs/remotes/origin/main
blocked "origin/main 이 없음" '1.2.3' "origin/main"
fresh; mkdir -p "$R/release/.building-1.2.3"
rel 1.2.3
[ "$CODE" -eq 1 ] && [[ $OUT == *".building-1.2.3"* ]] && [ ! -s "$CALLS" ] && [ ! -e "$R/release/1.2.3" ]; ok "지난 실패의 .building 이 남아 있으면 막는다" $?

# --- 취약점 게이트(0 만 통과)
fresh
blocked "osv-scanner 없음" '1.2.3' "osv-scanner" OSV="$tmp/없음/osv-scanner"
blocked "발견 있음(1)"      '1.2.3' "취약점" FAKE_OSV_EXIT=1
blocked "패키지 없음(128)"  '1.2.3' "취약점" FAKE_OSV_EXIT=128
blocked "일반 오류(127)"    '1.2.3' "취약점" FAKE_OSV_EXIT=127

# --- 같은 판을 이미 만든 적 있음(zip 이 옛 항목에 덧붙지 않게)
fresh; mkdir -p "$R/release/1.2.3"
rel 1.2.3
[ "$CODE" -eq 1 ] && [[ $OUT == *"이미 있다"* ]] && [ ! -s "$CALLS" ] && [ -z "$(ls "$R/release/1.2.3")" ]; ok "release/<판> 이 있으면 막는다" $?

# --- 만들다 실패하면(set -e) release/<판> 은 생기지 않고 .building 이 남는다
fresh; rel 1.2.3 FAKE_MVNW_FAIL=1
[ "$CODE" -ne 0 ] && [ ! -e "$R/release/1.2.3" ] && [ -d "$R/release/.building-1.2.3" ]; ok "mvnw 실패는 멈춘다(완성본처럼 남지 않는다)" $?
fresh; rel 1.2.3 FAKE_NPM_FAIL=1
[ "$CODE" -ne 0 ] && [ ! -e "$R/release/1.2.3" ] && [ -d "$R/release/.building-1.2.3" ]; ok "npm run build 실패는 멈춘다" $?
fresh; rel 1.2.3 FAKE_DIRTY=1
[ "$CODE" -eq 1 ] && [[ $OUT == *"추적 파일을 바꿨다"* ]] && [ ! -e "$R/release/1.2.3" ]; ok "빌드가 추적 파일을 바꾸면 실패" $?
fresh; rel 1.2.3
grep -q -- "clean" "$CALLS"; ok "jar 는 clean package 다(옛 target/ 자원이 묶이지 않게)" $?
[[ $OUT == *"커밋 $(git -C "$R" rev-parse HEAD)"* ]]; ok "끝에 커밋 해시를 찍는다" $?

# --- 만드는 것(가짜 빌드)
fresh; rel 1.2.3
d=$R/release/1.2.3
[ "$CODE" -eq 0 ]; ok "정상 실행은 0" $?
[ "$CODE" -eq 0 ] || echo "  출력: $OUT"
[ "$(cut -d' ' -f1,2 "$CALLS" | sed 's/^mvnw .*/mvnw/' | tr '\n' ' ')" = "mvnw npm ci npm run " ]; ok "빌드 차례: mvnw → npm ci → npm run build" $?
grep -q -- "--lockfile=$R/src/back/pom.xml" "$OSV_ARGS"; ok "OSV 가 pom.xml 을 본다" $?
grep -q -- "--lockfile=$R/src/front/package-lock.json" "$OSV_ARGS"; ok "OSV 가 package-lock.json 을 본다" $?
[ "$(LC_ALL=C ls "$d" 2>/dev/null | tr '\n' ' ')" = "SHA256SUMS ondolith-j-1.2.3.jar ondolith-j-front-1.2.3.zip " ]; ok "산출물 세 개" $?
[ ! -e "$R/src/back/target/ondolith-j-1.2.3.jar" ]; ok "jar 를 target/ 에 남기지 않는다(e2e 의 jar 찾기)" $?
[ "$(wc -l < "$d/SHA256SUMS" | tr -d ' ')" = 2 ]; ok "SHA256SUMS 는 두 줄" $?
[ "$(grep -c -E '^[0-9a-f]{64}  ondolith-j-(1\.2\.3\.jar|front-1\.2\.3\.zip)$' "$d/SHA256SUMS")" = 2 ]; ok "SHA256SUMS 형식(<64자 hex>  <파일 이름>)" $?
if command -v shasum >/dev/null; then (cd "$d" && shasum -a 256 -c SHA256SUMS >/dev/null); ok "shasum -a 256 -c 로 검증된다" $?; fi
if command -v sha256sum >/dev/null; then (cd "$d" && sha256sum -c SHA256SUMS >/dev/null); ok "sha256sum -c 로 검증된다" $?; fi
names=$(unzip -Z1 "$d/ondolith-j-front-1.2.3.zip" 2>/dev/null)
grep -qx 'index.html' <<<"$names"; ok "zip 맨 위에 index.html(dist/ 접두 없음)" $?
grep -qx 'assets/shell/1.2.3/index.html' <<<"$names"; ok "zip 에 판별 경로 껍데기" $?
[[ $OUT == *"git tag -a v1.2.3"* ]]; ok "손으로 할 일 안내(태그)" $?
[[ $OUT == *"$bin/osv-scanner"* ]]; ok "쓴 osv-scanner 를 찍는다" $?

# --- 자기 확인(어기면 실패)
fresh; rel 1.2.3 FAKE_MAP=1
[ "$CODE" -eq 1 ] && [[ $OUT == *".map"* && $OUT == *"release/.building-1.2.3 은 쓰지 말고 지운다"* ]]; ok "zip 에 .map 이 있으면 실패(묶음을 쓰지 말라고 알린다)" $?
fresh; rel 1.2.3 FAKE_NO_SHELL=1
[ "$CODE" -eq 1 ] && [[ $OUT == *"assets/shell/1.2.3/index.html"* ]]; ok "판별 경로 껍데기가 없으면 실패" $?
fresh; rel 1.2.3 FAKE_JAVA_SAYS="ondolith-j 0.0.1-SNAPSHOT"
[ "$CODE" -eq 1 ] && [[ $OUT == *"--version"* ]]; ok "jar --version 이 다르면 실패" $?

# --- 이 저장소의 .gitignore 가 산출물 폴더를 막는다
git check-ignore -q release/1.2.3/x; ok "release/ 는 gitignored" $?

echo "release: 통과 $pass / 실패 $fail"
[ "$fail" -eq 0 ]
