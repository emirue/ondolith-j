# 1-C 끝 메모리 측정 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Phase 1-C(1-C1~1-C4)가 모두 머지된 코어 jar 의 메모리를 1-B 와 같은 방법으로 다시 잰다(S5·S6·S7, 측정 앱 ↔ 코어 번갈아 3쌍). 이번에 처음으로 부하 경로에 공개 `GET /api/menus`·`GET /api/pages/{slug}` 를 넣어(본문 세 크기) 앱이 살아남는지와 m-1(공개 조회의 `clean` 시간의 상한)을 본다. 결과를 `docs/measure-lightsail.md`·`docs/decisions.md` 에 적는다. 돌리지 않은 것은 「미실행」이다.

**Architecture:**
- 하네스 변경은 작다: `LOAD_PROFILE`(코어의 부하 경로만 공개 경로로), 시드 SQL 파일, 부하 앞 점검(`size_ok`), `memory.swap.peak` 기록. `judge`·`scenario`·`AB_N`·`run_ab`·`summarize.sh`·`bench/` 는 그대로다.
- 시나리오 ID 는 늘리지 않는다 — 공개 프로필은 S5·S6·S7 의 자원에 `LOAD_PROFILE` 만 더한 코어 회차다. 결과는 `LABEL` 로 가른다.
- 측정은 하네스 변경 커밋 뒤 한 세션에서 이어서 돈다: 짝 18회(Phase A) → 공개 프로필 15회(Phase B). 결과 원본은 눈으로 훑은 뒤 커밋한다.

**Tech Stack:** bash, Docker(linux/arm64), `ab`(`httpd:2.4-alpine` 고정 다이제스트), PostgreSQL 18(고정), JRE Temurin 25(고정), Maven Wrapper(코어 jar 빌드).

**Spec:** `docs/superpowers/specs/2026-12-03-phase1c-end-measure-design.md` — 결정 1~11(「역할 에이전트 결정 — 사용자 확인 전」)이 기준이다. 표(1.4 판정, 2 하네스 변경, 5 결과 갈래)는 베끼지 않고 절 번호로 가리킨다.

## Global Constraints

- 저장소는 PUBLIC 이다. 실제 메일·사용자 홈 아래 절대 경로·토큰·생성 비밀번호를 쓰지 않는다(경로는 저장소 상대 또는 `~/…`). 시험·시드 값은 누가 봐도 가짜로(`example.test`, `measure-only-0000`). `results/` 원본은 **눈으로 훑은 뒤** 커밋한다.
- TDD. 하네스의 순수 함수(`target_paths`·`size_ok`·`finish`)는 실패하는 셸 시험을 먼저 보고(Red) 구현한 뒤(Green) 변이로 한 번 더 깨 본다. 단언 완화·skip 금지. Docker 가 필요한 부분(시드 적용·부하 앞 점검·`memory.swap.peak` 읽기)은 셸 시험이 없고 스모크 회차와 변이로 확인한다.
- **무거운 작업은 한 번에 하나만.** 호스트 명령은 `nice -n 19`(하네스는 스스로 다시 실행), Java 는 `mise x --`, 빌드 컨테이너는 `--cpus=2`. 측정 중 시험·E2E·브라우저·서브에이전트 병렬을 하지 않는다. 오래 걸리면 백그라운드로 돌리고 끝을 기다린다.
- **Docker 규칙**: 남의 컨테이너·이미지·볼륨·Docker 설정을 건드리지 않는다. 만드는 것은 `bench-*` 뿐이고 끝나면 `./measure.sh clean` 만 쓴다. 새 이미지 태그를 받지 않는다(고정 다이제스트만).
- **AWS 자원 금지, 실제 Lightsail 미실행.** `bench/` 를 건드리지 않는다(`git diff 1704bd9 -- bench/ src/` 가 비어야 한다).
- **판정식·시드 크기·`AB_N`·동시성·swap 허용을 고쳐 초록으로 만들지 않는다.** FAIL 은 결과다(스펙 5절). 사용자에게 묻는 갈래는 「멈추고 주 세션에 보고」한다.
- push·PR·GitHub 설정 변경은 사용자 승인 후에만. 이 계획의 「PR 메모」는 초안만 쓴다.
- 커밋 메시지는 한국어, 끝에 `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`. 시험 명령(셸): `for t in tests/*.test.sh; do bash "$t" || exit 1; done`.
- 이전 결과(1-B·1-C3)와는 세션이 달라 **차이를 원인으로 읽지 않는다.** 같은 세션 쌍만 차이를 말한다.

## Review Focus

1. 공개 프로필이 **기존 S 경로·판정·요약 줄을 바꾸지 않는가** — 프로필이 없을 때 `target_paths` 가 그대로이고, `finish` 의 앞 다섯 줄과 `summarize.sh` 표가 그대로인가(시험이 고정).
2. 부하 앞 점검이 **정말 시드 오류·고정점 이탈을 거르는가** — 변이(`<h2>` → `<div>`)로 exit 2 를 본다. 점검이 없는 채 404 가 제품 FAIL 로 읽히는 길이 없는가.
3. **FAIL 을 숨기지 않았는가** — 결과 문서가 모든 회차(실패·버린 회차 사유 포함)를 적고, 기준을 고치지 않았는가. 측정 앱 FAIL 이 코어 판정을 가르지 않았는가.
4. **swap 조건**이 세션 내내 같은가(`summary.txt` 의 `swap허용(MiB)` 이 모든 티어 512 회차에서 같다).
5. 이전 결과와 나란히 둔 모든 문장에 「세션이 달라 원인으로 읽지 않는다」가 있는가. m-1 문장이 「`clean` 의 상한」이지 「`clean` 비용」이라고 쓰이지 않았는가.

---

## Task 1: `target_paths` 의 `LOAD_PROFILE` 과 `size_ok` — 셸 시험 먼저 (스펙 2절)

**Files:**
- Modify: `tests/measure.test.sh`, `measure.sh`

**Interfaces:**
- `target_paths`(순수 함수, `TARGET`·`LOAD_PROFILE` 환경변수를 읽는다)
  - `TARGET=core`, `LOAD_PROFILE` 없음·빈 값 → `/api/site /api/site /api/health`(지금 그대로)
  - `TARGET=core`, `LOAD_PROFILE=public-s|public-m|public-l` → `/api/site /api/menus /api/pages/measure-s|m|l`
  - 모르는 `LOAD_PROFILE`, `TARGET=bench`(또는 미지정)와 함께 준 `LOAD_PROFILE` → exit 1
  - `TARGET=bench`·프로필 없음 → 지금 그대로
- `size_ok <eq|gt> <실제 바이트> <기준>`: 둘 다 숫자(`[0-9]+`)일 때만. `eq` 는 같음, `gt` 는 큼. 빈 값·비숫자·모르는 연산은 exit 1.
- `measure()` 의 `paths=$(target_paths) || hf …` 문구를 `하네스 실패: TARGET·LOAD_PROFILE 조합이 틀리다 (TARGET=bench|core, LOAD_PROFILE 은 core 에서 public-s|public-m|public-l)` 로 바꾼다(`TARGET` 이 틀린 경우도 이 문구 — 기존 시험이 옛 문구를 보지 않는다, 확인: `grep -n "bench 또는 core" tests/*.sh` 결과 없음).

- [ ] **Step 1: 기준선** — 현재 시험이 초록인 것을 본다.

```bash
nice -n 19 bash tests/measure.test.sh | tail -2
```
Expected: `measure: 통과 189 / 실패 0`(2026-12-03 확인한 값. 다르면 이유를 먼저 본다).

- [ ] **Step 2: Red — 시험을 먼저 쓴다.** `tests/measure.test.sh` 의 `TARGET=core` 블록(`chk "모르는 대상은 거부" …` 줄) 바로 뒤에 더한다.

```bash
# --- LOAD_PROFILE: 코어의 부하 칸만 공개 경로로(1-C 끝 측정 스펙 2절). 프로필이 없으면 위 기본 그대로
chk "프로필 s" "0|/api/site /api/menus /api/pages/measure-s" "$(TARGET=core LOAD_PROFILE=public-s run target_paths)"
chk "프로필 m" "0|/api/site /api/menus /api/pages/measure-m" "$(TARGET=core LOAD_PROFILE=public-m run target_paths)"
chk "프로필 l" "0|/api/site /api/menus /api/pages/measure-l" "$(TARGET=core LOAD_PROFILE=public-l run target_paths)"
chk "프로필 빈 값은 기존 경로" "0|/api/site /api/site /api/health" "$(TARGET=core LOAD_PROFILE= run target_paths)"
chk "모르는 프로필은 거부" "1|" "$(TARGET=core LOAD_PROFILE=public-x run target_paths)"
chk "측정 앱에 프로필은 거부" "1|" "$(TARGET=bench LOAD_PROFILE=public-s run target_paths)"
chk "TARGET 미지정(측정 앱)에 프로필은 거부" "1|" "$(LOAD_PROFILE=public-s run target_paths)"
chk "measure 는 프로필 오류를 docker 전에 하네스 실패로" "하네스 실패: TARGET·LOAD_PROFILE 조합이 틀리다 (TARGET=bench|core, LOAD_PROFILE 은 core 에서 public-s|public-m|public-l)" \
	"$(export TARGET=bench LOAD_PROFILE=public-s JAR=/nonexistent/p.jar; docker() { echo "docker 호출됨" >&2; return 1; }; measure S6 1 2>&1 >/dev/null)"

# --- size_ok <eq|gt> <실제> <기준>: 부하 앞 점검의 응답 바이트 판정
chk "eq 같음"        "0" "$(run size_ok eq 1234 1234 | cut -d'|' -f1)"
chk "eq 다름"        "1" "$(run size_ok eq 1234 1235 | cut -d'|' -f1)"
chk "gt 큼"          "0" "$(run size_ok gt 13 12 | cut -d'|' -f1)"
chk "gt 같으면 실패"  "1" "$(run size_ok gt 12 12 | cut -d'|' -f1)"
chk "gt 작으면 실패"  "1" "$(run size_ok gt 11 12 | cut -d'|' -f1)"
chk "실제가 비숫자면 실패" "1" "$(run size_ok eq 'abc' 5 | cut -d'|' -f1)"
chk "실제가 빈 값이면 실패" "1" "$(run size_ok eq '' 5 | cut -d'|' -f1)"
chk "기준이 비숫자면 실패" "1" "$(run size_ok eq 5 '' | cut -d'|' -f1)"
chk "모르는 연산은 실패" "1" "$(run size_ok ge 5 5 | cut -d'|' -f1)"
```

- [ ] **Step 3: Red 확인 — 옳은 이유로 실패하는지.**

```bash
nice -n 19 bash tests/measure.test.sh | tail -22
```
Expected: 새 단언 17개 중 `프로필 s·m·l`(기본 경로가 나온다)·`모르는 프로필`·`측정 앱에 프로필`·`TARGET 미지정에 프로필`(exit 0 이 나온다)·`measure 는 프로필 오류…`(옛 문구 또는 다른 출력)·`size_ok` 아홉 개(함수가 없어 `127`)가 `FAIL:` 로 나온다. `프로필 빈 값은 기존 경로` 만 이미 통과한다. 마지막 줄 `measure: 통과 190 / 실패 16` 꼴 — 실패 수가 16 이 아니면 어느 것이 왜 다른지 본다.

- [ ] **Step 4: Green — 구현.** `measure.sh` 의 `target_paths` 를 바꾼다.

```bash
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
				*) return 1 ;;
			esac ;;
		*) return 1 ;;
	esac
}
```
`target_paths` 아래에 더한다.

```bash
# size_ok <eq|gt> <실제 바이트> <기준>: 부하 앞 점검(스펙 2절). 둘 다 숫자여야 한다.
size_ok() {
	case $2 in '' | *[!0-9]*) return 1 ;; esac
	case $3 in '' | *[!0-9]*) return 1 ;; esac
	case $1 in eq) [ "$2" -eq "$3" ] ;; gt) [ "$2" -gt "$3" ] ;; *) return 1 ;; esac
}
```
`measure()` 의 `paths=$(target_paths) || hf "TARGET 은 bench 또는 core"` 를 Interfaces 의 새 문구로 바꾼다. 머리 주석(1~7행)의 사용법에 한 줄: `LOAD_PROFILE=public-s|m|l  코어의 부하 경로를 공개 API 로(스펙 1-C 끝 측정 1.2)`.

- [ ] **Step 5: Green 확인.**

```bash
nice -n 19 bash tests/measure.test.sh | tail -2
```
Expected: `measure: 통과 206 / 실패 0`(= 189 + 새 단언 17. 단언 수를 세어 맞춘다).

- [ ] **Step 6: 변이로 한 번 더 깬다**(되돌린 뒤 다시 Green).
  - `size_ok` 의 `-gt` 를 `-ge` 로 → `gt 같으면 실패` 가 FAIL.
  - `target_paths` 의 `/api/menus /api/pages/measure-…` 두 자리를 맞바꿈 → `프로필 s·m·l` FAIL.
  - `target_paths` 의 `bench)` 줄에서 `[ -z … ] || return 1;` 제거 → `측정 앱에 프로필은 거부` FAIL.

```bash
nice -n 19 bash tests/measure.test.sh | grep -c '^FAIL'
```
Expected: 변이마다 1 이상, 되돌린 뒤 `통과 206 / 실패 0`.

- [ ] **Step 7: 커밋하지 않는다** — Task 5 에서 하네스 변경을 한 번에 커밋한다(시드·점검·swap 최고와 함께 읽혀야 한다).

---

## Task 2: `memory.swap.peak` 를 `summary.txt` 에 남긴다 (스펙 2절, 결정 8)

**Files:**
- Modify: `tests/measure.test.sh`, `measure.sh`

**Interfaces:**
- `measure()` 8단계: `memory.peak` 읽는 줄 옆에 `swp_raw=$(docker exec "$APP" cat /sys/fs/cgroup/memory.swap.peak 2>&1)`, `SWAP_PEAK=$(bytes_to_mib "$swp_raw") || SWAP_PEAK="읽지 못함"`. `SWAP_PEAK` 는 `measure()` 의 `local` 목록에 더한다(`finish` 가 `SWAP_MIB`·`VM_SWAP_FREE` 처럼 호출한 쪽의 변수를 읽는다).
- `finish`: 기존 다섯째 줄(`swap허용…`) 뒤에 여섯째 줄 `앱swap최고(MiB)=${SWAP_PEAK:-읽지 못함}`. 앞 다섯 줄은 한 글자도 바꾸지 않는다. `photo_run`(M7)은 건드리지 않는다.

- [ ] **Step 1: Red — 시험.** `tests/measure.test.sh` 마지막 블록에서, 기존 `summary 넷째 줄 그대로` 단언 뒤 `with=$(bash scripts/summarize.sh "$T/r"); sed 5d …` 줄 **앞**에 더한다(그 줄이 마지막으로 쓰인 `summary.txt` 로 표를 비교하므로 새 시험이 그 앞에서 파일을 다시 쓴다).

```bash
( SWAP_MIB=900 VM_SWAP_FREE=1100 SWAP_PEAK=74.3; OUT=$T/r/S6-1; finish S6 1 PASS 5.0 150.0 50.0 512 170.0 178.0 60.0 "300.00 / 900.00" "목록 5000/0/0 단건 5000/0/0" >/dev/null )
chk "summary 여섯째 줄: swap 최고" "앱swap최고(MiB)=74.3" "$(sed -n 6p "$OUT/summary.txt")"
chk "swap 최고가 있어도 다섯째 줄 그대로" "swap허용(MiB)=900 VMSwapFree시작(MiB)=1100" "$(sed -n 5p "$OUT/summary.txt")"
( SWAP_MIB=1024 VM_SWAP_FREE=1100; unset SWAP_PEAK; finish S6 1 PASS 5.0 150.0 50.0 512 170.0 178.0 60.0 "300.00 / 900.00" "목록 5000/0/0 단건 5000/0/0" >/dev/null )
chk "swap 최고를 못 읽으면 읽지 못함" "앱swap최고(MiB)=읽지 못함" "$(sed -n 6p "$OUT/summary.txt")"
chk "measure 가 memory.swap.peak 를 읽는다" "1" "$(grep -c 'memory.swap.peak' measure.sh)"
```
기존 단언 `새 줄이 있어도 summarize 표가 같다` 앞의 `sed 5d` 를 `sed '5,6d'` 로 바꾼다 — 새 줄이 둘이므로 두 줄을 모두 떼고 같은 표가 나오는지 본다(단언을 약하게 하는 것이 아니라 강하게 한다).

- [ ] **Step 2: Red 확인.**

```bash
nice -n 19 bash tests/measure.test.sh | tail -6
```
Expected: `summary 여섯째 줄: swap 최고`·`swap 최고를 못 읽으면 읽지 못함`(여섯째 줄이 없어 빈 값)·`measure 가 memory.swap.peak 를 읽는다`(grep 0)가 `FAIL:`. `swap 최고가 있어도 다섯째 줄 그대로` 는 이미 통과한다. 마지막 줄 `실패 3`.

- [ ] **Step 3: Green — 구현.** `finish` 의 `echo "swap허용(MiB)=$SWAP_MIB VMSwapFree시작(MiB)=$VM_SWAP_FREE"` 줄 **아래에** 한 줄만 더한다(그 줄 자체는 바꾸지 않는다 — 시험이 이 줄 개수 2 를 센다).

```bash
		echo "앱swap최고(MiB)=${SWAP_PEAK:-읽지 못함}"
```
`measure()` 8단계의 `cg=$(bytes_to_mib "$cg_raw") || cg="읽지 못함"` 아래에 위 두 줄(`swp_raw`·`SWAP_PEAK`)을 더하고 `local` 목록(`local SWAP_MIB SWAP_NOTE …` 줄)에 `SWAP_PEAK` 를 더한다. 주석 한 줄: `# 기동 때부터의 최고(커널 기록). swap 을 못 쓰는 S5 는 0 이다`.

- [ ] **Step 4: Green·변이.**

```bash
nice -n 19 bash tests/measure.test.sh | tail -2
```
Expected: `실패 0`. 변이: `finish` 의 새 `echo` 를 지우면 `summary 여섯째 줄` 이 FAIL, 되돌리면 Green.

---

## Task 3: 측정 준비 — 조건 기록, jar·이미지·swap 확인 (스펙 4절)

**Files:** 없음(기록만 — 결과 문서에 쓴다). `results/env.txt` 가 바뀔 수 있다.

- [ ] **Step 1: 저장소 상태.**

```bash
git status --short; git branch --show-current; git diff --stat 1704bd9 -- src/ bench/
```
Expected: 작업 트리에는 Task 1·2 의 `measure.sh`·`tests/measure.test.sh` 와 이 문서들뿐. 브랜치 `feat/phase1c-end-measure`. `src/`·`bench/` 차이 **없음**(있으면 중단 — 측정 대상이 달라졌다).

- [ ] **Step 2: 남은 컨테이너와 호스트 부하.**

```bash
docker ps -a --format '{{.Names}}' | grep '^bench-' || echo "bench-* 없음"
uptime
```
Expected: `bench-* 없음`. `uptime` 의 load average 를 기록한다. 다른 무거운 작업이 돌고 있으면 끝날 때까지 기다린다.

- [ ] **Step 3: 코어 jar 빌드 + 해시.**

```bash
(cd src/back && nice -n 19 mise x -- ./mvnw -q -B package -DskipTests) && shasum -a 256 src/back/target/ondolith-j-0.0.1-SNAPSHOT.jar
git rev-parse --short HEAD
```
Expected: exit 0, 해시 한 줄. 해시와 `git diff --stat 1704bd9 -- src/`(비어 있음)를 결과 문서에 쓴다.

- [ ] **Step 4: 측정 앱 jar.**

```bash
git log -1 --format=%ct -- bench; stat -f %m bench/build/libs/bench-0.0.1-SNAPSHOT.jar; shasum -a 256 bench/build/libs/bench-0.0.1-SNAPSHOT.jar
```
Expected: jar 의 수정 시각이 `bench/` 마지막 커밋 시각보다 크거나 같다. 아니거나 jar 가 없으면 `docs/measure-lightsail.md` 「다시 재기」 1번(고정 JDK 이미지, `--cpus=2`)으로 다시 빌드한다. 해시를 기록한다.

- [ ] **Step 5: 이미지·판 기록.**

```bash
nice -n 19 ./measure.sh env && git diff --stat results/env.txt; git diff results/env.txt | grep '^[-+]image' || echo "이미지 줄 변화 없음"
```
Expected: 이미지 다이제스트 줄 변화 없음(JRE·DB 판 문구·Docker 서버 판만 달라질 수 있다). 다이제스트가 달라지면 **멈추고 보고**(하네스 결함 — 스펙 5절).

- [ ] **Step 6: swap 조건을 정한다(세션 내내 고정).**

```bash
bash -c '. ./measure.sh; docker run --rm --platform "$(docker version -f "{{.Server.Os}}/{{.Server.Arch}}")" "$HTTPD" grep -E "SwapTotal|SwapFree" /proc/meminfo'
```
Expected: 두 줄. `SwapFree` 를 MiB 로 환산해 기록한다. **1024 MiB 미만이면 `export SWAP_MIB_OVERRIDE=900` 을 세션 전체(Phase A·B)에 쓴다. 이상이면 쓰지 않는다**(스펙 4절). 900 도 못 채울 만큼 작으면(< 900) **멈추고 주 세션에 보고** — 허용치를 스스로 더 낮추지 않는다.

---

## Task 4: 시드 SQL 과 부하 앞 점검 연결, 스모크·변이 (스펙 2·3절)

**Files:**
- Create: `scripts/measure-public-seed.sql`
- Modify: `measure.sh`

**Interfaces:**
- 시드 파일: 표준입력으로 `psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q -At`. 출력은 `slug|글자수|응답JSON바이트` 세 줄(`measure-l`·`measure-m`·`measure-s` 순)과 `menus|전체|뿌리` 한 줄.
- 하네스(`measure()` 의 코어 데우기, `settings` 삽입 바로 뒤): `LOAD_PROFILE` 이 있으면 시드를 적용하고 출력을 `PUBLIC_SEED` 에 담아 `run.log` 에 남긴다. 데우기 뒤(6단계 유휴 전)에 `preflight "$LOAD_LIST" gt 12`, `preflight "$LOAD_ONE" eq "$want"`(`want` 는 `PUBLIC_SEED` 에서 `measure-<크기>` 줄의 셋째 칸).
- `preflight <경로> <eq|gt> <기준>`: 앱에서 한 번 받아(`wget -q` 실패면 `hf`) 응답 바이트를 `size_ok` 로 본다. 어긋나면 `hf`(exit 2).

- [ ] **Step 1: 시드 파일을 쓴다.** 본문 단위(`t`)는 약 300자, 허용 요소만·큰따옴표 속성·개행 없음이다. 값은 모두 가짜다.

```sql
-- 1-C 끝 메모리 측정의 공개 시드(스펙 docs/superpowers/specs/2026-12-03-phase1c-end-measure-design.md 3절).
-- 일회용 측정 DB 에만 넣는다. 본문 단위는 RichText.clean 의 고정점이어야 한다(허용 요소만, 속성은 큰따옴표, 개행 없음).
INSERT INTO pages (slug, title, body_html, status)
SELECT s.slug, '측정 페이지 ' || s.sz, repeat(u.t, s.n / length(u.t)), 'published'
FROM (SELECT '<h2>소제목 가나다</h2><p>가나다라마바사아자차카타파하 가나다라마바사아자차카타파하 <strong>굵은 글</strong> 가나다라마바사아자차카타파하 <a href="/measure-s">내부 링크</a> 가나다라마바사아자차카타파하.</p><p>가나다라마바사아자차카타파하 <em>기울인 글</em> 가나다라마바사아자차카타파하 가나다라마바사아자차카타파하 가나다라마바사아자차카타파하.</p><ul><li>첫째 항목 가나다라마바사</li><li>둘째 항목 가나다라마바사</li><li>셋째 항목 가나다라마바사</li></ul>' AS t) u,
     (VALUES ('measure-s', 's', 2000), ('measure-m', 'm', 20000), ('measure-l', 'l', 190000)) AS s(slug, sz, n);

-- 메뉴: 상한 100개 = 뿌리 10 × 하위 9(1-C4 스펙 4절)
WITH roots AS (
    INSERT INTO menus (title, url, sort_order)
    SELECT '메뉴 ' || g.n, '/measure-s', g.n FROM generate_series(1, 10) AS g(n)
    RETURNING id, sort_order
)
INSERT INTO menus (title, url, parent_id, sort_order)
SELECT '하위 ' || r.sort_order || '-' || c.n,
       CASE WHEN c.n % 2 = 0 THEN '/measure-m' ELSE 'https://example.test/measure/' || c.n END,
       r.id, c.n
FROM roots r, generate_series(1, 9) AS c(n);

-- 하네스가 읽는 줄: slug|글자 수|응답 JSON 바이트(본문의 " 는 \" 로 센다), menus|전체|뿌리
SELECT slug || '|' || length(body_html) || '|'
    || octet_length('{"slug":"' || slug || '","title":"' || title || '","body_html":"' || replace(body_html, '"', '\"') || '"}')
FROM pages WHERE slug LIKE 'measure-%' ORDER BY slug;
SELECT 'menus|' || count(*) || '|' || count(*) FILTER (WHERE parent_id IS NULL) FROM menus;
```
이 SQL 은 **구현 때 첫 실행에서 확인한다**(문법·CHECK 통과·`\"` 이스케이프). 어긋나면 파일을 고치고 이 Step 으로 돌아온다 — 시드 크기를 낮춰 맞추지 않는다(본문 상한 200,000자 안인 것은 CHECK 가 본다).

- [ ] **Step 2: 하네스 연결.** `measure.sh` 의 `wait_for`·`run_ab` 근처(실행부)에 `preflight` 를 더한다.

```bash
# preflight <경로> <eq|gt> <기준>: 부하 앞 점검(스펙 2절). 한 번 받아 200 과 응답 바이트를 본다 — 시드 오류가 제품 FAIL 로 읽히지 않게 hf 로 멈춘다.
preflight() {
	local n
	n=$(docker run --rm --platform "$PLATFORM" --network "$NET" -e U="http://$APP:8080$1" "$HTTPD" sh -c 'wget -q -O /tmp/b "$U" && wc -c </tmp/b') \
		|| hf "부하 앞 점검: $1 이 200 이 아니다"
	n=${n//[[:space:]]/}
	size_ok "$2" "$n" "$3" || hf "부하 앞 점검: $1 응답 ${n:-없음}바이트 ($2 $3 이어야 한다)"
	log "점검 $1: ${n}바이트 ($2 $3)"
}
```
`measure()` 의 코어 데우기 분기(`INSERT INTO settings …` 다음)에 시드를, 데우기 `docker run … wget` 뒤에 점검을 더한다. `local` 목록에 `PUBLIC_SEED want` 를 더한다.

```bash
		if [ -n "${LOAD_PROFILE:-}" ]; then
			PUBLIC_SEED=$(docker exec -i "$DB" psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q -At <"$ROOT/scripts/measure-public-seed.sql") \
				|| hf "공개 시드 적용"
			log "공개 시드 $LOAD_PROFILE (slug|글자수|응답바이트, menus|전체|뿌리): $(printf '%s' "$PUBLIC_SEED" | tr '\n' ' ')"
		fi
```
```bash
		if [ -n "${LOAD_PROFILE:-}" ]; then
			want=$(printf '%s\n' "$PUBLIC_SEED" | awk -F'|' -v s="measure-${LOAD_PROFILE#public-}" '$1 == s { print $3 }')
			preflight "$LOAD_LIST" gt 12   # {"items":[]} = 12바이트보다 커야 메뉴가 들어 있다
			preflight "$LOAD_ONE" eq "$want"
		fi
```
(두 번째 블록은 코어 분기의 데우기 `docker run … || log "데우기 중 오류"` 바로 뒤, `fi` 안.) `docs/measure-lightsail.md` 「다시 재기」 블록에는 Task 9 에서 예시를 적는다.

- [ ] **Step 3: 스모크 — 시드·점검·swap 최고가 도는지(결과는 버린다).** 한 회차: S5, 프로필 `s`, 라벨 `smoke-pub`.

```bash
SWAP_MIB_OVERRIDE=900 LOAD_PROFILE=public-s TARGET=core JAR="$PWD/src/back/target/ondolith-j-0.0.1-SNAPSHOT.jar" LABEL=smoke-pub ./measure.sh S5 1; echo "exit=$?"
```
(Task 3 Step 6 에서 override 를 쓰지 않기로 했으면 그 변수를 뺀다. S5 는 어차피 무시한다.)
Expected: `exit=0`, `results/smoke-pub/S5-1/run.log` 에 `공개 시드 public-s …` 줄(세 `measure-*` 줄과 `menus|100|10`)과 `점검 /api/menus: …바이트 (gt 12)`·`점검 /api/pages/measure-s: N바이트 (eq N)` 두 줄. `summary.txt` 여섯째 줄 `앱swap최고(MiB)=…`(S5 는 swap 이 없어 `0.0` 이거나 `읽지 못함` 이다 — 어느 쪽인지 기록). 실패 사유별 처리:
  - `exit=2` 이고 `점검 … 바이트 (eq …)`: 크기가 다르다 = 본문이 `clean` 의 고정점이 아니거나 JSON 식이 다르다(스펙 3절 「구현 때 확인」). 응답을 받아 `body_html` 을 시드 값과 비교해 어느 쪽인지 가른 뒤 시드(단위)나 식을 고친다. **기준(`eq`)을 `gt` 로 풀지 않는다.**
  - `exit=2`, `공개 시드 적용`: SQL 오류 — 출력의 `psql` 메시지를 본다.
  - `exit=1`: 판정 FAIL 이다 — 스모크라도 사유를 읽고 5절로 간다.

- [ ] **Step 4: 변이 — 점검이 정말 거르는지.** 시드를 백업해 두고 `<h2>` 를 허용 밖 `<div>` 로 임시로 바꾼 뒤 Step 3 과 같은 명령을 돈다(라벨은 `smoke-pub-mut`).

```bash
SEED_BAK=$(mktemp -d); cp scripts/measure-public-seed.sql "$SEED_BAK/"
sed -i '' 's|<h2>소제목 가나다</h2>|<div>소제목 가나다</div>|' scripts/measure-public-seed.sql
SWAP_MIB_OVERRIDE=900 LOAD_PROFILE=public-s TARGET=core JAR="$PWD/src/back/target/ondolith-j-0.0.1-SNAPSHOT.jar" LABEL=smoke-pub-mut ./measure.sh S5 1; echo "exit=$?"
cp "$SEED_BAK/measure-public-seed.sql" scripts/measure-public-seed.sql && rm -rf "$SEED_BAK"
```
Expected: `exit=2`, 메시지 `하네스 실패: 부하 앞 점검: /api/pages/measure-s 응답 …바이트 (eq …)`. 시드를 되돌린 뒤(`diff` 로 확인) Step 3 을 다시 돌려 `exit=0` 을 본다.

- [ ] **Step 5: 스모크 결과를 버리고 정리한다.**

```bash
rm -rf results/smoke-pub results/smoke-pub-mut; ./measure.sh clean; docker ps -a --format '{{.Names}}' | grep '^bench-' || echo "bench-* 없음"
```
Expected: `정리 완료`, `bench-* 없음`.

---

## Task 5: 하네스 변경 전체 시험과 커밋

**Files:** Task 1·2·4 의 `measure.sh`·`tests/measure.test.sh`·`scripts/measure-public-seed.sql`

- [ ] **Step 1: 셸 시험 전체와 공개 점검.**

```bash
nice -n 19 bash -c 'for t in tests/*.test.sh; do bash "$t" || exit 1; done'; echo "exit=$?"
bash scripts/check-public.sh measure.sh tests/measure.test.sh scripts/measure-public-seed.sql; echo "check-public exit=$?"
```
Expected: 각 파일의 마지막 줄 `실패 0`(check-public 17·html-sinks 42·measure 206+3·pre-commit 4·summarize 17 꼴 — measure 만 늘어난다), `exit=0`, `check-public exit=0`. 숫자를 완료 보고에 그대로 적는다.

- [ ] **Step 2: 기존 경로 불변 확인** — 프로필 없는 코어 회차의 `finish` 앞 다섯 줄과 `summarize.sh` 표가 그대로인 것은 시험이 고정한다(Task 2). 프로필 없는 `measure()` 가 시드·점검을 건드리지 않는 것은 `LOAD_PROFILE` 조건 블록이 둘뿐임을 코드로 읽어 확인한다(`grep -n LOAD_PROFILE measure.sh`).

- [ ] **Step 3: 커밋(하네스만, 문서·결과 없음).**

```bash
git add measure.sh tests/measure.test.sh scripts/measure-public-seed.sql
git commit -m "측정: 공개 부하 프로필(LOAD_PROFILE)·시드·부하 앞 점검, 앱 swap 최고 기록" -m "Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
git log --oneline -3
```
Expected: 커밋 하나. 이 뒤로 측정 중 하네스를 고치면 스펙 5절 「하네스 결함」이다.

---

## Task 6: Phase A — S5·S6·S7 짝 18회 (스펙 1.1)

**Files:** `results/bench-1c/`, `results/core-1c/`(새, 커밋은 Task 8)

한 번에 하나, 호스트에서 다른 무거운 작업 없이. bash 에서 돈다(zsh 아님). 쌍 안 순서는 쌍마다 뒤집는다(측정 앱→코어, 코어→측정 앱, 측정 앱→코어).

- [ ] **Step 1: 함수 준비와 시작 기록.**

```bash
CORE_JAR="$PWD/src/back/target/ondolith-j-0.0.1-SNAPSHOT.jar"
# Task 3 Step 6 에서 SwapFree < 1024 MiB 로 정한 경우에만 실행한다(이상이면 이 줄을 건너뛴다 — 세션 내내 같게)
export SWAP_MIB_OVERRIDE=900
pair() { # <시나리오> <회차> <첫째 bench|core> — 하네스 실패(exit 2)면 2, 그 밖(통과·판정 FAIL)은 0
	local s=$1 i=$2 t
	for t in $3 $([ "$3" = bench ] && echo core || echo bench); do
		if [ "$t" = bench ]; then LABEL=bench-1c ./measure.sh "$s" "$i"
		else TARGET=core JAR="$CORE_JAR" LABEL=core-1c ./measure.sh "$s" "$i"; fi
		[ $? -eq 2 ] && return 2
	done
	return 0
}
group() { local s=$1 i f; for i in 1 2 3; do if [ $((i % 2)) -eq 1 ]; then f=bench; else f=core; fi; pair "$s" "$i" "$f" || return 2; done; }
uptime
```
시작 시각과 `uptime` 을 기록한다.

- [ ] **Step 2: S5 그룹.**

```bash
group S5; echo "group rc=$?"
bash scripts/summarize.sh results/bench-1c; bash scripts/summarize.sh results/core-1c
```
Expected: `group rc=0`(rc=2 면 **멈추고 보고** — 하네스 결함), 두 표에 S5 3회. 통과 수는 나온 그대로 기록한다. 코어 FAIL 이 있으면 그 그룹은 이미 3회를 다 돌았다 — **여기서 멈추고 주 세션에 보고**(스펙 5절). 측정 앱 FAIL 은 기록하고 계속한다.

- [ ] **Step 3: S6 그룹, S7 그룹**(Step 2 가 코어 FAIL 없이 끝났을 때만, 그룹마다 같은 점검).

```bash
group S6; echo "group rc=$?"; bash scripts/summarize.sh results/bench-1c; bash scripts/summarize.sh results/core-1c
group S7; echo "group rc=$?"; bash scripts/summarize.sh results/bench-1c; bash scripts/summarize.sh results/core-1c
```
Expected: 같음. 각 회차 `summary.txt` 의 `swap허용(MiB)` 이 티어 512 회차(S6·S7)에서 모두 같은지 본다(```grep -h 'swap허용' results/*-1c/S[67]-*/summary.txt | sort | uniq -c```, 한 종류여야 한다). 달라졌으면 하네스 결함 갈래.

- [ ] **Step 4: 끝 기록.** `uptime`, 끝 시각, 총 회차 수(18)를 적는다. Phase B 로 가기 전에 `./measure.sh clean` 은 필요 없다(회차마다 하네스가 정리한다) — `docker ps -a | grep bench-` 만 읽어 본다.

---

## Task 7: Phase B — 공개 프로필 15회 (스펙 1.2)

**Files:** `results/core-1c-pub-s/`·`-m/`·`-l/`(새, 커밋은 Task 8)

Task 6 이 끝난 같은 세션에서 잇는다. 크기 순서는 반복마다 돌린다(1회: s m l, 2회: m l s, 3회: l s m).

- [ ] **Step 1: 함수.**

```bash
pub() { # <크기 s|m|l> <시나리오> <회차> — 하네스 실패면 2, 그 밖 0
	LOAD_PROFILE=public-$1 TARGET=core JAR="$CORE_JAR" LABEL=core-1c-pub-$1 ./measure.sh "$2" "$3"
	[ $? -eq 2 ] && return 2; return 0
}
```

- [ ] **Step 2: S5 사다리 9회.**

```bash
stop=0
for o in "1 s m l" "2 m l s" "3 l s m"; do
	set -- $o; i=$1; shift
	for z in "$@"; do pub "$z" S5 "$i"; [ $? -eq 2 ] && { stop=2; break 2; }; done
done
echo "stop=$stop"
for z in s m l; do bash scripts/summarize.sh results/core-1c-pub-$z; done
```
Expected: `stop=0`(2 면 **멈추고 보고** — 하네스 결함). 9회 모두 `summary.txt` 가 있다. 각 회차의 `run.log` 에 시드 줄·점검 줄이 있고 `점검 … (eq N)` 의 N 이 이어지는 `ab-one.txt` 의 `Document Length` 와 같다(`grep -h 'Document Length' results/core-1c-pub-*/S5-*/ab-one.txt`). **FAIL 이 있으면 S5 의 9회를 마저 돌린 뒤 멈추고 보고**(스펙 5절). 시간이 아주 오래 걸리면(첫 `l` 회차를 보고 판단) `AB_N` 을 줄이지 않고 보고한다.

- [ ] **Step 3: 최악 본문 S6·S7 각 3회**(Step 2 가 코어 FAIL 없이 끝났을 때만).

```bash
for i in 1 2 3; do pub l S6 "$i"; [ $? -eq 2 ] && { echo "하네스 실패"; break; }; done
for i in 1 2 3; do pub l S7 "$i"; [ $? -eq 2 ] && { echo "하네스 실패"; break; }; done
bash scripts/summarize.sh results/core-1c-pub-l
```
Expected: 회차마다 `summary.txt` 첫 줄 `판정=PASS` 또는 `FAIL:…`. `l` 이 FAIL 이면 그 시나리오의 3회를 다 돈 뒤 **조건부 진단**(스펙 1.2): 같은 시나리오에서 `m` 을 3회 더 돈다(`pub m S6 1` … — 결과는 `core-1c-pub-m/S6-*`·`S7-*`). 이 진단까지만 하고 멈춰 보고한다.

- [ ] **Step 4: 정리.**

```bash
./measure.sh clean; docker ps -a --format '{{.Names}}' | grep '^bench-' || echo "bench-* 없음"; uptime
```
Expected: `정리 완료`, `bench-* 없음`. 끝 시각·`uptime`·총 회차 수(15, 진단 포함 시 +최대 6)를 기록한다.

---

## Task 8: 결과 훑기, 표 만들기, 결과 커밋 (스펙 4절 「결과 원본」)

**Files:** `results/bench-1c/`, `results/core-1c/`, `results/core-1c-pub-s|m|l/`, `results/env.txt`(바뀌었다면)

- [ ] **Step 1: 원본을 눈으로 훑는다.** 폴더마다 `run.log`·`app-log-tail.txt`·`summary.txt` 를 읽고 절대 경로·실제 값·생성 비밀번호(하네스는 `[제거됨]` 으로 가린다)가 섞이지 않았는지 본다. `ab-*.txt`·`samples-*.txt` 는 숫자뿐이라 `grep -n '/Users' -r results/<라벨>` 로 갈음한다.

```bash
grep -rln 'Using generated security passwor[d]: [^[]' results/bench-1c results/core-1c results/core-1c-pub-* ; echo "생성 비밀번호 검사 끝(출력 없으면 정상)"
bash scripts/check-public.sh $(find results/bench-1c results/core-1c results/core-1c-pub-s results/core-1c-pub-m results/core-1c-pub-l results/env.txt -type f); echo "exit=$?"
```
Expected: 출력 없음·`exit=0`. 위반이 있으면 그 파일을 고쳐 가린 뒤 다시(원본을 지워 숨기지 않고 가린 사실을 결과 문서에 적는다).

- [ ] **Step 2: 표 재료를 뽑는다**(모두 `results/` 의 값에서, 손으로 옮기지 않고 명령 출력을 쓴다).

```bash
for l in bench-1c core-1c core-1c-pub-s core-1c-pub-m core-1c-pub-l; do echo "== $l"; bash scripts/summarize.sh results/$l; done
grep -H '앱swap최고' results/*-1c/S*/summary.txt results/core-1c-pub-*/S*/summary.txt
# m-1: 크기별 단건 칸 처리량·응답 바이트·1000/처리량, 목록 칸(/api/menus)은 대조
for z in s m l; do for f in results/core-1c-pub-$z/S5-*/ab-one.txt; do awk -v f="$f" '/^Document Length/ {d=$3} /^Requests per second/ {r=$4} END {printf "%s 바이트=%s req/s=%s ms/건=%.2f\n", f, d, r, 1000/r}' "$f"; done; done
for z in s m l; do for f in results/core-1c-pub-$z/S5-*/ab-list.txt; do awk -v f="$f" '/^Document Length/ {d=$3} /^Requests per second/ {r=$4} END {printf "%s 바이트=%s req/s=%s ms/건=%.2f\n", f, d, r, 1000/r}' "$f"; done; done
grep -h '공개 시드' results/core-1c-pub-s/S5-1/run.log results/core-1c-pub-l/S5-1/run.log
```
Expected: 시나리오별 표(S5·S6·S7 × 측정 앱·코어), 코어 짝의 swap 최고, 크기별 `ms/건`. 요소 수(시드 단위): `<h2>`1·`<p>`2·`<strong>`1·`<em>`1·`<a>`1·`<ul>`1·`<li>`3 = 요소 10개/단위(결과 문서에 적는다).

- [ ] **Step 3: 앱 로그의 경고를 훑는다.** 공개 프로필 회차의 `app-log-tail.txt` 에 `WARN`·`ERROR`·`OutOfMemoryError` 가 있는지(```grep -c 'OutOfMemoryError\|ERROR' results/core-1c-pub-*/S*/app-log-tail.txt```) 본다. 있으면 어느 회차·어느 줄인지 결과 문서에 적는다.

- [ ] **Step 4: 하네스 결함으로 버린 회차가 있었다면** 그 폴더가 남아 있지 않은지 확인하고(없어야 한다) 버린 사유를 결과 문서에 쓸 메모로 둔다.

- [ ] **Step 5: 결과 커밋.**

```bash
git add results/bench-1c results/core-1c results/core-1c-pub-s results/core-1c-pub-m results/core-1c-pub-l
git status --short results/env.txt && git add results/env.txt   # 바뀐 경우만
git commit -m "측정: 1-C 끝 코어 jar 결과 원본 — 짝 18회·공개 프로필 15회" -m "Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
```
Expected: 커밋 하나. 이 커밋 시점에 `git diff 1704bd9 -- src/ bench/` 가 비어 있다.

---

## Task 9: 문서, 공개 점검, PR 메모 (스펙 5·7절)

**Files:**
- Modify: `docs/measure-lightsail.md`, `docs/decisions.md`

- [ ] **Step 1: `docs/measure-lightsail.md` 에 새 소절** `## Phase 1-C 끝 코어 jar 측정 (<오늘 날짜>)` 를 「Phase 1-C3 코어 jar 사진 측정」 뒤, 「읽는 법과 한계」 앞에 쓴다. 내용(모두 Task 6~8 의 명령 출력 값):
  - 조건 표: 커밋 해시(`src/` 가 `1704bd9` 와 같음)·코어 jar SHA-256·측정 앱 jar SHA-256·이미지 다이제스트(고정, 변화 없음)·Docker 판·swap 조건(`SWAP_MIB_OVERRIDE` 여부와 시작 `SwapFree`)·호스트 부하(`uptime` 시작/끝)·쌍 순서.
  - **(a) 짝 표**: S5·S6·S7 × {측정 앱, 코어}: 기동·앱 유휴·cgroup 최고·DB 유휴·판정·앱 swap 최고(최소–최대). 읽는 법을 문장으로: S5 의 코어−측정 앱 차이(앱 유휴 최솟값끼리·최댓값끼리, cgroup 최고)와 1-B 의 36.3/26.6·31.9 MiB 를 나란히 두되 **「세션·swap 조건·DB 판이 달라 원인으로 읽지 않는다」**. S6·S7 은 생존만, swap 최고는 기록만.
  - 공개 프로필 회차의 앱 유휴는 **공개 경로를 데운 뒤**(페이지·메뉴 첫 호출의 클래스 로딩 포함)의 값이라 (a) 의 S 회차 유휴와 나란히 두지 않는다.
  - **(b) 공개 프로필 표**: S5 × s·m·l, S6·S7 × l — 판정·앱 유휴·cgroup 최고·부하 중 앱 최고(표본)·swap 최고·처리량 목록(`/api/menus`)·단건·응답 바이트·점검 바이트.
  - **(c) m-1 표·문장**: 크기별 `1000/처리량`(ms, 3회 최소–최대)·응답 바이트·같은 회차 `/api/menus` 대조. 문장은 「본문 +N자에서 요청 한 건 +M ms. **`clean` 의 상한이다** — DB 읽기·Jackson·전송·`ab` 클라이언트가 섞였고 앱 CPU 포화는 재지 않았다」. p50·p99 는 원본에 있다고만 쓴다. 시드 단위의 요소 수(10)와 「대표값은 임의다」를 적는다.
  - **미실행 줄**: 실제 Lightsail, 사진 서빙, `s`·`m` 의 S6·S7(조건부 진단을 했다면 그 결과), `ab -c 1`, 서버 안 `clean`, 프런트 묶음.
  - FAIL·버린 회차가 있었으면 그 사유와 처리(스펙 5절)를 숨기지 않고 쓴다. 판정은 「N/M 통과」로 적고 **512MB 근거가 아니다·D-4 는 계속 보류한다**를 유지한다.
  - 「조건」 표 부하 도구 행 끝과 「다시 재기」 블록에 `LOAD_PROFILE=public-l TARGET=core JAR=… LABEL=… ./measure.sh S5 1` 예와 시드 파일(`scripts/measure-public-seed.sql`) 소개, 저장소 구성 표에 한 줄.
  - 「마지막 jar — 유휴 S6·S7」 끝의 `**1-C 끝(1-C4 뒤) 전체 측정은 따로 남는다.**` 줄은 지우지 않고 뒤에 `→ <오늘 날짜>에 아래 절에서 했다` 만 덧붙인다(역사 보존).
  - 「결론」 에는 **모두 통과**이고 측정 범위 안에서 말할 수 있을 때만 한 줄을 더한다(FAIL 이 있으면 그 사실). 기존 결론 문장은 고치지 않는다.

- [ ] **Step 2: `docs/decisions.md`.** 파일 끝에 `## 1-C 끝 메모리 측정 결과 (<오늘 날짜>)` 를 쓴다: 한 일(스펙·계획 경로, 하네스 변경 커밋 해시), 결과 요약(표는 측정 문서를 가리킨다), **정한 것 표**(스펙 7절의 결정 1~11 과 구현 중 바뀐 것 — 「역할 에이전트 결정 — 사용자 확인 전」 그대로), 사용자에게 물을 것(스펙 7절 1~4), 확인 못 한 것, 시험 숫자(셸 전체, 실행하지 않은 백엔드·프런트는 「미실행 — `src/` 불변」). 기존 줄은 **고치지 않고 뒤에 이어 쓴다**:
  - 1-C1 최종 검토 Minor 표의 `m-1 …` 행: 갈 곳 칸 끝에 `→ <날짜> 결과 절에서 상한으로 쟀다(clean 몫은 가르지 못함)`
  - 「1-C 끝 메모리 측정, 1-C1 m-1 | … **미실행**」 행(1-C4 「넘어온 것의 처리」)과 「실제 Lightsail, 1-C 끝 메모리 측정(**미실행** …)」 줄: 같은 식으로 결과 절을 가리킨다
  - 「마지막 jar」 결정 줄의 `**1-C 끝(1-C4 뒤) 전체 측정은 따로 남는다.**` 뒤에 결과 절을 가리킨다.
  - 결과가 FAIL·보류면 위 줄들은 「했다」가 아니라 「했고 사용자 질문 중」으로 쓴다.

- [ ] **Step 3: 공개 점검과 시험 숫자.**

```bash
bash scripts/check-public.sh docs/measure-lightsail.md docs/decisions.md docs/superpowers/specs/2026-12-03-phase1c-end-measure-design.md docs/superpowers/plans/2026-12-03-phase1c-end-measure.md; echo "exit=$?"
nice -n 19 bash -c 'for t in tests/*.test.sh; do bash "$t" || exit 1; done'; echo "exit=$?"
git config user.email; git status --short
```
Expected: `exit=0` 둘, 이메일은 `…@users.noreply.github.com`, 작업 트리에 문서 두 파일 변경뿐. 백엔드·프런트 시험은 `src/` 가 불변이라 **미실행**(이유와 함께 보고). 임시 파일(`mktemp` 폴더, 시드 백업)이 남지 않았는지 확인해 지운다.

- [ ] **Step 4: 커밋.**

```bash
git add docs/measure-lightsail.md docs/decisions.md
git commit -m "문서: 1-C 끝 메모리 측정 결과와 결정 기록" -m "Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
```

- [ ] **Step 5: PR 메모(초안만 — push·PR 은 사용자 승인 뒤).** 한국어로 다음을 쓴다: 무엇을 했나(하네스 변경 한 줄, 짝 18 + 공개 15 회차), 결과 한 문단(PASS/FAIL 개수, 증가폭은 기록이고 원인 아님, m-1 은 상한), **사용자 확인 요청**(스펙 7절 질문, FAIL 이면 선택지), 확인 못 한 것(실제 Lightsail·사진 서빙·CPU 포화·서버 안 `clean`·Linux CI 아님), 시험 숫자. 본문 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`.

---

## 스펙 대조표

| 스펙 | Task |
|---|---|
| 1.1 짝 18회·쌍 순서·읽는 법 | 6, 9 |
| 1.2 공개 프로필·배치 15회·조건부 진단 | 1·4(하네스), 7 |
| 1.3 m-1 처리량 차이·상한 문장 | 8 Step 2, 9 |
| 1.4 판정 — 기존 그대로, 기록 항목 | 6·7(summary), 9 |
| 2 하네스 변경 | 1·2·4·5 |
| 3 시드 | 4 |
| 4 조건·제약(Docker·swap·이미지·jar·결과) | 3, 6~8 |
| 5 결과 갈래 | 6·7 의 「멈추고 보고」, 9 |
| 6 위험·미실행 | 7·9 |
| 7 결정·질문 | 9 |
