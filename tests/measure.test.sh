#!/usr/bin/env bash
# measure.sh 의 파싱·판정 함수 검증. 고정 입력만 쓰므로 Docker 가 필요 없다.
# 이 파일이 check-public 검사에 걸리지 않도록 위반 문자열은 조각을 이어 붙인다.
cd "$(dirname "$0")/.." || exit 2
# shellcheck source=../measure.sh
. ./measure.sh 2>/dev/null
pass=0; fail=0

# chk <이름> <기대> <실제>
chk() { if [ "$2" = "$3" ]; then pass=$((pass+1)); else fail=$((fail+1)); echo "FAIL: $1 (기대 [$2], 실제 [$3])"; fi; }
# run <명령...> → "종료코드|stdout"
run() { local o; o=$("$@" 2>/dev/null); echo "$?|$o"; }

OK_AB=$'Concurrency Level:      20\nComplete requests:      5000\nFailed requests:        0\nRequests per second:    360.35 [#/sec] (mean)'
NON2XX_AB="$OK_AB"$'\nNon-2xx responses:      5000'
SHORT_AB=$'Complete requests:      4166\nFailed requests:        0\nRequests per second:    9.1 [#/sec] (mean)'
FAILED_AB=$'Complete requests:      5000\nFailed requests:        3'
RESET_AB='apr_socket_recv: Connection reset by peer (54)'

# --- parse_mib: docker stats 의 MemUsage 칸
chk "MiB"                    "0|252.3" "$(run parse_mib '252.3MiB / 512MiB')"
chk "GiB 는 MiB 로 환산"       "0|1536.0" "$(run parse_mib '1.5GiB / 2GiB')"
chk "KiB 는 MiB 로 환산"       "0|0.5" "$(run parse_mib '512KiB / 1GiB')"
chk "0B 는 재지 못함(죽은 컨테이너)" "1|" "$(run parse_mib '0B / 0B')"
chk "-- 는 재지 못함"          "1|" "$(run parse_mib '-- / --')"
chk "빈 값은 재지 못함"         "1|" "$(run parse_mib '')"
chk "숫자가 아니면 재지 못함"    "1|" "$(run parse_mib 'abc / def')"

# --- max_mib: 표본 여러 줄 중 최댓값, 못 읽은 줄은 건너뜀
chk "표본 최댓값" "0|120.5" "$(run max_mib <<<$'100MiB / 128MiB\n0B / 0B\n120.5MiB / 128MiB\nfoo')"
chk "읽을 표본이 없으면 실패" "1|" "$(run max_mib <<<$'0B / 0B\nfoo')"

# --- ab_get / ab_rps
chk "ab 값 읽기"              "0|5000" "$(run ab_get "$OK_AB" 'Complete requests')"
chk "없는 줄은 실패"           "1|" "$(run ab_get "$OK_AB" 'Non-2xx responses')"
chk "처리량"                  "0|360.35" "$(run ab_rps "$OK_AB")"

# --- ab_ok: 5000건·실패 0·Non-2xx 0
chk "정상 ab 는 통과(Non-2xx 줄이 없으면 0 으로 본다)" "0" "$(run ab_ok "$OK_AB" | cut -d'|' -f1)"
chk "Non-2xx 가 있으면 실패"             "1" "$(run ab_ok "$NON2XX_AB" | cut -d'|' -f1)"
chk "완료 건수가 모자라면 실패"           "1" "$(run ab_ok "$SHORT_AB" | cut -d'|' -f1)"
chk "Failed requests 가 있으면 실패"     "1" "$(run ab_ok "$FAILED_AB" | cut -d'|' -f1)"
chk "요약 줄이 없으면(ab 가 끊김) 실패"   "1" "$(run ab_ok "$RESET_AB" | cut -d'|' -f1)"
chk "빈 출력은 실패"                     "1" "$(run ab_ok '' | cut -d'|' -f1)"

# --- container_ok: "Running OOMKilled"
chk "살아 있고 OOM 아님" "0" "$(run container_ok 'true false' | cut -d'|' -f1)"
chk "OOMKilled"          "1" "$(run container_ok 'true true' | cut -d'|' -f1)"
chk "죽음"               "1" "$(run container_ok 'false false' | cut -d'|' -f1)"
chk "빈 값"              "1" "$(run container_ok '' | cut -d'|' -f1)"

# --- no_oom: OutOfMemoryError 건수
chk "0건"          "0" "$(run no_oom 0 | cut -d'|' -f1)"
chk "1건 이상"      "1" "$(run no_oom 2 | cut -d'|' -f1)"
chk "숫자가 아니면 실패" "1" "$(run no_oom '' | cut -d'|' -f1)"

# --- startup_seconds / bytes_to_mib
chk "기동 시간"       "0|5.012" "$(run startup_seconds 'x Started BenchApplication in 5.012 seconds (process running for 5.5)')"
chk "기동 줄이 없으면 실패" "1|" "$(run startup_seconds 'nothing here')"
chk "다른 앱 이름도 기동 시간" "0|3.25" "$(run startup_seconds 'x Started ProbeApplication in 3.25 seconds (process running for 3.6)')"

# --- app_jar / out_dir / jvm_opts 의 추가 옵션: 코어 스택 사전 측정용
chk "jar 기본값은 측정 앱" "0|/r/bench/build/libs/bench-0.0.1-SNAPSHOT.jar" "$(run app_jar /r)"
chk "JAR 로 다른 jar"      "0|/x/probe.jar" "$(JAR=/x/probe.jar run app_jar /r)"
chk "결과 폴더 기본값"      "0|/r/results/S6-2" "$(run out_dir /r S6 2)"
chk "LABEL 이 있으면 그 아래" "0|/r/results/core-a/S6-2" "$(LABEL=core-a run out_dir /r S6 2)"
chk "LABEL 에 / 나 .. 은 거부" "1|" "$(LABEL=../x run out_dir /r S6 2)"
chk "EXTRA_JOPTS 를 뒤에 붙임" "0|-Xss512k -XX:TieredStopAtLevel=1 -Dk=v" "$(EXTRA_JOPTS=-Dk=v run jvm_opts J2)"
chk "J1 + EXTRA_JOPTS"        "0|-Dk=v" "$(EXTRA_JOPTS=-Dk=v run jvm_opts J1)"
chk "J1 기본은 빈 값"          "0|" "$(run jvm_opts J1)"
# measure 가 JAR 를 실제로 쓰는지: 없는 jar 면 Docker 를 부르기 전에 그 경로로 멈춘다.
# 실제 실행처럼 전역 환경변수로 넘긴다. 깨져도 측정이 돌지 않게 ROOT 는 빈 임시 폴더, docker 는 가짜.
T=$(mktemp -d)
chk "measure 는 JAR 를 쓴다" "하네스 실패: jar 가 없다: /nonexistent/p.jar (측정 앱은 bench 의 bootJar, CLAUDE.md 참고)" \
	"$(export JAR=/nonexistent/p.jar; ROOT=$T; docker() { echo "docker 호출됨" >&2; return 1; }; measure S6 1 2>&1 >/dev/null)"
rm -rf "$T"
chk "바이트를 MiB 로"  "0|255.0" "$(run bytes_to_mib 267386880)"
chk "숫자가 아니면 실패" "1|" "$(run bytes_to_mib 'cat: no such file')"

# --- scenario: 요청서 5절 표 그대로 "DB상한 shared_buffers 앱상한 JVM티어 티어MB"
chk "S1" "0|384m 128MB 128m J1 512"  "$(run scenario S1)"
chk "S2" "0|384m 128MB 128m J2 512"  "$(run scenario S2)"
chk "S3" "0|256m 64MB 256m J1 512"   "$(run scenario S3)"
chk "S4" "0|256m 64MB 256m J2 512"   "$(run scenario S4)"
chk "S5" "0|512m 256MB 512m J1 1024" "$(run scenario S5)"
chk "S6" "0|384m 128MB 180m J1 512"  "$(run scenario S6)"
chk "S7" "0|384m 128MB 180m J2 512"  "$(run scenario S7)"
chk "없는 시나리오" "1|" "$(run scenario S9)"
chk "J1 은 옵션 없음" "0|" "$(run jvm_opts J1)"
chk "J2 옵션" "0|-Xss512k -XX:TieredStopAtLevel=1" "$(run jvm_opts J2)"

# --- judge <유휴 상태> <부하 후 상태> <OOM 건수> <ab 목록> <ab 단건>
chk "모두 정상이면 PASS" "0|PASS" "$(run judge 'true false' 'true false' 0 "$OK_AB" "$OK_AB")"
chk "유휴 때 OOMKilled"  "1" "$(run judge 'true true' 'true false' 0 "$OK_AB" "$OK_AB" | cut -d'|' -f1)"
chk "부하 뒤 죽음"        "1" "$(run judge 'true false' 'false true' 0 "$OK_AB" "$OK_AB" | cut -d'|' -f1)"
chk "OOM 1건"            "1" "$(run judge 'true false' 'true false' 1 "$OK_AB" "$OK_AB" | cut -d'|' -f1)"
chk "ab 목록 실패"        "1" "$(run judge 'true false' 'true false' 0 "$SHORT_AB" "$OK_AB" | cut -d'|' -f1)"
chk "ab 단건이 끊김"      "1" "$(run judge 'true false' 'true false' 0 "$OK_AB" "$RESET_AB" | cut -d'|' -f1)"
multi=$(judge 'true false' 'true false' 3 "$SHORT_AB" "$OK_AB" 2>/dev/null)
case $multi in FAIL:*OutOfMemoryError*ab\ 목록*) pass=$((pass+1)) ;; *) fail=$((fail+1)); echo "FAIL: 실패 사유가 모두 나와야 한다 ($multi)" ;; esac

# --- redact: 로그에서 생성 비밀번호를 지운다
chk "생성 비밀번호 가림" "0|Using generated security password: [제거됨]" \
  "$(run redact <<<"Using generated security ""password: 1234-abcd")"
chk "다른 줄은 그대로" "0|Started BenchApplication in 5 seconds" "$(run redact <<<'Started BenchApplication in 5 seconds')"

# --- TARGET=core: 코어 jar 측정. 경로는 "<기동 확인> <부하 목록 칸> <부하 단건 칸>"
chk "대상 기본은 측정 앱" "0|/api/posts/1 /api/posts?page=3 /api/posts/500" "$(run target_paths)"
# 설치 모드도 /api/health 는 200 이라, 운영 모드에만 있는 /api/site 로 떴는지 본다
chk "코어는 /api/site 로 기동 확인" "0|/api/site /api/site /api/health" "$(TARGET=core run target_paths)"
chk "모르는 대상은 거부" "1|" "$(TARGET=x run target_paths)"
# --- LOAD_PROFILE: 코어의 부하 칸만 공개 경로로(1-C 끝 측정 스펙 2절). 프로필이 없으면 위 기본 그대로
chk "프로필 s" "0|/api/site /api/menus /api/pages/measure-s" "$(TARGET=core LOAD_PROFILE=public-s run target_paths)"
chk "프로필 m" "0|/api/site /api/menus /api/pages/measure-m" "$(TARGET=core LOAD_PROFILE=public-m run target_paths)"
chk "프로필 l" "0|/api/site /api/menus /api/pages/measure-l" "$(TARGET=core LOAD_PROFILE=public-l run target_paths)"
chk "프로필 빈 값은 기존 경로" "0|/api/site /api/site /api/health" "$(TARGET=core LOAD_PROFILE= run target_paths)"
chk "모르는 프로필은 거부" "1|" "$(TARGET=core LOAD_PROFILE=public-x run target_paths)"
chk "측정 앱에 프로필은 거부" "1|" "$(TARGET=bench LOAD_PROFILE=public-s run target_paths)"
chk "TARGET 미지정(측정 앱)에 프로필은 거부" "1|" "$(LOAD_PROFILE=public-s run target_paths)"
chk "measure 는 프로필 오류를 docker 전에 하네스 실패로" "하네스 실패: TARGET·LOAD_PROFILE 조합이 틀리다 (TARGET=bench|core, LOAD_PROFILE 은 core 에서 public-s|public-m|public-l|board|board-q|search-wide|shop|shop-q)" \
	"$(export TARGET=bench LOAD_PROFILE=public-s JAR=/nonexistent/p.jar; docker() { echo "docker 호출됨" >&2; return 1; }; measure S6 1 2>&1 >/dev/null)"

# --- size_gt <실제> <하한>: 부하 앞 점검의 응답 바이트 판정(하한만 본다 — 정확한 JSON 바이트 식은 쓰지 않는다)
chk "하한보다 크면 성공"     "0" "$(run size_gt 13 12 | cut -d'|' -f1)"
chk "하한과 같으면 실패"     "1" "$(run size_gt 12 12 | cut -d'|' -f1)"
chk "하한보다 작으면 실패"   "1" "$(run size_gt 11 12 | cut -d'|' -f1)"
chk "실제가 비숫자면 실패"   "1" "$(run size_gt 'abc' 5 | cut -d'|' -f1)"
chk "실제가 빈 값이면 실패"  "1" "$(run size_gt '' 5 | cut -d'|' -f1)"
chk "하한이 비숫자면 실패"   "1" "$(run size_gt 5 'x' | cut -d'|' -f1)"
chk "하한이 빈 값이면 실패"  "1" "$(run size_gt 5 '' | cut -d'|' -f1)"

# --- judge: 요청이 500(Non-2xx)으로 끝나면 처리량이 높아도 FAIL. OOM 이 로그 대신 500 으로 나오는 경우를 잡는다(스펙 1.4).
# 이미 구현된 동작의 특성화 단언이라 Red 가 없다 — ab_ok 의 Non-2xx 조건을 지우는 변이로 깨져야 한다
chk "목록이 Non-2xx 면 FAIL(OOM 로그 0·컨테이너 정상이어도)" "1|FAIL: ab 목록 실패" "$(run judge 'true false' 'true false' 0 "$NON2XX_AB" "$OK_AB")"
chk "단건이 Non-2xx 면 FAIL" "1|FAIL: ab 단건 실패" "$(run judge 'true false' 'true false' 0 "$OK_AB" "$NON2XX_AB")"
chk "둘 다 Non-2xx 면 사유 둘" "1|FAIL: ab 목록 실패, ab 단건 실패" "$(run judge 'true false' 'true false' 0 "$NON2XX_AB" "$NON2XX_AB")"
CORE_CFG=$'db.url=jdbc:postgresql://bench-db:5432/m\ndb.user=m\ndb.password=m\nsite.url=http://measure.ondolith.test\ncookies.secure=false\nseal.key=KEY\nupload.dir=/tmp/uploads\nbackup.dir=/tmp/backups\ninstalled.at=2026-11-14T00:00:00Z'
chk "코어 설정 파일" "0|$CORE_CFG" "$(run core_config bench-db KEY 2026-11-14T00:00:00Z)"

# 4-B IP 한도: 부하는 한 IP 에서 수천 번 목록을 부른다 — 코어를 띄울 때 크게 준다
o=$(CORE_DIR=/c jar=/j.jar JOPTS=-Xmx180m APP=a NET=n PLATFORM=p APP_MF= JRE_IMAGE=img; docker() { echo "$*" >&2; }; core_app 2>&1 >/dev/null)
chk "코어는 목록 IP 한도를 크게 주고 띄운다" "yes" "$([[ $o == *"--ondolithj.rate-limit.public-read-ip=1000000"* ]] && echo yes || echo no)"

# --- platform_ok <검사값> <PLATFORM>: 이미지·Docker 서버의 os/arch 가 PLATFORM 과 같아야 한다
chk "플랫폼 같으면 통과" "0|" "$(run platform_ok linux/arm64 linux/arm64)"
chk "아키텍처가 다르면 실패" "1|" "$(run platform_ok linux/amd64 linux/arm64)"
chk "검사값이 비면 실패" "1|" "$(run platform_ok '' linux/arm64)"
chk "PLATFORM 이 비면 실패" "1|" "$(run platform_ok linux/arm64 '')"
# Docker 서버가 꺼져 있으면 기본 PLATFORM 과 서버 값이 함께 빈다 — 같아도 실패
chk "둘 다 비면 실패" "1|" "$(run platform_ok '' '')"

# --- M7: 코어 jar 사진 측정(1-C3 스펙 11절). 자원은 S7 과 같고 코어만 잰다
chk "M7 은 S7 과 같은 자원" "$(run scenario S7)" "$(run scenario M7)"
chk "M7 대상 core 는 통과" "0" "$(TARGET=core run m7_target_ok | cut -d'|' -f1)"
chk "M7 대상 bench 는 실패" "1" "$(TARGET=bench run m7_target_ok | cut -d'|' -f1)"
chk "M7 대상 빈 값(기본 bench)은 실패" "1" "$(TARGET='' run m7_target_ok | cut -d'|' -f1)"
# measure 가 실제로 막는지: Docker 를 부르기 전에 멈춘다(docker 는 가짜)
chk "measure M7 은 TARGET=core 만" "하네스 실패: M7 은 TARGET=core 만" \
	"$(export TARGET=bench JAR=/nonexistent/p.jar; docker() { echo "docker 호출됨" >&2; return 1; }; measure M7 1 2>&1 >/dev/null)"

# --- photo_inputs_ok <photos.txt 내용>: "이름 형식 폭 높이 바이트", 11.2 표의 순서·꼴, 0 < 바이트 ≤ 10 MiB
PH=$'main jpeg 4000 3000 4100000\nicc jpeg 4000 3000 4100500\np8m jpeg 3264 2448 2800000\np5m jpeg 2560 1920 2000000\nbig jpeg 6000 4000 8200000\nw43j jpeg 3839 2879 3700000\nw11j jpeg 3839 3839 4900000\nw43p png 3839 2879 300000\nw11p png 3839 3839 400000\nw11p16 png 3839 3839 10485760\nprog jpeg 4000 3000 3900000'
chk "맞는 열한 줄은 통과(10 MiB 정확히도)" "0" "$(run photo_inputs_ok "$PH" | cut -d'|' -f1)"
chk "한 장 10485761 바이트는 실패" "1" "$(run photo_inputs_ok "${PH/10485760/10485761}" | cut -d'|' -f1)"
chk "icc 줄이 없으면 실패" "1" "$(run photo_inputs_ok "$(grep -v '^icc ' <<<"$PH")" | cut -d'|' -f1)"
chk "prog(점진식, 최종 검토 I-1) 줄이 없으면 실패" "1" "$(run photo_inputs_ok "$(grep -v '^prog ' <<<"$PH")" | cut -d'|' -f1)"
chk "prog 가 3999 폭이면 실패" "1" "$(run photo_inputs_ok "${PH/prog jpeg 4000/prog jpeg 3999}" | cut -d'|' -f1)"
chk "순서가 바뀌면 실패" "1" "$(run photo_inputs_ok "$(sed -e '1{h;d;}' -e '2{G;}' <<<"$PH")" | cut -d'|' -f1)"
chk "main 폭 3999 는 실패" "1" "$(run photo_inputs_ok "${PH/main jpeg 4000/main jpeg 3999}" | cut -d'|' -f1)"
chk "바이트가 숫자가 아니면 실패" "1" "$(run photo_inputs_ok "${PH/4100000/x}" | cut -d'|' -f1)"
chk "바이트 0 은 실패" "1" "$(run photo_inputs_ok "${PH/4100000/0}" | cut -d'|' -f1)"
chk "icc 가 png 면 실패" "1" "$(run photo_inputs_ok "${PH/icc jpeg/icc png}" | cut -d'|' -f1)"
chk "빈 입력은 실패" "1" "$(run photo_inputs_ok '' | cut -d'|' -f1)"
chk "실패 사유는 stderr 에" "1" "$(photo_inputs_ok "${PH/4100000/x}" 2>&1 >/dev/null | grep -c main)"

# --- photo_judge <사진 뒤 상태> <OOM 건수> <health 상태> <이름=상태:폭x높이 …> (스펙 11.3 고정 입력 표)
R='main=201:1440x1920 icc=201:1440x1920 p8m=201:1440x1920 p5m=201:1920x1440 big=201:1281x1920 w43j=422:- w11j=422:- w43p=422:- w11p=422:- w11p16=422:- prog=422:-'
# rep <이름> <값>: R 에서 그 사진의 값만 바꾼다
rep() { local i o=""; for i in $R; do case $i in "$1="*) o="$o $1=$2" ;; *) o="$o $i" ;; esac; done; echo "${o# }"; }
# pjchk <이름> <기대 종료> <출력에 있어야 할 글> <없어야 할 글> <photo_judge 인자...>
pjchk() {
	local n=$1 code=$2 has=$3 hasnt=$4 o c
	shift 4
	o=$(photo_judge "$@" 2>/dev/null); c=$?
	if [ "$c" = "$code" ] && case $o in *"$has"*) true ;; *) false ;; esac \
		&& { [ -z "$hasnt" ] || case $o in *"$hasnt"*) false ;; *) true ;; esac; }; then
		pass=$((pass+1))
	else fail=$((fail+1)); echo "FAIL: $n (종료 $c, 출력 [$o])"; fi
}
# shellcheck disable=SC2086
{
pjchk "모두 정상이면 PASS" 0 PASS "" 'true false' 0 200 $R
pjchk "big 422 도 PASS" 0 PASS "" 'true false' 0 200 $(rep big 422:-)
# 점진식은 계수 버퍼를 힙 밖에 잡아 180m 에서 422 일 수 있다 — 필수가 아니다(201 또는 422, 죽지 않음)
pjchk "prog 201(긴 변 1920)도 PASS" 0 PASS "" 'true false' 0 200 $(rep prog 201:1440x1920)
pjchk "prog 500 은 실패, 7.2 아님" 1 "prog 이 500" "7.2" 'true false' 0 200 $(rep prog 500:-)
pjchk "prog 201 축소 안 됨은 실패" 1 "prog 결과 3000x4000 — 긴 변 1920 아님" "" 'true false' 0 200 $(rep prog 201:3000x4000)
pjchk "prog 를 빼면 사진이 모자람" 1 "사진이 모자람(prog)" "" 'true false' 0 200 $(rep prog x | sed 's/ prog=x//')
pjchk "OOMKilled" 1 "FAIL:" "7.2" 'true true' 0 200 $R
pjchk "OOMKilled 사유" 1 "OOMKilled" "" 'true true' 0 200 $R
pjchk "죽음" 1 "죽음" "7.2" 'false false' 0 200 $R
pjchk "OOM 1건" 1 "OutOfMemoryError" "" 'true false' 1 200 $R
pjchk "OOM 빈 값은 비숫자" 1 "비숫자" "" 'true false' '' 200 $R
pjchk "OOM x 는 비숫자" 1 "비숫자" "" 'true false' x 200 $R
pjchk "health 000" 1 "health 000" "" 'true false' 0 000 $R
pjchk "health 503" 1 "health 503" "" 'true false' 0 503 $R
pjchk "health 빈 값" 1 "health" "" 'true false' 0 '' $R
for p in main icc p8m p5m; do
	pjchk "필수 $p 422 는 7.2" 1 "$p 이 422 — 7.2" "" 'true false' 0 200 $(rep $p 422:-)
	pjchk "필수 $p 빈 상태는 7.2 아님" 1 "$p 이 빈 상태" "7.2" 'true false' 0 200 $(rep $p :)
	pjchk "필수 $p 500 은 7.2 아님" 1 "$p 이 500" "7.2" 'true false' 0 200 $(rep $p 500:-)
done
for v in 1440x1919 1440x1921 - x '' 1440x 1440x1920x1; do
	pjchk "필수 main 201:$v 는 긴 변 1920 아님" 1 "main 결과 $v — 긴 변 1920 아님" "7.2" 'true false' 0 200 $(rep main "201:$v")
done
pjchk "나머지 201:3839x2879(축소 안 됨)" 1 "w43j 결과 3839x2879 — 긴 변 1920 아님" "7.2" 'true false' 0 200 $(rep w43j 201:3839x2879)
pjchk "나머지 201:1920x1440 은 PASS" 0 PASS "" 'true false' 0 200 $(rep w43j 201:1920x1440)
for s in 500 413 503 ''; do
	pjchk "나머지 상태 [$s]" 1 "w11p 이 ${s:-빈 상태}" "7.2" 'true false' 0 200 $(rep w11p "$s:-")
done
pjchk "icc 를 빼면 사진이 모자람" 1 "사진이 모자람(icc)" "" 'true false' 0 200 $(rep icc x | sed 's/icc=x //')
pjchk "같은 이름 둘" 1 "같은 이름 둘(big)" "" 'true false' 0 200 $R big=422:-
pjchk "모르는 이름" 1 "모르는 사진(foo)" "" 'true false' 0 200 $R foo=422:-
pjchk "= 가 없는 인자" 1 "사진 인자 꼴 이상(main)" "" 'true false' 0 200 $(rep w43j 422:-) main
pjchk "사진 인자가 하나도 없음" 1 "사진이 모자람(main" "" 'true false' 0 200
}
pjchk "사유가 모두 나온다" 1 "OutOfMemoryError" "" 'true false' 2 503 $(rep main 422:-)
case $(photo_judge 'true false' 2 503 $(rep main 422:-)) in *health\ 503*main\ 이\ 422*) pass=$((pass+1)) ;; *) fail=$((fail+1)); echo "FAIL: 사유가 모두 나와야 한다" ;; esac

# --- swap 조건(2026-11-25 사용자 결정: 512MB 서버는 swap 1GB 전제)
chk "티어 512 는 swap 1024 MiB" "0|1024" "$(run tier_swap_mib 512)"
chk "티어 1024 는 swap 없음"     "0|0" "$(run tier_swap_mib 1024)"
# mem_flags <상한> <swap MiB>: --memory 와 --memory-swap(= 상한 + swap) 을 늘 함께
chk "180m + 1024 → 1204m" "0|--memory=180m --memory-swap=1204m" "$(run mem_flags 180m 1024)"
chk "128m + 1024 → 1152m" "0|--memory=128m --memory-swap=1152m" "$(run mem_flags 128m 1024)"
chk "swap 0 이면 같은 값"  "0|--memory=384m --memory-swap=384m" "$(run mem_flags 384m 0)"
chk "S5 앱 512m 은 swap 없음" "0|--memory=512m --memory-swap=512m" "$(run mem_flags 512m "$(tier_swap_mib 1024)")"
for v in 1g 180 '' abc 180M m 1.5m; do chk "상한 [$v] 는 거부" "1|" "$(run mem_flags "$v" 0)"; done
chk "swap 이 숫자가 아니면 거부" "1|" "$(run mem_flags 180m x)"
chk "swap 빈 값은 거부" "1|" "$(run mem_flags 180m '')"
# SWAP_MIB_OVERRIDE: 티어 512 앱의 swap 허용치 재정의(2026-12-02 사용자 결정). 기본 1024, 상한 1024
chk "재정의 900"                 "0|900"  "$(SWAP_MIB_OVERRIDE=900 run tier_swap_mib 512)"
chk "재정의 상한 1024 는 통과"     "0|1024" "$(SWAP_MIB_OVERRIDE=1024 run tier_swap_mib 512)"
chk "재정의 1 은 통과"            "0|1"    "$(SWAP_MIB_OVERRIDE=1 run tier_swap_mib 512)"
chk "재정의 1025 는 거부"         "1|"     "$(SWAP_MIB_OVERRIDE=1025 run tier_swap_mib 512)"
chk "재정의 0 은 거부"            "1|"     "$(SWAP_MIB_OVERRIDE=0 run tier_swap_mib 512)"
chk "재정의 비숫자는 거부"         "1|"     "$(SWAP_MIB_OVERRIDE=abc run tier_swap_mib 512)"
chk "재정의 음수는 거부"           "1|"     "$(SWAP_MIB_OVERRIDE=-5 run tier_swap_mib 512)"
chk "재정의 앞 0 은 거부(8진수 함정)" "1|"  "$(SWAP_MIB_OVERRIDE=0900 run tier_swap_mib 512)"
chk "재정의 소수·지수는 거부"       "1|"     "$(SWAP_MIB_OVERRIDE=1e3 run tier_swap_mib 512)"
chk "재정의 아주 긴 숫자는 거부"    "1|"     "$(SWAP_MIB_OVERRIDE=99999999999999999999 run tier_swap_mib 512)"
chk "재정의가 빈 값이면 거부"       "1|"     "$(SWAP_MIB_OVERRIDE= run tier_swap_mib 512)"
chk "티어 1024 는 재정의를 무시"    "0|0"    "$(SWAP_MIB_OVERRIDE=900 run tier_swap_mib 1024)"
chk "재정의 없으면 그대로 1024"     "0|1024" "$(unset SWAP_MIB_OVERRIDE; run tier_swap_mib 512)"
# 배선: 날것의 --memory= 는 mem_flags 안 한 곳뿐, DB 한 곳·앱 두 곳(코어·측정 앱)이 그 값을 쓴다
chk "--memory= 는 mem_flags 안에만" "1" "$(grep -c -- '--memory=' measure.sh)"
chk "DB 는 DB_MF" "1" "$(grep -c 'docker run .*--cpus=1 \$DB_MF' measure.sh)"
chk "앱 둘은 APP_MF" "2" "$(grep -c 'docker run .*--cpus=1 \$APP_MF' measure.sh)"

# swap_free_ok <meminfo> <필요 MiB>: 시작 때 VM SwapFree(MiB) 를 내고, 줄 없음·비숫자·부족이면 실패
MI=$'MemTotal:        8000000 kB\nSwapTotal:       2097148 kB\nSwapFree:        1126400 kB\nZswap:  0 kB'
chk "넉넉하면 MiB 를 낸다" "0|1100" "$(run swap_free_ok "$MI" 1024)"
chk "정확히 같으면 통과" "0|1024" "$(run swap_free_ok "${MI/1126400/1048576}" 1024)"
chk "1 MiB 모자라면 실패" "1|" "$(run swap_free_ok "${MI/1126400/1047552}" 1024)"
chk "1 KiB 모자라도 실패" "1|" "$(run swap_free_ok "${MI/1126400/1048575}" 1024)"
chk "SwapFree 줄 없음은 실패" "1|" "$(run swap_free_ok "$(grep -v '^SwapFree' <<<"$MI")" 0)"
chk "비숫자는 실패" "1|" "$(run swap_free_ok "${MI/1126400/abc}" 0)"
chk "빈 값은 실패" "1|" "$(run swap_free_ok "${MI/1126400 kB/}" 0)"
chk "빈 입력은 실패" "1|" "$(run swap_free_ok '' 0)"
chk "필요 0 이면 SwapFree 0 도 통과" "0|0" "$(run swap_free_ok "${MI/1126400/0}" 0)"
chk "부족 사유는 stderr 에" "1" "$(swap_free_ok "${MI/1126400/1000}" 1024 2>&1 >/dev/null | grep -c 1024)"
chk "비숫자 사유는 읽지 못함" "1" "$(swap_free_ok "${MI/1126400/abc}" 0 2>&1 >/dev/null | grep -c '읽지 못했다')"
# measure 가 실제로 막는지: 부족하면 결과 폴더를 지우기 전에 exit 2(docker 는 가짜, 진짜로 새지 않는다)
T=$(mktemp -d); mkdir -p "$T/results/S6-1"; : >"$T/results/S6-1/keep"; : >"$T/p.jar"
fake_docker() {
	case $1 in
		version | image) echo linux/arm64 ;;
		pull) ;;
		run) case " $* " in *" cat /proc/meminfo "*) printf 'SwapTotal: 1024000 kB\nSwapFree: 1023000 kB\n' ;; *) echo "docker 호출됨: $*" >&2; return 1 ;; esac ;;
		*) echo "docker 호출됨: $*" >&2; return 1 ;;
	esac
}
o=$(export JAR=$T/p.jar PLATFORM=linux/arm64; ROOT=$T; docker() { fake_docker "$@"; }; measure S6 1 2>&1 >/dev/null); c=$?
chk "SwapFree 부족은 하네스 실패(exit 2)" "2" "$c"
case $o in "하네스 실패: "*SwapFree*) pass=$((pass+1)) ;; *) fail=$((fail+1)); echo "FAIL: SwapFree 부족 사유 ($o)" ;; esac
chk "옛 결과 폴더는 그대로" "yes" "$([ -f "$T/results/S6-1/keep" ] && echo yes)"
# 실제로 넘기는 인자: SwapFree 가 넉넉하면 DB·앱 docker run 에 --memory-swap 이 붙는다(기동 확인에서 끊고 finish 로 끝난다)
mkdir -p "$T/bench"; : >"$T/bench/seed.sql"
args_of() { # args_of <시나리오>: 이 회차의 DB·앱 docker run -d 인자 중 메모리 칸, 그리고 summary 다섯째 줄
	: >"$T/args"
	( export JAR=$T/p.jar PLATFORM=linux/arm64; ROOT=$T
	docker() {
		case $1 in
			version | image) echo linux/arm64 ;;
			pull | rm | network | exec | logs | inspect) ;;
			run) case " $* " in
				*" cat /proc/meminfo "*) printf 'SwapFree: 1126400 kB\n' ;;
				*" -d "*) echo "$*" | grep -o -- '--name [^ ]*\|--memory[^ ]*' | tr '\n' ' ' >>"$T/args"; echo >>"$T/args" ;;
				*) return 1 ;;
			esac ;;
			*) echo "docker 호출됨: $*" >&2; return 1 ;;
		esac
	}
	measure "$1" 1 >/dev/null 2>&1 )
	cat "$T/args"; sed -n 5p "$T/results/$1-1/summary.txt"
}
chk "S6: DB swap 없음, 앱 1204m" $'--name bench-db --memory=384m --memory-swap=384m \n--name bench-app --memory=180m --memory-swap=1204m \nswap허용(MiB)=1024 VMSwapFree시작(MiB)=1100' "$(args_of S6)"
chk "S5: 티어 1024 는 앱도 swap 없음" $'--name bench-db --memory=512m --memory-swap=512m \n--name bench-app --memory=512m --memory-swap=512m \nswap허용(MiB)=0 VMSwapFree시작(MiB)=1100' "$(args_of S5)"
# 재정의: 앱 swap 이 900 → --memory-swap=1080m, summary 와 run.log 머리 줄에 남는다. 기본 회차의 머리 줄에는 「재정의」가 없다
chk "재정의 900: 앱 1080m·summary 900" $'--name bench-db --memory=384m --memory-swap=384m \n--name bench-app --memory=180m --memory-swap=1080m \nswap허용(MiB)=900 VMSwapFree시작(MiB)=1100' "$(SWAP_MIB_OVERRIDE=900 args_of S6)"
chk "재정의 run.log 머리 줄에 재정의" "1" "$(sed -n 1p "$T/results/S6-1/run.log" | grep -c '재정의')"
chk "재정의 머리 줄에 실제 값" "1" "$(sed -n 1p "$T/results/S6-1/run.log" | grep -c 'swap 900 MiB')"
args_of S6 >/dev/null
chk "기본 회차 머리 줄에는 재정의 없음" "0" "$(sed -n 1p "$T/results/S6-1/run.log" | grep -c '재정의')"
# 잘못된 재정의는 docker 에 닿기 전에 하네스 실패
o=$(export JAR=$T/p.jar PLATFORM=linux/arm64 SWAP_MIB_OVERRIDE=1025; ROOT=$T; docker() { echo "docker 호출됨: $*" >&2; return 1; }; measure S6 1 2>&1 >/dev/null); c=$?
chk "재정의 1025 는 exit 2" "2" "$c"
case $o in "하네스 실패: "*SWAP_MIB_OVERRIDE*) pass=$((pass+1)) ;; *) fail=$((fail+1)); echo "FAIL: 재정의 거부 사유 ($o)" ;; esac
# summary 다섯째 줄: swap 허용·시작 때 VM SwapFree. 앞 네 줄은 그대로, summarize 표도 그대로
OUT=$T/r/S6-1; mkdir -p "$OUT"
( SWAP_MIB=1024 VM_SWAP_FREE=1100; finish S6 1 PASS 5.0 150.0 50.0 512 170.0 178.0 60.0 "300.00 / 900.00" "목록 5000/0/0 단건 5000/0/0" >/dev/null )
# photo_run(M7) 은 Docker 호출이 많아 행동 시험 대신: summary 를 쓰는 두 곳(finish·photo_run)이 같은 줄을 낸다
chk "summary 를 쓰는 두 곳 모두 swap 줄" "2" "$(grep -c 'echo "swap허용(MiB)=$SWAP_MIB VMSwapFree시작(MiB)=$VM_SWAP_FREE"' measure.sh)"
chk "summary 다섯째 줄" "swap허용(MiB)=1024 VMSwapFree시작(MiB)=1100" "$(sed -n 5p "$OUT/summary.txt")"
chk "summary 첫 줄 그대로" "시나리오=S6 회차=1 판정=PASS" "$(sed -n 1p "$OUT/summary.txt")"
chk "summary 넷째 줄 그대로" "처리량(req/s)=300.00 / 900.00 요청=목록 5000/0/0 단건 5000/0/0" "$(sed -n 4p "$OUT/summary.txt")"
( SWAP_MIB=900 VM_SWAP_FREE=1100 SWAP_PEAK=74.3; OUT=$T/r/S6-1; finish S6 1 PASS 5.0 150.0 50.0 512 170.0 178.0 60.0 "300.00 / 900.00" "목록 5000/0/0 단건 5000/0/0" >/dev/null )
chk "summary 여섯째 줄: swap 최고" "앱swap최고(MiB)=74.3" "$(sed -n 6p "$OUT/summary.txt")"
chk "swap 최고가 있어도 다섯째 줄 그대로" "swap허용(MiB)=900 VMSwapFree시작(MiB)=1100" "$(sed -n 5p "$OUT/summary.txt")"
( SWAP_MIB=1024 VM_SWAP_FREE=1100; unset SWAP_PEAK; finish S6 1 PASS 5.0 150.0 50.0 512 170.0 178.0 60.0 "300.00 / 900.00" "목록 5000/0/0 단건 5000/0/0" >/dev/null )
chk "swap 최고를 못 읽으면 읽지 못함" "앱swap최고(MiB)=읽지 못함" "$(sed -n 6p "$OUT/summary.txt")"
chk "measure 가 memory.swap.peak 를 읽는다" "1" "$(grep -c 'memory.swap.peak' measure.sh)"
with=$(bash scripts/summarize.sh "$T/r"); sed '5,6d' "$OUT/summary.txt" >"$T/s4" && mv "$T/s4" "$OUT/summary.txt"
chk "새 줄이 있어도 summarize 표가 같다" "$(bash scripts/summarize.sh "$T/r")" "$with"
# --- cleanup: postgres 이미지는 VOLUME 을 선언한다 — -v 없이 지우면 익명 볼륨이 남는다(1-C 끝 측정 스펙 2.1절)
( APP=a DB=d CLIENT=c NET=n; unset CORE_DIR; docker() { echo "$*" >>"$T/dk"; }; cleanup )
chk "cleanup 은 컨테이너를 -v 로 지운다(익명 볼륨 누수 방지)" "rm -fv a d c" "$(sed -n 1p "$T/dk")"
# --- seed_floors <시드 출력> <프로필>: 부하 앞 점검의 하한 "<목록 하한> <단건 하한>"(스펙 2절 — 목록=메뉴 제목 바이트 합, 단건=본문 바이트의 90%)
SEED=$'measure-l|190000|450000\nmeasure-m|20000|45001\nmeasure-s|2000|4500\nmenus|100|10|3000'
chk "s 프로필 하한" "0|3000 4050" "$(run seed_floors "$SEED" public-s)"
chk "m 프로필 하한(내림)" "0|3000 40500" "$(run seed_floors "$SEED" public-m)"
chk "l 프로필 하한" "0|3000 405000" "$(run seed_floors "$SEED" public-l)"
chk "프로필에 맞는 줄이 없으면 실패" "1|" "$(run seed_floors $'menus|100|10|3000' public-s)"
chk "menus 줄이 없으면 실패" "1|" "$(run seed_floors $'measure-s|2000|4500' public-s)"
chk "숫자가 아니면 실패" "1|" "$(run seed_floors $'measure-s|2000|x\nmenus|100|10|3000' public-s)"
chk "모르는 프로필은 실패" "1|" "$(run seed_floors "$SEED" public-x)"
# --- preflight <경로> <하한>: 부하 앞 점검. docker 를 스텁으로 갈아 응답 바이트를 고정한다(wget 이 200 이 아니면 docker 가 실패한다)
pf() { ( NET=n APP=a HTTPD=h PLATFORM=p OUT=$T/pf; mkdir -p "$OUT"; docker() { [ "$PF_BYTES" != FAIL ] && echo "$PF_BYTES"; }; preflight "$@" ) 2>&1; echo "exit=$?"; }
chk "하한보다 크면 통과하고 실제 바이트를 run.log 에 남긴다" "점검 /api/menus: 500바이트 (하한 400 초과)
exit=0" "$(PF_BYTES=500 pf /api/menus 400)"
chk "run.log 에 점검 줄" "1" "$(grep -c '점검 /api/menus: 500바이트' "$T/pf/run.log")"
chk "공백이 섞인 바이트도 읽는다" "1" "$(PF_BYTES='  500 ' pf /api/menus 400 | grep -c 'exit=0')"
chk "하한과 같으면 하네스 실패(exit 2)" "하네스 실패: 부하 앞 점검: /api/pages/measure-s 응답 400바이트 (하한 400 초과여야 한다)
exit=2" "$(PF_BYTES=400 pf /api/pages/measure-s 400)"
chk "200 이 아니면 하네스 실패(exit 2)" "하네스 실패: 부하 앞 점검: /api/menus 이 200 이 아니다
exit=2" "$(PF_BYTES=FAIL pf /api/menus 400)"
chk "바이트가 비면 하네스 실패(exit 2)" "1" "$(PF_BYTES='' pf /api/menus 400 | grep -c 'exit=2')"
chk "하한이 비면 하네스 실패(exit 2)" "1" "$(PF_BYTES=500 pf /api/menus '' | grep -c 'exit=2')"
rm -rf "$T"

# --- Phase 2 끝 측정: 게시판 프로필(코어만). 칸에 공백이 없어야 read -r 로 갈린다(검색어는 퍼센트 인코딩)
chk "프로필 board(목록 1쪽, 글 1000 보기)" "0|/api/site /api/boards/measure-board/posts /api/boards/measure-board/posts/00000000-0000-4000-8000-000000001000" "$(TARGET=core LOAD_PROFILE=board run target_paths)"
chk "프로필 board-q(게시판 안 q=게시, 통합 q=a)" "0|/api/site /api/boards/measure-board/posts?q=%EA%B2%8C%EC%8B%9C /api/search?q=a" "$(TARGET=core LOAD_PROFILE=board-q run target_paths)"
chk "프로필 search-wide(한 글자 접두 열 개, 구절)" "0|/api/site /api/search?q=a%20b%20c%20d%20e%20f%20g%20h%20i%20j /api/search?q=2026-1" "$(TARGET=core LOAD_PROFILE=search-wide run target_paths)"
chk "측정 앱에 board 는 거부" "1|" "$(TARGET=bench LOAD_PROFILE=board run target_paths)"
for p in board board-q search-wide; do chk "$p 경로는 칸 셋" "3" "$(TARGET=core LOAD_PROFILE=$p target_paths | wc -w | tr -d ' ')"; done
# board_floors <시드 출력> <프로필>: board 의 단건 칸(글 보기)만 보기 하한, 다른 칸은 쪽 하한(0건·빈 쪽을 거른다)
BSEED=$'board|2000|40|5|6000|1038|1965|720|1595\nsearch|1883|1957|1937|486'
chk "board 하한" "0|720 1595" "$(run board_floors "$BSEED" board)"
chk "board-q 하한" "0|720 720" "$(run board_floors "$BSEED" board-q)"
chk "search-wide 하한" "0|720 720" "$(run board_floors "$BSEED" search-wide)"
chk "board 줄이 없으면 실패" "1|" "$(run board_floors 'search|1|2|3|4' board)"
chk "쪽 하한이 숫자가 아니면 실패" "1|" "$(run board_floors 'board|2000|40|5|6000|1038|1965|x|1595' board-q)"
chk "보기 하한이 비면 실패" "1|" "$(run board_floors 'board|2000|40|5|6000|1038|1965|720|' board)"
chk "모르는 프로필은 실패" "1|" "$(run board_floors "$BSEED" public-s)"
chk "measure 가 게시판 시드를 넣는다" "1" "$(grep -c '<"$ROOT/scripts/measure-board-seed.sql"' measure.sh)"
chk "measure 가 부하 뒤 EXPLAIN 을 남긴다" "1" "$(grep -c '<"$ROOT/scripts/measure-board-explain.sql"' measure.sh)"

# --- Phase 3 끝 측정: 쇼핑몰 프로필(코어만, 익명 GET). shop = 상품 목록 1쪽·상세, shop-q = 상품 검색(한 글자 접두 열 개·구절)
chk "프로필 shop(목록 1쪽, 상품 1000 상세)" "0|/api/site /api/shop/products /api/shop/products/measure-p-1000" "$(TARGET=core LOAD_PROFILE=shop run target_paths)"
chk "프로필 shop-q(검색 a~j, 구절)" "0|/api/site /api/shop/products?q=a%20b%20c%20d%20e%20f%20g%20h%20i%20j /api/shop/products?q=2026-1" "$(TARGET=core LOAD_PROFILE=shop-q run target_paths)"
chk "측정 앱에 shop 은 거부" "1|" "$(TARGET=bench LOAD_PROFILE=shop run target_paths)"
for p in shop shop-q; do chk "$p 경로는 칸 셋" "3" "$(TARGET=core LOAD_PROFILE=$p target_paths | wc -w | tr -d ' ')"; done
# site_type: 커머스는 Launcher 가 기동 전에 읽은 site.type 이 shop 일 때만 등록된다 — 쇼핑몰 프로필만 shop
for p in shop shop-q; do chk "$p 는 유형 shop" "shop" "$(LOAD_PROFILE=$p site_type)"; done
for p in '' public-s board board-q search-wide; do chk "[$p] 는 유형 cms" "cms" "$(LOAD_PROFILE=$p site_type)"; done
# board_floors 의 쇼핑몰 줄: shop 의 단건 칸(상세)만 상세 하한, shop-q 는 두 칸 모두 쪽 하한. 프로필과 다른 시드의 줄은 읽지 않는다
SSEED=$'shop|2000|40|24000|2000|6000|1038-1965|720|1416\nsearch|1937|486'
chk "shop 하한" "0|720 1416" "$(run board_floors "$SSEED" shop)"
chk "shop-q 하한" "0|720 720" "$(run board_floors "$SSEED" shop-q)"
chk "shop 에 게시판 시드는 실패" "1|" "$(run board_floors "$BSEED" shop)"
chk "board 에 쇼핑몰 시드는 실패" "1|" "$(run board_floors "$SSEED" board)"
chk "상세 하한이 비면 실패" "1|" "$(run board_floors 'shop|2000|40|24000|2000|6000|1038-1965|720|' shop)"
chk "measure 가 쇼핑몰 시드를 넣는다" "1" "$(grep -c '<"$ROOT/scripts/measure-shop-seed.sql"' measure.sh)"
# measure 의 순서: 첫 기동(빈 DB 마이그레이션) 뒤 유형을 넣고, 쇼핑몰이면 앱 컨테이너를 지우고 새로 띄워 다시 기동을 확인한다.
# docker 는 가짜 — 기동 확인은 첫 번만 200 이고, 그 뒤는 실패해 finish(FAIL)·하네스 실패로 끝난다. 기록: 앱 시작·유형 넣기·앱 지우기
T=$(mktemp -d); : >"$T/p.jar"
seq_of() {
	: >"$T/seq"; : >"$T/boots"
	( export TARGET=core LOAD_PROFILE=$1 JAR=$T/p.jar PLATFORM=linux/arm64; ROOT=$T
	trap cleanup EXIT  # measure 가 만든 코어 설정 임시 폴더를 지운다
	docker() {
		case $1 in
			version | image) echo linux/arm64 ;;
			pull | network | logs | inspect) ;;
			exec) case "$*" in *"('site.type', 'shop')"*) echo "유형 shop" >>"$T/seq" ;; *"('site.type', 'cms')"*) echo "유형 cms" >>"$T/seq" ;; esac ;;
			rm) [ "$2" = -f ] && echo "지움 $3" >>"$T/seq"; return 0 ;;
			run) case " $* " in
				*" cat /proc/meminfo "*) printf 'SwapFree: 1126400 kB\n' ;;
				*" --name bench-app "*) echo "앱 시작" >>"$T/seq" ;;
				*" -d "*) ;;
				*) echo x >>"$T/boots"; [ "$(wc -l <"$T/boots")" -eq 1 ] ;;
			esac ;;
			*) return 1 ;;
		esac
	}
	measure S5 1 >/dev/null 2>&1 )
	tr '\n' ' ' <"$T/seq"
}
chk "shop: 유형 shop 을 넣고 앱을 새로 띄운다" "앱 시작 유형 shop 지움 bench-app 앱 시작 " "$(seq_of shop)"
chk "shop-q 도 같다" "앱 시작 유형 shop 지움 bench-app 앱 시작 " "$(seq_of shop-q)"
chk "board 는 유형 cms, 다시 띄우지 않는다" "앱 시작 유형 cms " "$(seq_of board)"
chk "public-s 도 유형 cms, 다시 띄우지 않는다" "앱 시작 유형 cms " "$(seq_of public-s)"
rm -rf "$T"

# --- A5: 코어 jar 첨부 Tika 첫 사용·썸네일(Phase 2 끝 측정). 자원은 S5, 대상은 코어만
chk "A5 는 S5 와 같은 자원" "$(run scenario S5)" "$(run scenario A5)"
chk "measure A5 는 TARGET=core 만" "하네스 실패: A5 는 TARGET=core·LOAD_PROFILE 없이" \
	"$(export TARGET=bench JAR=/nonexistent/p.jar; docker() { echo "docker 호출됨" >&2; return 1; }; measure A5 1 2>&1 >/dev/null)"
chk "measure A5 에 프로필은 거부" "하네스 실패: A5 는 TARGET=core·LOAD_PROFILE 없이" \
	"$(export TARGET=core LOAD_PROFILE=board JAR=/nonexistent/p.jar; docker() { echo "docker 호출됨" >&2; return 1; }; measure A5 1 2>&1 >/dev/null)"
# perf_mib <jcmd PerfCounter.print 출력>: "힙 used 합(MiB) 메타스페이스 used(MiB) 적재 클래스 수"
PC=$'java.cls.loadedClasses=15028\nsun.gc.generation.0.space.0.used=0\nsun.gc.generation.0.space.1.used=0\nsun.gc.generation.0.space.2.used=1440048\nsun.gc.generation.1.space.0.used=34402008\nsun.gc.generation.1.capacity=44879872\nsun.gc.metaspace.used=80457824\nsun.gc.metaspace.capacity=81330176'
chk "힙·메타·클래스" "0|34.2 76.7 15028" "$(run perf_mib "$PC")"
chk "클래스 줄이 없으면 실패" "1|" "$(run perf_mib "$(grep -v loadedClasses <<<"$PC")")"
chk "메타 used 줄이 없으면 실패" "1|" "$(run perf_mib "$(grep -v metaspace.used <<<"$PC")")"
chk "세대 used 줄이 없으면 실패" "1|" "$(run perf_mib "$(grep -v 'space\.[0-9]*\.used' <<<"$PC")")"
chk "값이 숫자가 아니면 실패" "1|" "$(run perf_mib "${PC/80457824/abc}")"
chk "attach 오류 출력은 실패" "1|" "$(run perf_mib 'com.sun.tools.attach.AttachNotSupportedException: Unable to open socket file')"
# attach_ok <이름=상태 …>: 데우기(첨부 끔)는 409, 첨부 두 바퀴·사진은 201 이어야 한다
OKS="warm=409 txt1=201 pdf1=201 jpg1=201 txt2=201 pdf2=201 jpg2=201 photo=201"
chk "첨부·사진이 기대대로" "0" "$(run attach_ok "$OKS" | cut -d'|' -f1)"
chk "데우기가 201 이면 실패(Tika 첫 사용이 데우기에 섞인다)" "1" "$(run attach_ok "${OKS/warm=409/warm=201}" | cut -d'|' -f1)"
chk "첨부 422 는 실패" "1" "$(run attach_ok "${OKS/jpg1=201/jpg1=422}" | cut -d'|' -f1)"
chk "사진이 빠지면 실패" "1" "$(run attach_ok "${OKS% photo=201}" | cut -d'|' -f1)"
chk "빈 값은 실패" "1" "$(run attach_ok '' | cut -d'|' -f1)"
chk "실패 사유에 받은 상태" "1" "$(attach_ok "${OKS/pdf1=201/pdf1=-}" 2>&1 >/dev/null | grep -c 'pdf1=-')"
# 관리자 넣기는 photo_run·attach_run 이 함께 쓰고, 인증을 마친 계정이다(1-E3 뒤 미인증 로그인은 403)
chk "관리자 넣기는 한 곳" "1" "$(grep -c "INSERT INTO users (email, password_hash" measure.sh)"
chk "관리자는 인증 마침" "1" "$(grep -c "INSERT INTO users (email, password_hash, email_verified_at)" measure.sh)"

echo "measure: 통과 $pass / 실패 $fail"
[ "$fail" -eq 0 ]
