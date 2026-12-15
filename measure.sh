#!/usr/bin/env bash
# 시나리오 하나를 한 번 측정하고 판정한다.
#   ./measure.sh <S1..S7|M7|A5> [회차=1]  측정. 판정 실패 exit 1, 하네스 실패 exit 2
#                                     M7 은 TARGET=core 사진 측정(1-C3 스펙 11절), M7_DIAG=1 이면 진단 회차
#                                     A5 는 TARGET=core 첨부 Tika 첫 사용·썸네일(Phase 2 끝 측정, 자원은 S5)
#   ./measure.sh env                 측정 머신의 os/arch·이미지 참조·java·DB 판 기록
#   ./measure.sh clean               bench-* 컨테이너·네트워크·gradle 볼륨 삭제
#   LOAD_PROFILE=public-s|m|l        코어의 부하 경로를 공개 API 로(스펙 1-C 끝 측정 1.2)
#   LOAD_PROFILE=board|board-q|search-wide  코어의 부하 경로를 게시판 목록·글 보기·검색으로(Phase 2 끝 측정)
#   LOAD_PROFILE=shop|shop-q         코어를 쇼핑몰(site.type=shop)로 띄우고 부하 경로를 상품 목록·상세·검색으로(Phase 3 끝 측정)
# 위쪽 함수는 tests/measure.test.sh 가 source 해서 검증한다(Docker 불필요).

AB_N=5000  # ab 요청 수. 판정 기준이기도 하다

# docker stats 의 "사용량 / 상한" 칸에서 사용량을 MiB 숫자로. 0B·--·비숫자는 "재지 못함"(실패).
parse_mib() {
	local out
	out=$(printf '%s\n' "${1%% /*}" | awk '
		/^[0-9]+(\.[0-9]+)?(KiB|MiB|GiB)$/ {
			v = $0; sub(/[A-Za-z]+$/, "", v); u = substr($0, length(v) + 1)
			printf "%.1f\n", v * (u == "KiB" ? 1 / 1024 : u == "GiB" ? 1024 : 1); ok = 1
		}
		END { exit !ok }')
	[ -n "$out" ] && printf '%s\n' "$out"
}

# stdin 의 MemUsage 줄들 중 최댓값(MiB). 못 읽은 줄은 건너뛰고, 하나도 못 읽으면 실패.
max_mib() {
	local line v max=""
	while IFS= read -r line; do
		v=$(parse_mib "$line") || continue
		max=$(awk -v a="${max:-0}" -v b="$v" 'BEGIN { print (b > a) ? b : a }')
	done
	[ -n "$max" ] && printf '%s\n' "$max"
}

# ab 출력에서 "키: 값" 의 숫자를 읽는다. 그 줄이 없으면 실패.
ab_get() {
	printf '%s\n' "$1" | awk -F: -v k="$2" '$1 == k { gsub(/[^0-9.]/, "", $2); print $2; f = 1 } END { exit !f }'
}

ab_rps() { ab_get "$1" "Requests per second"; }

# 통과 조건: 완료 AB_N 건, 실패 0, Non-2xx 0. Non-2xx 줄은 없으면 0 으로 본다.
# 요약 줄이 없으면(앱이 부하 중에 죽어 ab 가 끊김) 0 건 실패가 아니라 실패다.
ab_ok() {
	local c f n
	c=$(ab_get "$1" "Complete requests") || { echo "ab 요약 줄 없음" >&2; return 1; }
	f=$(ab_get "$1" "Failed requests") || { echo "ab 요약 줄 없음" >&2; return 1; }
	n=$(ab_get "$1" "Non-2xx responses") || n=0
	[ "$c" = "$AB_N" ] && [ "$f" = 0 ] && [ "$n" = 0 ]
}

# 완료/실패/Non-2xx 한 줄 요약. 요약 줄이 없으면 "끊김".
ab_brief() {
	local c
	c=$(ab_get "$1" "Complete requests") || { echo "끊김"; return; }
	echo "$c/$(ab_get "$1" "Failed requests" || echo -)/$(ab_get "$1" "Non-2xx responses" || echo 0)"
}

# "Running OOMKilled" 가 "true false" 여야 한다.
container_ok() { [ "$1" = "true false" ]; }

# 검사값(os/arch)이 PLATFORM 과 같아야 한다. 둘 중 하나라도 비면 실패.
platform_ok() { [ -n "$1" ] && [ "$1" = "$2" ]; }

# OutOfMemoryError 건수가 숫자 0 이어야 한다.
no_oom() { case $1 in '' | *[!0-9]*) return 1 ;; esac; [ "$1" -eq 0 ]; }

startup_seconds() {
	local s
	s=$(printf '%s\n' "$1" | sed -n -E 's/.*Started [A-Za-z0-9_]+ in ([0-9.]+) seconds.*/\1/p' | head -1)
	[ -n "$s" ] && printf '%s\n' "$s"
}

bytes_to_mib() {
	case $1 in '' | *[!0-9]*) return 1 ;; esac
	awk -v b="$1" 'BEGIN { printf "%.1f\n", b / 1048576 }'
}

# 요청서 5절 표: "DB상한 shared_buffers 앱상한 JVM옵션 티어MB"
scenario() {
	case $1 in
		S1) echo "384m 128MB 128m J1 512" ;;
		S2) echo "384m 128MB 128m J2 512" ;;
		S3) echo "256m 64MB 256m J1 512" ;;
		S4) echo "256m 64MB 256m J2 512" ;;
		S5 | A5) echo "512m 256MB 512m J1 1024" ;;
		S6) echo "384m 128MB 180m J1 512" ;;
		S7 | M7) echo "384m 128MB 180m J2 512" ;;
		*) return 1 ;;
	esac
}

# swap 조건(2026-11-25 사용자 결정: 512MB 서버는 swap 1GB 전제). 티어 512 의 앱만 1024 MiB, 그 밖은 0.
# ponytail: 실제 서버의 swap 1GB 는 DB·앱이 나눠 쓴다 — 여기선 앱에만 1g 를 주고 DB 는 swap 없음.
#   DB 의 swap 이 결과를 가르면 두 컨테이너를 한 cgroup 부모 아래 두고 swap 합을 1g 로 묶는다.
# SWAP_MIB_OVERRIDE(2026-12-02 사용자 결정): 남은 VM swap 이 1024 MiB 에 못 미칠 때 티어 512 앱의 허용치를 낮춘다.
# 1~1024 의 양의 정수만(앞 0·부호·소수 거부 — 상한을 넘겨 전제보다 느슨해지지 못한다). 티어 1024 는 무시한다.
# 변수 이름이 SWAP_MIB 가 아닌 것은 measure() 의 지역 변수 SWAP_MIB(실제 허용치)와 겹치지 않게다.
tier_swap_mib() {
	[ "$1" = 512 ] || { echo 0; return 0; }
	[ "${SWAP_MIB_OVERRIDE+x}" ] || { echo 1024; return 0; }
	case $SWAP_MIB_OVERRIDE in [1-9] | [1-9][0-9] | [1-9][0-9][0-9] | [1-9][0-9][0-9][0-9]) ;; *) echo "SWAP_MIB_OVERRIDE 는 1~1024 의 양의 정수: [$SWAP_MIB_OVERRIDE]" >&2; return 1 ;; esac
	[ "$SWAP_MIB_OVERRIDE" -le 1024 ] || { echo "SWAP_MIB_OVERRIDE 는 1024 를 넘길 수 없다: [$SWAP_MIB_OVERRIDE]" >&2; return 1; }
	echo "$SWAP_MIB_OVERRIDE"
}

# mem_flags <상한(<n>m)> <swap MiB>: --memory 와 --memory-swap(= 상한 + swap) 을 늘 함께 낸다.
# 주지 않으면 Docker 는 상한만큼 swap 을 더 허용한다 — 숨은 조건이 되지 않게 늘 명시한다. m 단위만 받는다.
# 부하·보조 컨테이너(ab·wget·htpasswd·사진 생성)는 --memory 가 없어 붙이지 않는다 — Docker 는 --memory 없는 --memory-swap 을 받지 않는다.
mem_flags() {
	local n=${1%m}
	case $n in '' | *[!0-9]*) return 1 ;; esac
	[ "$1" = "${n}m" ] || return 1
	case $2 in '' | *[!0-9]*) return 1 ;; esac
	echo "--memory=$1 --memory-swap=$((n + $2))m"
}

# swap_free_ok <meminfo> <필요 MiB>: SwapFree 를 MiB(내림)로 낸다. 줄 없음·비숫자·필요보다 적음이면 실패(사유는 stderr).
swap_free_ok() {
	local kb
	kb=$(printf '%s\n' "$1" | awk '$1 == "SwapFree:" { print $2; exit }')
	case $kb in '' | *[!0-9]*) echo "SwapFree 를 읽지 못했다: [$kb]" >&2; return 1 ;; esac
	[ "$kb" -ge $(($2 * 1024)) ] || { echo "VM SwapFree $((kb / 1024)) MiB 가 이번 회차 swap $2 MiB 보다 적다" >&2; return 1; }
	echo $((kb / 1024))
}

# J1 = 옵션 없음, J2 = 스레드 스택 축소 + C2 끄기(힙 밖 메모리 절감). EXTRA_JOPTS 는 뒤에 붙인다.
jvm_opts() {
	local o=""
	[ "$1" = J2 ] && o="-Xss512k -XX:TieredStopAtLevel=1"
	echo "${o}${o:+${EXTRA_JOPTS:+ }}${EXTRA_JOPTS:-}"
}

# 잴 jar. 기본은 측정 앱, JAR 로 바꾼다(코어 스택 사전 측정).
app_jar() { echo "${JAR:-$1/bench/build/libs/bench-0.0.1-SNAPSHOT.jar}"; }

# 결과 폴더. LABEL 이 있으면 results/<LABEL>/ 아래(기존 결과를 덮지 않는다). LABEL 은 영숫자·-·_ 만.
out_dir() {
	case ${LABEL:-} in
		'') echo "$1/results/$2-$3" ;;
		*[!A-Za-z0-9_-]*) return 1 ;;
		*) echo "$1/results/$LABEL/$2-$3" ;;
	esac
}

# 대상(TARGET=bench|core)별 "<기동 확인> <부하 목록 칸> <부하 단건 칸>" 경로.
# 코어는 설치 모드도 /api/health 가 200 이라, 운영 모드에만 있는 /api/site 로 떴는지 본다.
# LOAD_PROFILE(코어만, 1-C 끝 측정 스펙 1.2): public-<s|m|l> 이면 목록 칸이 /api/menus, 단건 칸이 /api/pages/measure-<s|m|l>.
target_paths() {
	case ${TARGET:-bench} in
		bench) [ -z "${LOAD_PROFILE:-}" ] || return 1; echo "/api/posts/1 /api/posts?page=3 /api/posts/500" ;;
		core)
			case ${LOAD_PROFILE:-} in
				'') echo "/api/site /api/site /api/health" ;;
				public-[sml]) echo "/api/site /api/menus /api/pages/measure-${LOAD_PROFILE#public-}" ;;
				# Phase 2 끝 측정: 시드(scripts/measure-board-seed.sql)의 공개 게시판. q=게시(퍼센트 인코딩), 글 1000 은 비밀·공지 아님
				board) echo "/api/site /api/boards/measure-board/posts /api/boards/measure-board/posts/00000000-0000-4000-8000-000000001000" ;;
				board-q) echo "/api/site /api/boards/measure-board/posts?q=%EA%B2%8C%EC%8B%9C /api/search?q=a" ;;
				search-wide) echo "/api/site /api/search?q=a%20b%20c%20d%20e%20f%20g%20h%20i%20j /api/search?q=2026-1" ;;
				# Phase 3 끝 측정: 시드(scripts/measure-shop-seed.sql)의 공개 상품. 상품 1000 은 숨김 아님, 검색은 search-wide 와 같은 두 꼴
				shop) echo "/api/site /api/shop/products /api/shop/products/measure-p-1000" ;;
				shop-q) echo "/api/site /api/shop/products?q=a%20b%20c%20d%20e%20f%20g%20h%20i%20j /api/shop/products?q=2026-1" ;;
				*) return 1 ;;
			esac ;;
		*) return 1 ;;
	esac
}

# size_gt <실제 바이트> <하한>: 부하 앞 점검(스펙 2절). 둘 다 숫자여야 하고, 실제가 하한보다 커야 한다.
size_gt() {
	case $1 in '' | *[!0-9]*) return 1 ;; esac
	case $2 in '' | *[!0-9]*) return 1 ;; esac
	[ "$1" -gt "$2" ]
}

# seed_floors <시드 출력> <프로필>: 부하 앞 점검의 하한 "<목록 하한> <단건 하한>". 목록 = 메뉴 제목 바이트 합(menus 줄 넷째 칸),
# 단건 = measure-<크기> 줄 본문 바이트(셋째 칸)의 90%(내림). 줄이 없거나 숫자가 아니면 실패. 정확한 JSON 바이트 식은 쓰지 않는다(스펙 결정 13).
seed_floors() {
	local mt want
	mt=$(printf '%s\n' "$1" | awk -F'|' '$1 == "menus" { print $4; exit }')
	want=$(printf '%s\n' "$1" | awk -F'|' -v s="measure-${2#public-}" '$1 == s { print ($3 ~ /^[0-9]+$/) ? int($3 * 9 / 10) : ""; exit }')
	case $mt in '' | *[!0-9]*) return 1 ;; esac
	case $want in '' | *[!0-9]*) return 1 ;; esac
	echo "$mt $want"
}

# board_floors <시드 출력> <프로필>: 게시판·쇼핑몰 프로필의 부하 앞 점검 하한 "<목록 하한> <단건 하한>". 시드의 board(쇼핑몰은 shop) 줄
# 여덟째 칸(쪽 하한)과 아홉째 칸(보기·상세 하한) — board·shop 의 단건 칸(글 보기·상품 상세)만 그 하한이고 다른 칸(목록·검색 쪽)은 쪽 하한이다.
# 줄이 없거나 숫자가 아니면 실패.
board_floors() {
	local pg view key=board
	case $2 in shop | shop-q) key=shop ;; esac
	read -r pg view <<<"$(printf '%s\n' "$1" | awk -F'|' -v k="$key" '$1 == k { print $8, $9; exit }')"
	case $pg in '' | *[!0-9]*) return 1 ;; esac
	case $view in '' | *[!0-9]*) return 1 ;; esac
	case $2 in
		board | shop) echo "$pg $view" ;;
		board-q | search-wide | shop-q) echo "$pg $pg" ;;
		*) return 1 ;;
	esac
}

# 사이트 유형. 커머스는 Launcher 가 컨텍스트를 띄우기 전에 읽은 site.type 이 shop 일 때만 등록된다 — 쇼핑몰 프로필만 shop
site_type() { case ${LOAD_PROFILE:-} in shop | shop-q) echo shop ;; *) echo cms ;; esac; }

# core_config <DB 호스트> <seal.key> <installed.at>: 코어를 운영 모드로 띄울 설정 파일.
# 계정 m/m 은 일회용 측정 DB 용이다. 파일은 results/ 밖 임시 폴더에 두고 끝나면 지운다.
core_config() {
	printf '%s\n' "db.url=jdbc:postgresql://$1:5432/m" db.user=m db.password=m site.url=http://measure.ondolith.test \
		cookies.secure=false "seal.key=$2" upload.dir=/tmp/uploads backup.dir=/tmp/backups "installed.at=$3"
}

# 7절 판정: <유휴 상태> <부하 후 상태> <OOM 건수> <ab 목록> <ab 단건>. 하나라도 깨지면 FAIL.
judge() {
	local r=""
	container_ok "$1" || r="$r, 유휴 때 컨테이너 이상($1)"
	container_ok "$2" || r="$r, 부하 뒤 컨테이너 이상($2)"
	no_oom "$3" || r="$r, OutOfMemoryError($3건)"
	ab_ok "$4" 2>/dev/null || r="$r, ab 목록 실패"
	ab_ok "$5" 2>/dev/null || r="$r, ab 단건 실패"
	if [ -z "$r" ]; then echo PASS; else echo "FAIL:${r#,}"; return 1; fi
}

# --- M7: 코어 jar 사진 측정(1-C3 스펙 11절). 자원은 S7, 대상은 코어만
m7_target_ok() { [ "${TARGET:-bench}" = core ]; }

# 11.2 표의 순서 = 보내는 순서. 필수 넷은 201·긴 변 1920 이어야 한다
# prog(점진식)은 최종 검토 I-1 — 계수 버퍼를 필요량에 더해 180m 에서 422 일 수 있다. 필수가 아니다
PHOTOS="main icc p8m p5m big w43j w11j w43p w11p w11p16 prog"
PHOTO_MUST="main icc p8m p5m"

# 11.2 표: <이름> → "형식 폭 높이"
photo_spec() {
	case $1 in
		main | icc | prog) echo "jpeg 4000 3000" ;;
		p8m) echo "jpeg 3264 2448" ;;
		p5m) echo "jpeg 2560 1920" ;;
		big) echo "jpeg 6000 4000" ;;
		w43j) echo "jpeg 3839 2879" ;;
		w11j) echo "jpeg 3839 3839" ;;
		w43p) echo "png 3839 2879" ;;
		w11p | w11p16) echo "png 3839 3839" ;;
		*) return 1 ;;
	esac
}

# photo_inputs_ok <photos.txt 내용>: 줄 "이름 형식 폭 높이 바이트" 가 11.2 표와 순서까지 같고, 장마다 0 < 바이트 ≤ 10 MiB.
# 넘으면 413 이라 처리 경로를 재지 못한다 — 호출자가 하네스 실패로 본다.
photo_inputs_ok() {
	local n f w h b want names=""
	while read -r n f w h b; do
		names="${names:+$names }$n"
		want=$(photo_spec "$n") || { echo "모르는 사진: $n" >&2; return 1; }
		[ "$f $w $h" = "$want" ] || { echo "$n 꼴 [$f $w $h] ≠ [$want]" >&2; return 1; }
		case $b in '' | *[!0-9]*) echo "$n 바이트가 숫자가 아님: [$b]" >&2; return 1 ;; esac
		{ [ "$b" -gt 0 ] && [ "$b" -le 10485760 ]; } || { echo "$n 바이트 $b 가 1..10485760 밖" >&2; return 1; }
	done <<<"$1"
	[ "$names" = "$PHOTOS" ] || { echo "사진 목록 [$names] ≠ [$PHOTOS]" >&2; return 1; }
}

# "폭x높이" 가 양의 숫자 둘이고 긴 변이 1920 이면 참
long_1920() {
	local w=${1%%x*} h=${1#*x}
	case $1 in *x*) ;; *) return 1 ;; esac
	case "$w,$h" in *[!0-9,]* | ,* | *,) return 1 ;; esac
	[ "$w" -le 1920 ] && [ "$h" -le 1920 ] && { [ "$w" -eq 1920 ] || [ "$h" -eq 1920 ]; }
}

# 11.3 판정: photo_judge <사진 뒤 상태> <OOM 건수> <health 상태> <이름=상태:폭x높이 …> → PASS 또는 FAIL:<사유>(return 1).
# 필수 사진의 422 만 「7.2 질문」이다. 그 밖의 값(빈 상태·500·긴 변 1920 아닌 201)은 결함이라 7.2 로 묻지 않는다.
photo_judge() {
	local r="" seen="" i n v st wh p
	case $1 in "true false") ;; *" true") r="$r, OOMKilled($1)" ;; *) r="$r, 죽음($1)" ;; esac
	case $2 in '' | *[!0-9]*) r="$r, OutOfMemoryError 건수 비숫자($2)" ;; *) [ "$2" -eq 0 ] || r="$r, OutOfMemoryError($2건)" ;; esac
	[ "$3" = 200 ] || r="$r, health ${3:-빈 값}"
	shift 3
	for i in "$@"; do
		case $i in *=*) ;; *) r="$r, 사진 인자 꼴 이상($i)"; continue ;; esac
		n=${i%%=*} v=${i#*=}
		case " $PHOTOS " in *" $n "*) ;; *) r="$r, 모르는 사진($n)"; continue ;; esac
		case " $seen " in *" $n "*) r="$r, 같은 이름 둘($n)"; continue ;; esac
		seen="$seen $n"
		st=${v%%:*} wh=""
		case $v in *:*) wh=${v#*:} ;; esac
		if [ "$st" = 201 ]; then
			long_1920 "$wh" || r="$r, $n 결과 $wh — 긴 변 1920 아님"
		elif [ "$st" = 422 ]; then
			case " $PHOTO_MUST " in *" $n "*) r="$r, $n 이 422 — 7.2 질문" ;; esac
		else
			r="$r, $n 이 ${st:-빈 상태}"
		fi
	done
	for p in $PHOTOS; do
		case " $seen " in *" $p "*) ;; *) r="$r, 사진이 모자람($p)" ;; esac
	done
	if [ -z "$r" ]; then echo PASS; else echo "FAIL:${r#,}"; return 1; fi
}

# --- A5: 코어 jar 첨부 Tika 첫 사용·썸네일(Phase 2 끝 측정). 자원은 S5, 대상은 코어만
# 기대 상태: 데우기(첨부를 끈 게시판 409 — Tika 를 만드는 AttachmentTypes 에 닿기 전에 끝난다), 첨부 txt·pdf·jpg 두 바퀴 201, 사진 201
ATTACH_WANT="warm=409 txt1=201 pdf1=201 jpg1=201 txt2=201 pdf2=201 jpg2=201 photo=201"
attach_ok() { [ "$1" = "$ATTACH_WANT" ] || { echo "첨부·사진 상태 [$1] ≠ [$ATTACH_WANT]" >&2; return 1; }; }

# perf_mib <jcmd PerfCounter.print 출력>: "<힙 세대 used 합 MiB> <메타스페이스 used MiB> <적재 클래스 수>". 셋 중 하나라도 없거나 숫자가 아니면 실패.
perf_mib() {
	printf '%s\n' "$1" | awk -F= '
		$2 !~ /^[0-9]+$/ { next }
		$1 ~ /^sun\.gc\.generation\.[0-9]+\.space\.[0-9]+\.used$/ { h += $2; nh++ }
		$1 == "sun.gc.metaspace.used" { m = $2 }
		$1 == "java.cls.loadedClasses" { c = $2 }
		END { if (!nh || m == "" || c == "") exit 1; printf "%.1f %.1f %d\n", h / 1048576, m / 1048576, c }'
}

# 공개 저장소에 남는 로그에서 Spring Security 가 찍는 생성 비밀번호를 지운다.
redact() { sed -E 's/(Using generated security passwor[d]: ).*/\1[제거됨]/'; }

# ---------------------------------------------------------------- 실행부 (Docker 필요)

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
NET=bench-net DB=bench-db APP=bench-app CLIENT=bench-client
# 측정 이미지는 태그@인덱스(멀티 아키텍처 목록) 다이제스트로 고정한다. 판은 --platform 이 목록에서 고른다.
# 확인·갱신: docker buildx imagetools inspect <태그> 의 첫 Digest 줄(docs/measure-lightsail.md)
DB_IMAGE=postgres:18-alpine@sha256:0115267ab5a509022df9319c77be365cef335adb71556c75f60f5360ee247e71
JRE_IMAGE=eclipse-temurin:25-jre@sha256:4ed132f6832e9804b123e89a849a7b4502756ae64a4ee08ebab939d9d5d0a9fa
HTTPD=httpd:2.4-alpine@sha256:32bd0639bcc4917ef1fd9363a1d9dd2dd9c498565118b062a10d51e43a5c3a24  # ab·wget 용
JDK_IMAGE=eclipse-temurin:25-jdk@sha256:ce2ef9d2d67a68de5e196d4de9d743327c44a10b57fe02ec39f572c652cacfd3  # M7 입력 사진 생성

hf() { echo "하네스 실패: $*" >&2; exit 2; }
# -v: postgres 이미지의 익명 볼륨(VOLUME /var/lib/postgresql)까지 지운다(스펙 2.1절)
cleanup() {
	docker rm -fv "$APP" "$DB" "$CLIENT" >/dev/null 2>&1; docker network rm "$NET" >/dev/null 2>&1
	[ -n "${CORE_DIR:-}" ] && rm -rf "$CORE_DIR"
	return 0
}
log() { echo "$*" | tee -a "$OUT/run.log"; }
# Docker 서버와 네 이미지가 모두 PLATFORM 이어야 한다. 에뮬레이션으로 잰 값은 남기지 않는다.
# 서버 검사가 pull 보다 먼저다(다른 판을 받아 로컬 이미지를 덮지 않게).
check_platform() {
	local i
	platform_ok "$(docker version -f '{{.Server.Os}}/{{.Server.Arch}}' 2>/dev/null)" "$PLATFORM" \
		|| hf "PLATFORM($PLATFORM)이 Docker 서버와 다르다 — 에뮬레이션 값은 남기지 않는다"
	for i in "$DB_IMAGE" "$JRE_IMAGE" "$HTTPD" "$JDK_IMAGE"; do
		docker pull -q --platform "$PLATFORM" "$i" >/dev/null || hf "$i 를 받지 못했다"
		platform_ok "$(docker image inspect -f '{{.Os}}/{{.Architecture}}' "$i" 2>/dev/null)" "$PLATFORM" \
			|| hf "$i 가 $PLATFORM 이 아니다"
	done
}
# 앱 swap 의 기동 때부터의 최고(커널 기록, MiB). swap 을 못 쓰는 S5·A5 는 0 이다
swap_peak() { bytes_to_mib "$(docker exec "$APP" cat /sys/fs/cgroup/memory.swap.peak 2>&1)" || echo "읽지 못함"; }
state() { docker inspect -f '{{.State.Running}} {{.State.OOMKilled}}' "$1" 2>/dev/null; }

# wait_for <초> <명령...>: 1초 간격으로 성공할 때까지.
wait_for() { local n=$1 i=0; shift; while [ "$i" -lt "$n" ]; do "$@" >/dev/null 2>&1 && return 0; i=$((i + 1)); sleep 1; done; return 1; }

# core_app: 코어 앱 컨테이너를 띄운다. measure 의 지역 변수(APP_MF·JOPTS·jar)를 쓴다(bash 의 local 은 동적 범위). 쇼핑몰 프로필은 두 번 부른다
# 부하는 한 IP 라 목록 IP 한도(4-B, 기본 120/분)를 크게 준다 — 안 주면 429 로 FAIL 한다
core_app() {
	# shellcheck disable=SC2086
	docker run -d --platform "$PLATFORM" --name "$APP" --network "$NET" --cpus=1 $APP_MF \
		-v "$jar":/app.jar:ro -v "$CORE_DIR":/conf:ro \
		"$JRE_IMAGE" java $JOPTS -jar /app.jar --config=/conf/ondolith-j.properties \
		--ondolithj.rate-limit.public-read-ip=1000000 >/dev/null
}

# boot_ok: 기동 확인 경로(measure 의 BOOT_PATH)가 200 일 때까지 90초.
# ponytail: 앱이 일찍 죽어도 90초까지 기다린다. 길어지면 루프 안에서 state 를 본다.
boot_ok() {
	docker run --rm --platform "$PLATFORM" --network "$NET" -e P="$BOOT_PATH" "$HTTPD" sh -c \
		'i=0; while [ $i -lt 90 ]; do wget -q -T 2 -O /dev/null "http://bench-app:8080$P" 2>/dev/null && exit 0; i=$((i+1)); sleep 1; done; exit 1'
}

# preflight <경로> <하한>: 부하 앞 점검(스펙 2절). 한 번 받아 200 과 응답 바이트(하한 초과)를 본다 — 시드 오류가 제품 FAIL 로 읽히지 않게 hf 로 멈춘다.
# 정확한 JSON 바이트 식은 쓰지 않는다(Jackson 이스케이프는 확인 안 된 가정). 실제 바이트는 기록만 한다.
preflight() {
	local n
	n=$(docker run --rm --platform "$PLATFORM" --network "$NET" -e U="http://$APP:8080$1" "$HTTPD" sh -c 'wget -q -O /tmp/b "$U" && wc -c </tmp/b') \
		|| hf "부하 앞 점검: $1 이 200 이 아니다"
	n=${n//[[:space:]]/}
	size_gt "$n" "$2" || hf "부하 앞 점검: $1 응답 ${n:-없음}바이트 (하한 ${2:-없음} 초과여야 한다)"
	log "점검 $1: ${n}바이트 (하한 $2 초과)"
}

# run_ab <이름> <URL>: ab 를 돌리며 앱·DB 메모리 표본을 뜬다.
run_ab() {
	docker run --rm --platform "$PLATFORM" --network "$NET" "$HTTPD" ab -n "$AB_N" -c 20 "$2" >"$OUT/ab-$1.txt" 2>&1 &
	local pid=$!
	: >"$OUT/samples-$1.txt"
	while kill -0 "$pid" 2>/dev/null; do
		docker stats --no-stream --format '{{.Name}} {{.MemUsage}}' "$APP" "$DB" >>"$OUT/samples-$1.txt" 2>/dev/null || sleep 1
	done
	wait "$pid"
}

# peak_of <컨테이너> <표본 파일>...: 표본 중 최댓값(MiB), 없으면 "재지 못함"
peak_of() { local n=$1; shift; cat "$@" | grep "^$n " | sed "s/^$n //" | max_mib || echo "재지 못함"; }

# --- M7 실행부. 보내는 쪽은 장수 컨테이너 bench-client(httpd 이미지의 busybox wget·ab). 쿠키·토큰은 -e 로 넘기고 결과 폴더에 쓰지 않는다.
# wget -S 의 응답 머리(stderr)에서 마지막 상태 코드. 연결 실패면 빈 값
WGET_STATUS='sed -n "s/^  HTTP\/[0-9.]* \([0-9]*\).*/\1/p" | tail -n 1'

# client_token [SESSION]: GET /api/health 가 심는 XSRF-TOKEN 값(없으면 빈 값)
client_token() {
	docker exec -e S="$1" "$CLIENT" sh -c 'if [ -n "$S" ]; then c="Cookie: SESSION=$S"; else c="X-None: x"; fi
		wget -S -T 10 -O /dev/null --header "$c" http://bench-app:8080/api/health 2>&1 \
			| sed -n "s/^  Set-Cookie: XSRF-TOKEN=\([^;]*\).*/\1/p" | grep . | tail -n 1'
}

# client_login <XSRF>: "<상태> <SESSION 값>"
client_login() {
	docker exec -e X="$1" -e P="$WGET_STATUS" "$CLIENT" sh -c 'h=$(wget -S -T 30 -O /dev/null \
		--header "Content-Type: application/json" --header "Cookie: XSRF-TOKEN=$X" --header "X-XSRF-TOKEN: $X" \
		--post-data "{\"email\":\"measure@ondolith.test\",\"password\":\"measure-only-0000\"}" \
		http://bench-app:8080/api/auth/login 2>&1)
		echo "$(echo "$h" | eval "$P") $(echo "$h" | sed -n "s/^  Set-Cookie: SESSION=\([^;]*\).*/\1/p" | grep . | tail -n 1)"'
}

client_health() { docker exec -e P="$WGET_STATUS" "$CLIENT" sh -c 'wget -S -T 10 -O /dev/null http://bench-app:8080/api/health 2>&1 | eval "$P"'; }

# photo_one <이름> <SESSION> <XSRF>: 한 장을 보내며 앱·DB 표본을 뜨고 "이름 상태 폭 높이 초" 를 낸다.
# 상태가 없으면(연결 실패) "-". 크기는 201 일 때 media 행에서 읽고, 못 읽거나 201 이 아니면 "-".
# 보내기는 wget 이 아니라 ab 다 — busybox wget 의 --post-file 은 첫 NUL 바이트에서 본문을 자른다(탐침: 5바이트 → Content-Length 2).
# ab -v 4 는 응답 상태 줄·머리·본문을 낸다(「Response code =」 줄은 2xx 일 때만이라 상태 줄에서 읽는다). 초는 /proc/uptime(busybox date 에 %N 이 없다).
photo_one() {
	local fmt st sec id wh="" w h pid tmp="$CORE_DIR/send.txt"
	read -r fmt _ <<<"$(photo_spec "$1")"
	docker exec -e F="/photos/$1.${fmt/jpeg/jpg}" -e T="image/$fmt" -e S="$2" -e X="$3" "$CLIENT" sh -c '
		read a _ </proc/uptime
		ab -n 1 -c 1 -s 120 -v 4 -p "$F" -T "$T" -H "Cookie: SESSION=$S; XSRF-TOKEN=$X" -H "X-XSRF-TOKEN: $X" \
			http://bench-app:8080/api/admin/pages/media >/tmp/out 2>&1
		read b _ </proc/uptime
		st=$(sed -n "s/^HTTP\/1\.[01] \([0-9][0-9][0-9]\).*/\1/p" /tmp/out | head -n 1)
		id=$(sed -n "s/.*\"id\":\"\([0-9a-f-]\{36\}\)\".*/\1/p" /tmp/out | head -n 1)
		rm -f /tmp/out
		echo "${st:--} $(awk -v a="$a" -v b="$b" "BEGIN { printf \"%.2f\", b - a }") $id"' \
		>"$tmp" 2>/dev/null &
	pid=$!
	while kill -0 "$pid" 2>/dev/null; do
		docker stats --no-stream --format '{{.Name}} {{.MemUsage}}' "$APP" "$DB" >>"$OUT/samples-photos.txt" 2>/dev/null || sleep 1
	done
	wait "$pid"
	read -r st sec id <"$tmp"
	case $st:$id in
		201:????????-????-????-????-????????????)
			wh=$(docker exec "$DB" psql -h 127.0.0.1 -U m -d m -At -c "SELECT width || ' ' || height FROM media WHERE id = '$id'" 2>/dev/null) ;;
	esac
	read -r w h <<<"$wh"
	echo "$1 ${st:--} ${w:--} ${h:--} ${sec:--}"
}

# photo_run <회차> <기동s> <유휴 상태> <앱유휴> <DB유휴>: M7 의 7·8단계(스펙 11.1 의 2~5). summary.txt 를 쓰고 PASS 가 아니면 1.
# admin_client <보낼 파일 폴더>: 관리자 한 명을 넣고 보내는 쪽 bench-client(폴더를 /photos 로)를 띄워 로그인한다. 부르는 쪽의 sess·x 를
# 채운다(bash 의 local 은 동적 범위). 인증을 마친 계정이다 — 인증 필수 기본값(켬)에서 미인증 계정은 로그인부터 403 이다(1-E3).
# 비밀번호는 누가 봐도 가짜인 상수, DB 는 일회용
admin_client() {
	local hash st
	hash=$(docker run --rm --platform "$PLATFORM" "$HTTPD" htpasswd -nbBC 10 x measure-only-0000) || hf "BCrypt 해시"
	hash=${hash#x:}
	case $hash in '$2y$10$'*) ;; *) hf "BCrypt 해시 꼴이 다르다" ;; esac
	docker exec "$DB" psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q \
		-c "INSERT INTO users (email, password_hash, email_verified_at) VALUES ('measure@ondolith.test', '$hash', now())" \
		-c "INSERT INTO user_roles (user_id, role_id) SELECT u.id, r.id FROM users u, roles r WHERE u.email = 'measure@ondolith.test' AND r.key = 'admin'" \
		|| hf "관리자 넣기"
	docker run -d --platform "$PLATFORM" --name "$CLIENT" --network "$NET" -v "$1":/photos:ro "$HTTPD" sleep 3600 >/dev/null \
		|| hf "보내는 쪽 컨테이너 시작"
	# 로그인: 토큰 → 로그인(204 + SESSION) → 로그인하면 토큰이 바뀌므로 한 번 더
	x=$(client_token "")
	[ -n "$x" ] || hf "XSRF-TOKEN 을 받지 못했다"
	read -r st sess <<<"$(client_login "$x")"
	{ [ "$st" = 204 ] && [ -n "$sess" ]; } || hf "로그인 실패(상태 ${st:-없음})"
	x=$(client_token "$sess")
	[ -n "$x" ] || hf "로그인 뒤 XSRF-TOKEN 을 받지 못했다"
}

photo_run() {
	local free x st sess n r w h args="" after oom health cg_raw cg peak verdict diag=아니오
	admin_client "$CORE_DIR/photos"
	# 남은 디스크가 min-free(1 GiB) 밑이면 사진이 모두 503 이다 — 7.2 가 아니라 환경 결함이라 여기서 멈춘다
	free=$(docker exec "$APP" df -Pk /tmp 2>/dev/null | awk 'NR == 2 { print $4 }')
	case $free in '' | *[!0-9]*) hf "앱 컨테이너 /tmp 여유를 읽지 못했다" ;; esac
	[ "$free" -ge 1048576 ] || hf "앱 컨테이너 /tmp 여유 ${free}KiB 가 1 GiB 미만 — 사진이 503 이 된다"
	log "앱 /tmp 여유 $((free / 1024)) MiB, 로그인 204"

	: >"$OUT/samples-photos.txt"
	# 진단: w11j 는 필요량이 늘 최대 힙의 4/5 를 넘어 System.gc() 를 부른다 — 그 Full GC 로 유휴 힙을 읽는다(스펙 11.5)
	if [ "${M7_DIAG:-}" = 1 ]; then
		diag=예
		photo_one w11j "$sess" "$x" | tee "$OUT/gc-probe.txt" | tee -a "$OUT/run.log"
	fi
	: >"$OUT/photos-result.txt"
	for n in $PHOTOS; do
		r=$(photo_one "$n" "$sess" "$x")
		echo "$r" >>"$OUT/photos-result.txt"
		log "사진 $r"
		read -r _ st w h _ <<<"$r"
		if [ "$w" = - ] || [ "$h" = - ]; then r=-; else r="${w}x$h"; fi
		args="$args $n=${st#-}:$r"
	done

	# 뒤: 생사, OOM, health, cgroup 최고(커널 기록)
	after=$(state "$APP")
	oom=$(docker logs "$APP" 2>&1 | grep -c OutOfMemoryError); oom=${oom:-0}
	health=$(client_health)
	cg_raw=$(docker exec "$APP" cat /sys/fs/cgroup/memory.peak 2>&1)
	cg=$(bytes_to_mib "$cg_raw") || cg="읽지 못함"
	peak=$(peak_of "$APP" "$OUT/samples-photos.txt")
	log "사진 뒤 상태: $after | OOM ${oom}건 | health ${health:-없음} | cgroup 최고 [$cg]"
	docker logs "$APP" 2>&1 | redact | tail -n 40 >"$OUT/app-log-tail.txt"
	docker logs "$APP" 2>&1 | grep -E 'JPEG 리더:|사진 거부' | redact >"$OUT/photo-log.txt"
	[ "$diag" = 예 ] && docker logs "$APP" 2>&1 | grep 'Pause Full' >"$OUT/gc-full.txt"

	# shellcheck disable=SC2086
	verdict=$(photo_judge "$after" "$oom" "$health" $args)
	# 유휴 값을 숫자로 못 읽거나 유휴 때 이상이면 통과로 두지 않는다(7절 6번 항목)
	if [ "$4" = "재지 못함" ] || [ "$5" = "재지 못함" ] || ! container_ok "$3"; then
		case $verdict in PASS) verdict="FAIL: 유휴 이상($3) 또는 유휴 메모리 재지 못함" ;; *) verdict="$verdict, 유휴 이상($3) 또는 유휴 메모리 재지 못함" ;; esac
	fi
	{
		echo "시나리오=M7 회차=$1 판정=$verdict 진단=$diag"
		echo "기동(s)=$2 앱유휴(MiB)=$4 DB유휴(MiB)=$5"
		echo "앱cgroup최고(MiB)=$cg 사진중앱최고표본(MiB)=$peak"
		echo "사진=${args# }"
		echo "swap허용(MiB)=$SWAP_MIB VMSwapFree시작(MiB)=$VM_SWAP_FREE"
	} | tee "$OUT/summary.txt"
	case $verdict in PASS) return 0 ;; *) return 1 ;; esac
}

# --- A5 실행부(Phase 2 끝 측정). 첨부 받을 글은 관리자가 쓴 글 …0a1(올리기는 글쓴이만), 게시판은 시드의 measure-board
ATTACH_URL=http://bench-app:8080/api/boards/measure-board/posts/00000000-0000-4000-8000-0000000000a1/attachments

# attach_one <파일> <선언 MIME> <SESSION> <XSRF>: 첨부 하나를 보내고 "<상태> <초>" 를 낸다. photo_one 과 같은 ab -v 4·/proc/uptime 이다
attach_one() {
	docker exec -e F="$1" -e T="$2" -e S="$3" -e X="$4" -e U="$ATTACH_URL" "$CLIENT" sh -c '
		read a _ </proc/uptime
		ab -n 1 -c 1 -s 120 -v 4 -p "/photos/$F" -T "$T" -H "X-File-Name: $F" -H "Cookie: SESSION=$S; XSRF-TOKEN=$X" \
			-H "X-XSRF-TOKEN: $X" "$U" >/tmp/out 2>&1
		read b _ </proc/uptime
		st=$(sed -n "s/^HTTP\/1\.[01] \([0-9][0-9][0-9]\).*/\1/p" /tmp/out | head -n 1)
		rm -f /tmp/out
		echo "${st:--} $(awk -v a="$a" -v b="$b" "BEGIN { printf \"%.2f\", b - a }")"' 2>/dev/null || echo "- -"
}

# jvm_snap <이름>: Full GC(jcmd GC.run) 뒤 앱 cgroup memory.current·docker stats·힙(세대 used 합)·메타스페이스·적재 클래스를 run.log 에 한 줄로.
# memory.peak 이 아니라 memory.current 다 — peak 은 기동 때 값까지 담아 앞뒤 차이를 가린다. jcmd 는 JDK 이미지에서 앱의 PID 이름공간으로 붙는다
jvm_snap() {
	local jc cur st h m c
	jc="docker run --rm --platform $PLATFORM --pid=container:$APP $JDK_IMAGE jcmd 1"
	$jc GC.run >/dev/null 2>&1 || log "jcmd GC.run 실패"
	cur=$(bytes_to_mib "$(docker exec "$APP" cat /sys/fs/cgroup/memory.current 2>&1)") || cur="읽지못함"
	st=$(parse_mib "$(docker stats --no-stream --format '{{.MemUsage}}' "$APP" 2>&1)") || st="읽지못함"
	read -r h m c <<<"$(perf_mib "$($jc PerfCounter.print 2>&1)" || echo 읽지못함 읽지못함 읽지못함)"
	log "스냅 $1: cgroup현재(MiB)=$cur stats(MiB)=$st 힙used(MiB)=$h 메타used(MiB)=$m 클래스=$c"
}

# attach_run <회차> <기동s> <유휴 상태> <앱유휴> <DB유휴>: A5 의 본 단계. 첨부 Tika 첫 사용(앞뒤 스냅·파일마다 지연) → 사진 한 장 → 갤러리 목록·썸네일 ab.
# summary.txt 는 finish 그대로(목록 칸 = 갤러리 목록, 단건 칸 = 썸네일). PASS 가 아니면 1
attach_run() {
	local f x sess sts r e t n id after oom cg_raw cg ab_list ab_one app_peak db_peak verdict
	local psql="docker exec $DB psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q"
	# 보낼 첨부(가짜, 몇 KB): Tika 는 이름 없이 앞 바이트로 판별한다 — jpg 는 JFIF 머리만, pdf 는 빈 문서
	f=$CORE_DIR/photos
	for n in $(seq 1 200); do echo "측정용 첨부 텍스트 줄 $n"; done >"$f/a.txt"
	printf '%%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%%%EOF\n' >"$f/a.pdf"
	printf '\377\330\377\340\000\020JFIF\000\001\001\000\000\001\000\001\000\000\377\331' >"$f/a.jpg"
	admin_client "$f"
	$psql -c "INSERT INTO posts (id, board_id, author_id, title, body, body_html) SELECT '00000000-0000-4000-8000-0000000000a1', b.id, u.id, '측정 첨부 글', '첨부', '<p>첨부</p>' FROM boards b, users u WHERE b.slug = 'measure-board' AND u.email = 'measure@ondolith.test'" \
		|| hf "첨부 글 넣기"
	log "로그인 204, 첨부 파일 바이트: txt $(wc -c <"$f/a.txt" | tr -d ' ') pdf $(wc -c <"$f/a.pdf" | tr -d ' ') jpg $(wc -c <"$f/a.jpg" | tr -d ' ')"
	# 데우기: 첨부를 끈 게시판(시드 기본)이라 409 — 컨트롤러·보안·질의 경로만 데우고 AttachmentTypes(Tika)에는 닿지 않는다
	r=$(attach_one a.txt text/plain "$sess" "$x"); sts="warm=${r%% *}"; log "첨부 warm(첨부 끔) $r"
	$psql -c "UPDATE boards SET allow_attachments = true WHERE slug = 'measure-board'" || hf "첨부 켜기"
	# jcmd 의 첫 접속은 Attach Listener 스레드를 만든다 — 기준값 앞에 한 번 버린다
	docker run --rm --platform "$PLATFORM" --pid=container:"$APP" "$JDK_IMAGE" jcmd 1 VM.version >/dev/null 2>&1 || hf "jcmd 로 앱에 붙지 못했다"
	jvm_snap "첨부 앞"
	for n in 1 2; do
		for e in txt pdf jpg; do
			case $e in txt) t=text/plain ;; pdf) t=application/pdf ;; jpg) t=image/jpeg ;; esac
			r=$(attach_one "a.$e" "$t" "$sess" "$x"); sts="$sts $e$n=${r%% *}"; log "첨부 $e$n $r"
			[ "$e$n" = txt1 ] && jvm_snap "첫 첨부 뒤"
		done
	done
	jvm_snap "첨부 두 바퀴 뒤"

	# 썸네일·갤러리: M7 입력 p5m 한 장을 관리자 올리기로(photo_one) → 그 사진을 모든 글의 표지로, 게시판을 갤러리로
	: >"$OUT/samples-photos.txt"
	r=$(photo_one p5m "$sess" "$x"); log "사진 $r"; read -r _ e _ <<<"$r"; sts="$sts photo=$e"
	id=$($psql -At -c "SELECT id FROM media ORDER BY created_at DESC LIMIT 1")
	$psql -c "UPDATE boards SET list_style = 'gallery' WHERE slug = 'measure-board'" \
		-c "UPDATE posts SET cover_media_id = '$id' WHERE board_id = (SELECT id FROM boards WHERE slug = 'measure-board')" || hf "표지 넣기"
	# 썸네일 응답 머리(Cache-Control 확인용). 익명 요청에 심기는 일회용 XSRF 쿠키 줄은 남기지 않는다
	docker exec -e U="http://bench-app:8080/api/media/$id/thumb" "$CLIENT" sh -c 'wget -S -O /dev/null "$U" 2>&1' | grep -v 'Set-Cookie' >"$OUT/thumb-headers.txt"
	run_ab list "http://$APP:8080/api/boards/measure-board/posts"
	run_ab one "http://$APP:8080/api/media/$id/thumb"
	ab_list=$(cat "$OUT/ab-list.txt"); ab_one=$(cat "$OUT/ab-one.txt")
	app_peak=$(peak_of "$APP" "$OUT"/samples-list.txt "$OUT"/samples-one.txt)
	db_peak=$(peak_of "$DB" "$OUT"/samples-list.txt "$OUT"/samples-one.txt)

	after=$(state "$APP")
	oom=$(docker logs "$APP" 2>&1 | grep -c OutOfMemoryError); oom=${oom:-0}
	cg_raw=$(docker exec "$APP" cat /sys/fs/cgroup/memory.peak 2>&1)
	cg=$(bytes_to_mib "$cg_raw") || cg="읽지 못함"
	SWAP_PEAK=$(swap_peak)
	log "부하 뒤 상태: $after | OOM ${oom}건 | cgroup 최고 [$cg] | 상태 $sts"
	docker logs "$APP" 2>&1 | redact | tail -n 40 >"$OUT/app-log-tail.txt"

	verdict=$(judge "$3" "$after" "$oom" "$ab_list" "$ab_one")
	r=$(attach_ok "$sts" 2>&1) || case $verdict in PASS) verdict="FAIL: $r" ;; *) verdict="$verdict, $r" ;; esac
	if [ "$4" = "재지 못함" ] || [ "$5" = "재지 못함" ]; then
		case $verdict in PASS) verdict="FAIL: 유휴 메모리 재지 못함" ;; *) verdict="$verdict, 유휴 메모리 재지 못함" ;; esac
	fi
	finish A5 "$1" "$verdict" "$2" "$4" "$5" 1024 "$app_peak" "$cg" "$db_peak" \
		"$(ab_rps "$ab_list" || echo -) / $(ab_rps "$ab_one" || echo -)" \
		"목록 $(ab_brief "$ab_list") 단건 $(ab_brief "$ab_one")"
}

measure() {
	local id=$1 run=${2:-1} cfg DB_MEM SB APP_MEM J TIER JOPTS jar paths BOOT_PATH LOAD_LIST LOAD_ONE
	local SWAP_MIB SWAP_NOTE DB_MF APP_MF VM_SWAP_FREE meminfo SWAP_PEAK PUBLIC_SEED BOARD_SEED SHOP_SEED floors
	if [ "$id" = M7 ]; then
		m7_target_ok || hf "M7 은 TARGET=core 만"
		# 진단 회차(계획 「다르게 정한 것」 6): gc 로그를 앱 stdout 으로
		[ "${M7_DIAG:-}" = 1 ] && EXTRA_JOPTS="-Xlog:gc:stdout${EXTRA_JOPTS:+ $EXTRA_JOPTS}"
	fi
	if [ "$id" = A5 ]; then
		{ [ "${TARGET:-bench}" = core ] && [ -z "${LOAD_PROFILE:-}" ]; } || hf "A5 는 TARGET=core·LOAD_PROFILE 없이"
	fi
	paths=$(target_paths) || hf "TARGET·LOAD_PROFILE 조합이 틀리다 (TARGET=bench|core, LOAD_PROFILE 은 core 에서 public-s|public-m|public-l|board|board-q|search-wide|shop|shop-q)"
	read -r BOOT_PATH LOAD_LIST LOAD_ONE <<<"$paths"
	cfg=$(scenario "$id") || hf "알 수 없는 시나리오: $id (S1~S7·M7·A5)"
	read -r DB_MEM SB APP_MEM J TIER <<<"$cfg"
	JOPTS=$(jvm_opts "$J")
	SWAP_MIB=$(tier_swap_mib "$TIER" 2>&1) || hf "$SWAP_MIB"
	SWAP_NOTE=; [ "$TIER" = 512 ] && [ "${SWAP_MIB_OVERRIDE+x}" ] && SWAP_NOTE=" 재정의(SWAP_MIB_OVERRIDE, 기본 1024)"
	DB_MF=$(mem_flags "$DB_MEM" 0) || hf "DB 상한 꼴: $DB_MEM"
	APP_MF=$(mem_flags "$APP_MEM" "$SWAP_MIB") || hf "앱 상한 꼴: $APP_MEM"
	jar=$(app_jar "$ROOT")
	[ -f "$jar" ] || hf "jar 가 없다: $jar (측정 앱은 bench 의 bootJar, CLAUDE.md 참고)"
	OUT=$(out_dir "$ROOT" "$id" "$run") || hf "LABEL 은 영숫자·-·_ 만"
	# 입력 검사(Docker 없음) 뒤, 결과 폴더 비우기·cleanup 보다 먼저
	check_platform
	# 시작 전 VM 의 남은 swap(Docker Desktop 은 컨테이너의 /proc/meminfo 가 VM 값). 결과 폴더를 비우기 전에 멈춘다
	cleanup
	meminfo=$(docker run --rm --platform "$PLATFORM" "$HTTPD" cat /proc/meminfo) || hf "VM /proc/meminfo 를 읽지 못했다"
	VM_SWAP_FREE=$(swap_free_ok "$meminfo" "$SWAP_MIB" 2>&1) || hf "$VM_SWAP_FREE — 숨은 swap 에 기대지 않는다"
	rm -rf "$OUT"; mkdir -p "$OUT"
	[ "${TARGET:-bench}" != core ] || CORE_DIR=$(mktemp -d) || hf "임시 폴더"
	# M7·A5 입력 사진: DB·앱보다 먼저 만든다(CPU 가 겹치지 않게). 고정 씨앗이라 회차마다 같은 바이트, 커밋하지 않는다
	if [ "$id" = M7 ] || [ "$id" = A5 ]; then
		mkdir "$CORE_DIR/photos" || hf "사진 폴더"
		docker run --rm --platform "$PLATFORM" --cpus=2 --user "$(id -u):$(id -g)" \
			-v "$ROOT/scripts":/s:ro -v "$CORE_DIR/photos":/out "$JDK_IMAGE" java /s/measure-photos.java /out >"$OUT/photos.txt" \
			|| hf "입력 사진 생성"
		photo_inputs_ok "$(cat "$OUT/photos.txt")" || hf "입력 사진이 11.2 표와 다르다(photos.txt)"
	fi
	log "== $id 회차 $run${LABEL:+ [$LABEL]} 대상 ${TARGET:-bench}: DB ${DB_MEM}/sb=${SB}, 앱 ${APP_MEM}(swap ${SWAP_MIB} MiB${SWAP_NOTE}, VM SwapFree ${VM_SWAP_FREE} MiB), JVM ${J}${JOPTS:+ ($JOPTS)}, 티어 ${TIER}MB, jar $(basename "$jar")"

	# 1. 네트워크와 DB. 준비는 TCP(-h 127.0.0.1)로 본다: 초기화 중 임시 서버는 소켓만 연다.
	docker network create "$NET" >/dev/null || hf "네트워크 생성"
	# shellcheck disable=SC2086
	docker run -d --platform "$PLATFORM" --name "$DB" --network "$NET" --cpus=1 $DB_MF \
		-e POSTGRES_USER=m -e POSTGRES_PASSWORD=m -e POSTGRES_DB=m \
		"$DB_IMAGE" -c shared_buffers="$SB" >/dev/null || hf "DB 컨테이너 시작"
	wait_for 60 docker exec "$DB" pg_isready -h 127.0.0.1 -U m || hf "DB 가 60초 안에 준비되지 않음"
	# 2·3. 스키마·데이터와 앱. JOPTS 는 단어 분리가 필요해 따옴표를 쓰지 않는다.
	if [ "${TARGET:-bench}" = core ]; then
		# 코어는 빈 DB 에 스스로 마이그레이션한다. DB 접속값은 설정 파일에서만 온다(환경변수를 주지 않는다).
		core_config "$DB" "$(openssl rand -base64 32)" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" >"$CORE_DIR/ondolith-j.properties" \
			|| hf "코어 설정 파일"
		core_app || hf "앱 컨테이너 시작"
	else
		docker exec -i "$DB" psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q <"$ROOT/bench/seed.sql" >/dev/null || hf "seed.sql 적용"
		# shellcheck disable=SC2086
		docker run -d --platform "$PLATFORM" --name "$APP" --network "$NET" --cpus=1 $APP_MF \
			-e SPRING_DATASOURCE_URL="jdbc:postgresql://$DB:5432/m" \
			-e SPRING_DATASOURCE_USERNAME=m -e SPRING_DATASOURCE_PASSWORD=m \
			-v "$jar":/app.jar:ro \
			"$JRE_IMAGE" java $JOPTS -jar /app.jar >/dev/null || hf "앱 컨테이너 시작"
	fi

	# 4. 「떴다」는 프로세스가 아니라 응답이다: 기동 확인 경로가 200 일 때까지 90초(boot_ok). 코어는 떴으면 사이트 설정을 넣는다
	local booted=yes st
	boot_ok || booted=no
	if [ "$booted" = yes ] && [ "${TARGET:-bench}" = core ]; then
		st=$(site_type)
		docker exec "$DB" psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q \
			-c "INSERT INTO settings (key, value) VALUES ('site.name', '측정 사이트'), ('site.type', '$st')" \
			|| hf "사이트 설정 넣기"
		# 쇼핑몰: 빈 DB 의 첫 기동은 cms 다(SiteMode — 표 없음). 마이그레이션을 마친 지금 앱 컨테이너를 새로 띄워 shop 으로 기동한다.
		# 새 컨테이너라 cgroup·로그가 새로 시작한다 — 이 회차의 기동 시간에는 마이그레이션이 없다(다른 프로필과 나란히 읽지 않는다)
		if [ "$st" = shop ]; then
			log "첫 기동(cms, 마이그레이션) $(startup_seconds "$(docker logs "$APP" 2>&1)" || echo 읽지못함)s — site.type=shop 으로 앱을 새로 띄운다"
			docker rm -f "$APP" >/dev/null || hf "앱 컨테이너 지우기"
			core_app || hf "앱 컨테이너 다시 시작"
			boot_ok || booted=no
		fi
	fi
	docker logs "$APP" 2>&1 | redact | tail -n 40 >"$OUT/app-log-tail.txt"
	if [ "$booted" = no ]; then
		log "상태: $(state "$APP")  (로그 끝: app-log-tail.txt)"
		finish "$id" "$run" "FAIL: 90초 안에 200 응답 없음" "-" "-" "-" "-" "-" "-" "-" "-" "-"
		return
	fi
	local startup
	startup=$(startup_seconds "$(docker logs "$APP" 2>&1)") || startup="읽지 못함"

	# 5. 데우기: 측정 앱은 목록 page 0~9, 단건 1~10 을 한 번씩. 코어는 시드를 넣고(사이트 설정은 4단계) 두 경로를 10번씩
	if [ "${TARGET:-bench}" = core ]; then
		case ${LOAD_PROFILE:-}:$id in
			public-*)
				PUBLIC_SEED=$(docker exec -i "$DB" psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q -At <"$ROOT/scripts/measure-public-seed.sql") \
					|| hf "공개 시드 적용"
				log "공개 시드 $LOAD_PROFILE (slug|글자수|본문바이트, menus|전체|뿌리|제목바이트합): $(printf '%s' "$PUBLIC_SEED" | tr '\n' ' ')"
				floors=$(seed_floors "$PUBLIC_SEED" "$LOAD_PROFILE") || hf "공개 시드 출력에서 점검 하한을 읽지 못했다: $(printf '%s' "$PUBLIC_SEED" | tr '\n' ' ')" ;;
			board:* | board-q:* | search-wide:* | :A5)
				BOARD_SEED=$(docker exec -i "$DB" psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q -At <"$ROOT/scripts/measure-board-seed.sql") \
					|| hf "게시판 시드 적용"
				log "게시판 시드 (board|글|비밀|공지|댓글|본문최소|본문최대바이트|쪽하한|보기하한, search|q=게시|a|a~j|2026-1): $(printf '%s' "$BOARD_SEED" | tr '\n' ' ')"
				[ "$id" = A5 ] || floors=$(board_floors "$BOARD_SEED" "$LOAD_PROFILE") \
					|| hf "게시판 시드 출력에서 점검 하한을 읽지 못했다: $(printf '%s' "$BOARD_SEED" | tr '\n' ' ')" ;;
			shop:* | shop-q:*)
				SHOP_SEED=$(docker exec -i "$DB" psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q -At <"$ROOT/scripts/measure-shop-seed.sql") \
					|| hf "쇼핑몰 시드 적용"
				log "쇼핑몰 시드 (shop|상품|숨김|조합|판매중지|사진|설명바이트|쪽하한|상세하한, search|q=a~j|2026-1): $(printf '%s' "$SHOP_SEED" | tr '\n' ' ')"
				floors=$(board_floors "$SHOP_SEED" "$LOAD_PROFILE") \
					|| hf "쇼핑몰 시드 출력에서 점검 하한을 읽지 못했다: $(printf '%s' "$SHOP_SEED" | tr '\n' ' ')" ;;
		esac
		docker run --rm --platform "$PLATFORM" --network "$NET" -e A="$LOAD_LIST" -e B="$LOAD_ONE" "$HTTPD" sh -c \
			'for i in 1 2 3 4 5 6 7 8 9 10; do wget -q -O /dev/null "http://bench-app:8080$A"; wget -q -O /dev/null "http://bench-app:8080$B"; done' \
			|| log "데우기 중 오류"
		if [ -n "${LOAD_PROFILE:-}" ]; then
			preflight "$LOAD_LIST" "${floors% *}"   # 메뉴 제목 바이트 합보다 커야 100개가 트리로 나왔다
			preflight "$LOAD_ONE" "${floors#* }"    # 시드 본문 바이트의 90% 보다 커야 404·빈 본문·통째로 지워진 본문이 아니다
		fi
	else
		docker run --rm --platform "$PLATFORM" --network "$NET" "$HTTPD" sh -c \
			'for p in 0 1 2 3 4 5 6 7 8 9; do wget -q -O /dev/null "http://bench-app:8080/api/posts?page=$p"; done
			 for i in 1 2 3 4 5 6 7 8 9 10; do wget -q -O /dev/null "http://bench-app:8080/api/posts/$i"; done' \
			|| log "데우기 중 오류"
	fi

	# 6. 유휴: 5초 뒤. 살아 있는지 먼저 본다 — 죽은 컨테이너의 stats 0B 가 좋은 성적처럼 보이면 안 된다.
	sleep 5
	local idle_state app_raw db_raw app_idle db_idle
	idle_state=$(state "$APP")
	app_raw=$(docker stats --no-stream --format '{{.MemUsage}}' "$APP" 2>&1)
	db_raw=$(docker stats --no-stream --format '{{.MemUsage}}' "$DB" 2>&1)
	log "유휴 상태: $idle_state | 앱 [$app_raw] DB [$db_raw]"
	app_idle=$(parse_mib "$app_raw") || app_idle="재지 못함"
	db_idle=$(parse_mib "$db_raw") || db_idle="재지 못함"

	if [ "$id" = M7 ]; then photo_run "$run" "$startup" "$idle_state" "$app_idle" "$db_idle"; return; fi
	if [ "$id" = A5 ]; then attach_run "$run" "$startup" "$idle_state" "$app_idle" "$db_idle"; return; fi

	# 7. 부하: 목록·단건 차례로
	run_ab list "http://$APP:8080$LOAD_LIST"
	run_ab one "http://$APP:8080$LOAD_ONE"
	local ab_list ab_one app_peak db_peak
	ab_list=$(cat "$OUT/ab-list.txt"); ab_one=$(cat "$OUT/ab-one.txt")
	app_peak=$(peak_of "$APP" "$OUT"/samples-list.txt "$OUT"/samples-one.txt)
	db_peak=$(peak_of "$DB" "$OUT"/samples-list.txt "$OUT"/samples-one.txt)

	# 8. 부하 뒤: 생사, OOM, cgroup 최고(커널 기록, 기동·파일 캐시 포함)
	local after_state oom cg_raw cg
	after_state=$(state "$APP")
	oom=$(docker logs "$APP" 2>&1 | grep -c OutOfMemoryError); oom=${oom:-0}
	cg_raw=$(docker exec "$APP" cat /sys/fs/cgroup/memory.peak 2>&1)
	cg=$(bytes_to_mib "$cg_raw") || cg="읽지 못함"
	SWAP_PEAK=$(swap_peak)
	log "부하 뒤 상태: $after_state | OOM ${oom}건 | cgroup 최고 [$cg]"
	docker logs "$APP" 2>&1 | redact | tail -n 40 >"$OUT/app-log-tail.txt"
	# 게시판 프로필: 앱이 보낸 문장 그대로의 실행 계획(판정에 쓰지 않는다 — 검색 비용 R2-20 의 근거)
	case ${LOAD_PROFILE:-} in
		board | board-q | search-wide)
			docker exec -i "$DB" psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q <"$ROOT/scripts/measure-board-explain.sql" >"$OUT/explain.txt" 2>&1 \
				|| log "EXPLAIN 실패(explain.txt)" ;;
	esac

	local verdict
	verdict=$(judge "$idle_state" "$after_state" "$oom" "$ab_list" "$ab_one")
	# 유휴 값을 숫자로 못 읽으면 통과로 두지 않는다(7절 6번 항목).
	if [ "$app_idle" = "재지 못함" ] || [ "$db_idle" = "재지 못함" ]; then
		case $verdict in PASS) verdict="FAIL: 유휴 메모리 재지 못함" ;; *) verdict="$verdict, 유휴 메모리 재지 못함" ;; esac
	fi
	finish "$id" "$run" "$verdict" "$startup" "$app_idle" "$db_idle" "$TIER" "$app_peak" "$cg" "$db_peak" \
		"$(ab_rps "$ab_list" || echo -) / $(ab_rps "$ab_one" || echo -)" \
		"목록 $(ab_brief "$ab_list") 단건 $(ab_brief "$ab_one")"
}

# finish <id> <회차> <판정> <기동s> <앱유휴> <DB유휴> <티어> <앱최고(표본)> <앱cgroup최고> <DB최고> <req/s 목록 / 단건> <완료/실패/Non2xx>
finish() {
	{
		echo "시나리오=$1 회차=$2 판정=$3"
		echo "기동(s)=$4 앱유휴(MiB)=$5 DB유휴(MiB)=$6 티어(MB)=$7"
		echo "부하중앱최고표본(MiB)=$8 앱cgroup최고(MiB)=$9 부하중DB최고(MiB)=${10}"
		echo "처리량(req/s)=${11} 요청=${12}"
		echo "swap허용(MiB)=$SWAP_MIB VMSwapFree시작(MiB)=$VM_SWAP_FREE"
		echo "앱swap최고(MiB)=${SWAP_PEAK:-읽지 못함}"
	} | tee "$OUT/summary.txt"
	case $3 in PASS) return 0 ;; *) return 1 ;; esac
}

main() {
	set -u
	# 호스트 부하를 줄이려고 항상 nice 19 로 다시 실행한다.
	if [ -z "${MEASURE_NICED:-}" ]; then exec env MEASURE_NICED=1 nice -n 19 "$0" "$@"; fi
	trap cleanup EXIT
	trap 'exit 130' INT TERM
	PLATFORM=${PLATFORM:-$(docker version -f '{{.Server.Os}}/{{.Server.Arch}}' 2>/dev/null)}
	case ${1:-} in
		env)
			check_platform
			mkdir -p "$ROOT/results"
			{
				echo "PLATFORM: $PLATFORM"
				echo "docker server os/arch: $(docker version --format '{{.Server.Os}}/{{.Server.Arch}}')"
				echo "docker server version: $(docker version --format '{{.Server.Version}}')"
				for i in "$DB_IMAGE" "$JRE_IMAGE" "$HTTPD" "$JDK_IMAGE"; do
					echo "image: $i -> $(docker image inspect -f '{{.Os}}/{{.Architecture}} {{index .RepoDigests 0}}' "$i")"
				done
				echo "--- $JRE_IMAGE"
				docker run --rm --platform "$PLATFORM" "$JRE_IMAGE" java -version 2>&1
				echo "--- $DB_IMAGE"
				docker run --rm --platform "$PLATFORM" "$DB_IMAGE" postgres --version 2>&1
			} | tee "$ROOT/results/env.txt" ;;
		clean) cleanup; docker volume rm bench-gradle >/dev/null 2>&1; echo "정리 완료" ;;
		S[0-9]* | M7 | A5) measure "$@" ;;
		*) echo "사용: $0 <S1..S7|M7|A5> [회차] | env | clean" >&2; exit 2 ;;
	esac
}

if [ "${BASH_SOURCE[0]}" = "$0" ]; then main "$@"; fi
