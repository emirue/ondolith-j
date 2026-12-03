# 1-C 끝 메모리 측정 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Phase 1-C(1-C1~1-C4)가 모두 머지된 코어 jar 의 메모리를 1-B 와 같은 방법으로 다시 잰다(S5·S6·S7, 측정 앱 ↔ 코어 번갈아 3쌍). 이번에 처음으로 부하 경로에 공개 `GET /api/menus`·`GET /api/pages/{slug}` 를 넣어(본문 세 크기) 앱이 살아남는지와 m-1(공개 조회의 `clean` 시간의 상한)을 본다. 결과를 `docs/measure-lightsail.md`·`docs/decisions.md` 에 적는다. 돌리지 않은 것은 「미실행」이다. 측정 33회 **앞에** Docker 익명 볼륨 누수를 먼저 막는다(Task 0, 커밋을 따로).

**Architecture:**
- 하네스 변경은 작다: `LOAD_PROFILE`(코어의 부하 경로만 공개 경로로), 시드(생성기 `scripts/measure-public-seed.java` + 생성물 SQL), 부하 앞 점검(`size_gt` — 200 + 응답 크기 하한), `memory.swap.peak` 기록. 앞서 Task 0 이 `cleanup` 의 `docker rm -f` → `-fv`(와 E2E 한 줄)를 따로 커밋한다. `judge`·`scenario`·`AB_N`·`run_ab`·`summarize.sh`·`bench/` 는 그대로다(`judge` 는 시험 단언만 더한다).
- 시나리오 ID 는 늘리지 않는다 — 공개 프로필은 S5·S6·S7 의 자원에 `LOAD_PROFILE` 만 더한 코어 회차다. 결과는 `LABEL` 로 가른다.
- 측정은 하네스 변경 커밋 뒤 한 세션에서 이어서 돈다: 짝 18회(Phase A) → 공개 프로필 15회(Phase B). **swap 허용치는 그룹 시작마다** VM `SwapFree` 를 다시 읽어 정한다. 결과 원본은 눈으로 훑은 뒤 커밋한다.

**Tech Stack:** bash, Docker(linux/arm64), `ab`(`httpd:2.4-alpine` 고정 다이제스트), PostgreSQL 18(고정), JRE Temurin 25(고정), Maven Wrapper(코어 jar 빌드).

**Spec:** `docs/superpowers/specs/2026-12-03-phase1c-end-measure-design.md` — 결정 1~15(「역할 에이전트 결정 — 사용자 확인 전」)가 기준이다. 스펙 7절의 「사용자에게 물을 사안」은 지금 묻지 않고 기본값으로 진행하며 **최종 보고에 넣는다**. 표(1.4 판정, 2 하네스 변경, 5 결과 갈래)는 베끼지 않고 절 번호로 가리킨다.

## Global Constraints

- 저장소는 PUBLIC 이다. 실제 메일·사용자 홈 아래 절대 경로·토큰·생성 비밀번호를 쓰지 않는다(경로는 저장소 상대 또는 `~/…`). 시험·시드 값은 누가 봐도 가짜로(`example.test`, `measure-only-0000`). `results/` 원본은 **눈으로 훑은 뒤** 커밋한다.
- TDD. 하네스의 순수 함수(`target_paths`·`size_gt`·`finish`·`cleanup` 의 인자)는 실패하는 셸 시험을 먼저 보고(Red) 구현한 뒤(Green) 변이로 한 번 더 깨 본다. 단언 완화·skip 금지. Docker 가 필요한 부분(시드 적용·부하 앞 점검·`memory.swap.peak` 읽기)은 셸 시험이 없고 스모크 회차와 변이로 확인한다.
- **무거운 작업은 한 번에 하나만.** 호스트 명령은 `nice -n 19`(하네스는 스스로 다시 실행), Java 는 `mise x --`, 빌드 컨테이너는 `--cpus=2`. 측정 중 시험·E2E·브라우저·서브에이전트 병렬을 하지 않는다. 오래 걸리면 백그라운드로 돌리고 끝을 기다린다.
- **Docker 규칙**: 남의 컨테이너·이미지·볼륨·Docker 설정을 건드리지 않는다. 만드는 것은 `bench-*`(Task 4 일회 대조는 `seedcheck-*`)뿐이고 끝나면 `./measure.sh clean` 만 쓴다. 컨테이너는 `docker rm -fv` 로 지운다(Task 0 — 익명 볼륨 누수). 이 맥에 이미 있는 `dangling=true` 볼륨(약 913개, 출처 미상)은 **지우지 않는다**(`volume rm`·`prune` 금지). 새 이미지 태그를 받지 않는다(고정 다이제스트만).
- **AWS 자원 금지, 실제 Lightsail 미실행.** `bench/` 를 건드리지 않는다. 측정 대상 코드도 그대로다: `git diff 1704bd9 -- bench/ src/back` 이 비어야 한다. `src/` 전체는 비지 않는다 — Task 0 이 `src/front/e2e/stack.ts` 한 줄만 바꾼다(`git diff --stat 1704bd9 -- src/` 가 그 파일 하나여야 한다).
- **판정식·시드 크기·`AB_N`·동시성·swap 허용·부하 앞 점검의 하한을 고쳐 초록으로 만들지 않는다.** FAIL 은 결과다(스펙 5절). 그룹 시작 때 규칙대로(1024 미만이면 900) 정하는 swap 허용치는 고친 것이 아니다. **S6·S7 의 `l` 이 FAIL 이면 제품 사안(공개 익명 요청으로 서버를 죽일 수 있음)이다 — 멈추고 주 세션에 보고한다.** 사용자에게 묻는 갈래는 「멈추고 주 세션에 보고」한다.
- push·PR·GitHub 설정 변경은 사용자 승인 후에만. 이 계획의 「PR 메모」는 초안만 쓴다.
- 커밋 메시지는 한국어, 끝에 `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`. 시험 명령(셸): `for t in tests/*.test.sh; do bash "$t" || exit 1; done`. 임시 파일은 `mktemp -d` 폴더에만 두고 끝나면 지운다.
- 이전 결과(1-B·1-C3)와는 세션이 달라 **차이를 원인으로 읽지 않는다.** 같은 세션 쌍만 차이를 말한다.

## Review Focus

1. 공개 프로필이 **기존 S 경로·판정·요약 줄을 바꾸지 않는가** — 프로필이 없을 때 `target_paths` 가 그대로이고, `finish` 의 앞 다섯 줄과 `summarize.sh` 표가 그대로인가(시험이 고정).
2. 부하 앞 점검이 **정말 시드 오류를 거르되 정확한 바이트 식에 기대지 않는가** — 단건 하한(본문 바이트의 90%)·목록 하한(제목 바이트 합)·200 이고, 변이(`measure-s` 의 `<p>` → `<script>`)로 exit 2 를 본다. 점검이 없는 채 404 가 제품 FAIL 로 읽히는 길이 없는가. 하한이 못 잡는 작은 고정점 이탈은 생성기 단언과 Task 4 Step 4 의 일회 대조(`jsonb` 비교 `t` 세 번)가 잡는가.
3. **FAIL 을 숨기지 않았는가** — 결과 문서가 모든 회차(실패·버린 회차 사유 포함)를 적고, 기준을 고치지 않았는가. 측정 앱 FAIL 이 코어 판정을 가르지 않았는가. `judge` 가 `Non-2xx` 를 FAIL 로 보는 단언(Task 1)이 있고 변이로 깨지는가.
4. **swap 조건**이 그룹마다 같은가 — 그룹(S5·S6·S7 × 측정 앱·코어 짝, Phase B 의 `l`·`m` 그룹)마다 `summary.txt` 의 `swap허용(MiB)` 이 한 종류이고, 그룹 시작 때 읽은 `SwapFree` 규칙(1024 미만 900)과 맞는가. 그룹 사이 값이 달라도 그룹 사이를 비교하지 않았는가.
5. 이전 결과와 나란히 둔 모든 문장에 「세션이 달라 원인으로 읽지 않는다」가 있는가. m-1 문장이 「`clean` 의 상한」이지 「`clean` 비용」이라고 쓰이지 않았는가. 시드 밀도가 임의이고 글자 수·노드 수가 함께 늘었다는 한계가 적혀 있는가.
6. **시드가 편집기 꼴·고정점인가** — 생성기 단언 통과, 재생성 `cmp` 일치, 요소 수·글자 수·파일 바이트가 결과 문서에 있고, 생성물에 가짜 값뿐인가(`check-public.sh`).
7. **Task 0 이 분리되어 있는가** — 하네스 변경 커밋(Task 5)과 나뉜 별도 커밋이고, 셸 단언(변이로 Red)·E2E 전후 새 볼륨 수(`>0` → `0`)·Testcontainers 기록이 있으며, 기존 볼륨을 지우지 않았는가.

---

## Task 0: Docker 익명 볼륨 누수 막기 — Task 1 보다 먼저, **커밋을 따로** (스펙 2.1절, 결정 15)

**Files:**
- Modify: `tests/measure.test.sh`, `measure.sh`(`cleanup` 한 줄), `src/front/e2e/stack.ts`(한 줄)

**배경(스펙 2.1절)**: `postgres:18-alpine` 은 `VOLUME /var/lib/postgresql` 을 선언한다(확인: `docker image inspect` 의 `Config.Volumes`). 컨테이너를 `docker rm -f NAME`(`-v` 없음)으로 지우면 익명 볼륨이 남는다. 두 자리: `measure.sh` 의 `cleanup`(`docker rm -f "$APP" "$DB" "$CLIENT"`)과 `src/front/e2e/stack.ts` 의 `finally`(`docker("rm", "-f", name)`). 이 맥에는 `dangling=true` 볼륨이 이미 약 913개다 — **기존 볼륨은 지우지 않는다**(`docker volume rm`·`prune` 금지). 이 Task 의 Docker 사용(E2E·백엔드 시험 한 클래스)은 개발 에이전트가 한다. 남의 컨테이너·볼륨은 건드리지 않는다. 무거운 작업은 한 번에 하나씩(셸 시험 → E2E → 백엔드 시험 순).

**셸 상태**: 에이전트 환경의 Bash 호출은 호출마다 새 셸이라 변수·함수가 이어지지 않는다. 아래 블록은 한 셸에서 이어 돈다고 가정했다. 호출을 나눌 때는 블록 맨 앞에 `G="${TMPDIR:-/tmp}/ondolith-t0"; mkdir -p "$G"` 를 다시 쓴다(`G` 가 비면 `"$G/e0"` 가 `/e0` 가 된다).

- [ ] **Step 1: 기준선(읽기만).**

```bash
git status --short; git branch --show-current
nice -n 19 bash tests/measure.test.sh | tail -2
G="${TMPDIR:-/tmp}/ondolith-t0"; mkdir -p "$G"; echo "$G"   # 이 Task 의 임시 파일 폴더 — 끝에 지운다
docker volume ls -qf dangling=true | wc -l
```
Expected: 브랜치 `feat/phase1c-end-measure`, `measure: 통과 189 / 실패 0`(2026-12-03 확인한 값. 다르면 이유를 먼저 본다), 볼륨 개수는 기록만 한다.

- [ ] **Step 2: Red(셸) — 시험을 먼저 쓴다.** `tests/measure.test.sh` 의 마지막 블록(`T=$(mktemp -d); mkdir -p "$T/results/S6-1"` 로 시작하는 블록) 안, 끝의 `rm -rf "$T"` **앞**에 더한다.

```bash
# --- cleanup: postgres 이미지는 VOLUME 을 선언한다 — -v 없이 지우면 익명 볼륨이 남는다(1-C 끝 측정 스펙 2.1절)
( APP=a DB=d CLIENT=c NET=n; unset CORE_DIR; docker() { echo "$*" >>"$T/dk"; }; cleanup )
chk "cleanup 은 컨테이너를 -v 로 지운다(익명 볼륨 누수 방지)" "rm -fv a d c" "$(sed -n 1p "$T/dk")"
```
```bash
nice -n 19 bash tests/measure.test.sh | tail -3
```
Expected(옳은 이유로 실패): `FAIL: cleanup 은 컨테이너를 -v 로 지운다(익명 볼륨 누수 방지) (기대 [rm -fv a d c], 실제 [rm -f a d c])`, 마지막 줄 `통과 189 / 실패 1`. 다른 이유(`$T` 미정의·빈 줄)로 실패하면 시험을 고친다.

- [ ] **Step 3: Green — 구현.** `measure.sh` 의 `cleanup` 한 줄만 바꾼다(`docker network rm` 은 그대로).

```bash
	docker rm -fv "$APP" "$DB" "$CLIENT" >/dev/null 2>&1; docker network rm "$NET" >/dev/null 2>&1
```
`cleanup` 위에 주석 한 줄: `# -v: postgres 이미지의 익명 볼륨(VOLUME /var/lib/postgresql)까지 지운다(스펙 2.1절)`.

```bash
nice -n 19 bash tests/measure.test.sh | tail -2
```
Expected: `통과 190 / 실패 0`. **변이**: `-fv` 를 `-f` 로 되돌리면 새 단언이 FAIL, 다시 `-fv` 로 하면 Green(되돌린 뒤 `실패 0` 확인).

- [ ] **Step 4: E2E 쪽 Red→Green(Docker, 개발 에이전트).** jar 를 만들고(Task 3 Step 3 과 같은 명령) E2E 의 **작은 spec 파일 하나**를 수정 전·후로 돌려 새 익명 볼륨 수를 센다.

```bash
(cd src/back && nice -n 19 mise x -- ./mvnw -q -B -DskipTests package)
docker volume ls -qf dangling=true | sort >"$G/e0"
(cd src/front && nice -n 19 npx playwright test e2e/<spec 파일 하나>)
docker volume ls -qf dangling=true | sort >"$G/e1"; comm -13 "$G/e0" "$G/e1" | wc -l
```
- **수정 전(Red)**: 새 볼륨 수가 **0 보다 크다**(보고된 약 19개는 E2E 전체 한 번의 값 — spec 하나는 그보다 적다). 0 이면 이 가정이 틀린 것이다 — **멈추고 보고**한다.
- 수정: `src/front/e2e/stack.ts` 의 `docker("rm", "-f", name);` → `docker("rm", "-fv", name);`(한 줄, 이 줄만).
- **수정 후(Green)**: 같은 명령을 다시 돌려 **0**. 0 이 아니면 새 볼륨마다 `docker volume inspect` 로 만든 시각·이름을 보고 이 시험의 것인지 가린다(남의 프로젝트가 같은 때 만든 것은 센 숫자에서 빼고 사유를 적는다). 어떤 볼륨도 지우지 않는다.
- `(cd src/front && nice -n 19 npm run typecheck)` 가 통과하는지 본다(한 글자 바꿨을 뿐이지만 확인).

- [ ] **Step 5: Testcontainers(백엔드 시험) — 재서 기록만, 고치지 않는다.** 확인하지 못한 사실이다.

```bash
docker volume ls -qf dangling=true | sort >"$G/t0"
(cd src/back && nice -n 19 mise x -- ./mvnw -q -B test -Dtest=MigrationTest)
# 거짓 음성 방지: 시험 직후에는 Testcontainers 의 컨테이너(와 Ryuk)가 아직 안 지워졌을 수 있고, 컨테이너에 붙은 볼륨은 dangling 이 아니라 0 으로 읽힌다.
# 라벨 컨테이너가 사라질 때까지 기다린 뒤에 센다. 라벨 이름(org.testcontainers)은 실행해서 확인한다 — 다르면 `docker inspect` 로 찾아 고친다.
docker ps -a --filter label=org.testcontainers --format '{{.Names}} {{.Image}}'   # 보이는 것(라벨이 맞는지)
for i in $(seq 1 30); do [ -z "$(docker ps -aq --filter label=org.testcontainers)" ] && break; sleep 2; done
docker ps -aq --filter label=org.testcontainers | wc -l   # 0 이어야 센다. 60초 뒤에도 남아 있으면 남의 것일 수 있다 — 건드리지 않고 그 사실을 기록(수는 신뢰하지 않는다)
docker volume ls -qf dangling=true | sort >"$G/t1"; comm -13 "$G/t0" "$G/t1" | wc -l
```
Expected: 시험 통과(숫자를 기록), 라벨 컨테이너 0 인 상태에서 새 볼륨 수를 **기록한다**(0 이든 아니든 — 라이브러리 동작이라 코드를 고치지 않는다). 0 보다 크면 최종 보고에 「Testcontainers 가 시험마다 익명 볼륨을 남긴다(클래스 하나당 N개)」로 적는다.

- [ ] **Step 6: 정리·공개 점검·커밋(하네스·E2E 한 줄만).**

```bash
rm -rf "$G"
bash scripts/check-public.sh measure.sh tests/measure.test.sh src/front/e2e/stack.ts; echo "check-public exit=$?"
git status --short
git add measure.sh tests/measure.test.sh src/front/e2e/stack.ts
git commit -m "측정: Docker 익명 볼륨이 남지 않게 docker rm -fv — 측정 cleanup·E2E stack" -m "Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
git log --oneline -2
```
Expected: `check-public exit=0`, 작업 트리에서 이 세 파일만 커밋(문서는 이미 커밋됨), 커밋 하나. 이 커밋은 Task 1 이후의 하네스 변경 커밋(Task 5)과 **나뉘어 있어야 한다**. `mise.toml` 의 `db` 작업 설명문(`docker rm -f ondolith-dev-db`)은 고치지 않고 최종 보고에 적는다.

---

## Task 1: `target_paths` 의 `LOAD_PROFILE`·`size_gt`, `judge` 의 Non-2xx 단언 — 셸 시험 먼저 (스펙 1.4·2절)

**Files:**
- Modify: `tests/measure.test.sh`, `measure.sh`

**Interfaces:**
- `target_paths`(순수 함수, `TARGET`·`LOAD_PROFILE` 환경변수를 읽는다)
  - `TARGET=core`, `LOAD_PROFILE` 없음·빈 값 → `/api/site /api/site /api/health`(지금 그대로)
  - `TARGET=core`, `LOAD_PROFILE=public-s|public-m|public-l` → `/api/site /api/menus /api/pages/measure-s|m|l`
  - 모르는 `LOAD_PROFILE`, `TARGET=bench`(또는 미지정)와 함께 준 `LOAD_PROFILE` → exit 1
  - `TARGET=bench`·프로필 없음 → 지금 그대로
- `size_gt <실제 바이트> <하한>`: 둘 다 숫자(`[0-9]+`)일 때만, 실제가 하한보다 **크면** 성공. 같거나 작으면·빈 값·비숫자는 exit 1. (`eq` 는 없다 — 정확한 바이트 식은 쓰지 않는다, 스펙 결정 13.)
- `judge` 는 **코드를 바꾸지 않는다.** `ab_ok` 가 이미 `Non-2xx` 를 실패로 보므로(확인: `measure.sh` `ab_ok`·`judge`) 이미 통과하는 **특성화 단언**만 더한다(`judge` 수준의 Non-2xx 단언이 없었다 — 스펙 1.4). 변이로 깨져야 의미가 있다.
- `measure()` 의 `paths=$(target_paths) || hf …` 문구를 `하네스 실패: TARGET·LOAD_PROFILE 조합이 틀리다 (TARGET=bench|core, LOAD_PROFILE 은 core 에서 public-s|public-m|public-l)` 로 바꾼다(`TARGET` 이 틀린 경우도 이 문구 — 기존 시험이 옛 문구를 보지 않는다, 확인: `grep -n "bench 또는 core" tests/*.sh` 결과 없음).

- [ ] **Step 1: 기준선** — 현재 시험이 초록인 것을 본다(Task 0 이 단언 하나를 더한 뒤다).

```bash
nice -n 19 bash tests/measure.test.sh | tail -2
```
Expected: `measure: 통과 190 / 실패 0`(= 처음 189 + Task 0 의 1. 다르면 이유를 먼저 본다).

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

# --- size_gt <실제> <하한>: 부하 앞 점검의 응답 바이트 판정(하한만 본다 — 정확한 JSON 바이트 식은 쓰지 않는다)
chk "하한보다 크면 성공"     "0" "$(run size_gt 13 12 | cut -d'|' -f1)"
chk "하한과 같으면 실패"     "1" "$(run size_gt 12 12 | cut -d'|' -f1)"
chk "하한보다 작으면 실패"   "1" "$(run size_gt 11 12 | cut -d'|' -f1)"
chk "실제가 비숫자면 실패"   "1" "$(run size_gt 'abc' 5 | cut -d'|' -f1)"
chk "실제가 빈 값이면 실패"  "1" "$(run size_gt '' 5 | cut -d'|' -f1)"
chk "하한이 비숫자면 실패"   "1" "$(run size_gt 5 'x' | cut -d'|' -f1)"
chk "하한이 빈 값이면 실패"  "1" "$(run size_gt 5 '' | cut -d'|' -f1)"

# --- judge: 요청이 500(Non-2xx)으로 끝나면 처리량이 높아도 FAIL. OOM 이 로그 대신 500 으로 나오는 경우를 잡는다(스펙 1.4).
# 이미 구현된 동작의 특성화 단언이라 Red 가 없다 — ab_ok 의 Non-2xx 조건을 지우는 변이(Step 6)로 깨져야 한다
chk "목록이 Non-2xx 면 FAIL(OOM 로그 0·컨테이너 정상이어도)" "1|FAIL: ab 목록 실패" "$(run judge 'true false' 'true false' 0 "$NON2XX_AB" "$OK_AB")"
chk "단건이 Non-2xx 면 FAIL" "1|FAIL: ab 단건 실패" "$(run judge 'true false' 'true false' 0 "$OK_AB" "$NON2XX_AB")"
chk "둘 다 Non-2xx 면 사유 둘" "1|FAIL: ab 목록 실패, ab 단건 실패" "$(run judge 'true false' 'true false' 0 "$NON2XX_AB" "$NON2XX_AB")"
```

- [ ] **Step 3: Red 확인 — 옳은 이유로 실패하는지.**

```bash
nice -n 19 bash tests/measure.test.sh | tail -17
```
Expected: 새 단언 18개 중 `프로필 s·m·l`(기본 경로가 나온다)·`모르는 프로필`·`측정 앱에 프로필`·`TARGET 미지정에 프로필`(exit 0 이 나온다)·`measure 는 프로필 오류…`(옛 문구 또는 다른 출력)·`size_gt` 일곱 개(함수가 없어 `127`)가 `FAIL:` 로 나온다(14개). `프로필 빈 값은 기존 경로`와 `judge` 세 개(이미 구현된 동작)는 이미 통과한다. 마지막 줄 `measure: 통과 194 / 실패 14` 꼴 — 실패 수가 14 가 아니면 어느 것이 왜 다른지 본다.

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
# size_gt <실제 바이트> <하한>: 부하 앞 점검(스펙 2절). 둘 다 숫자여야 하고, 실제가 하한보다 커야 한다.
size_gt() {
	case $1 in '' | *[!0-9]*) return 1 ;; esac
	case $2 in '' | *[!0-9]*) return 1 ;; esac
	[ "$1" -gt "$2" ]
}
```
`measure()` 의 `paths=$(target_paths) || hf "TARGET 은 bench 또는 core"` 를 Interfaces 의 새 문구로 바꾼다. 머리 주석(1~7행)의 사용법에 한 줄: `LOAD_PROFILE=public-s|m|l  코어의 부하 경로를 공개 API 로(스펙 1-C 끝 측정 1.2)`.

- [ ] **Step 5: Green 확인.**

```bash
nice -n 19 bash tests/measure.test.sh | tail -2
```
Expected: `measure: 통과 208 / 실패 0`(= 190 + 새 단언 18. 단언 수를 세어 맞춘다).

- [ ] **Step 6: 변이로 한 번 더 깬다**(되돌린 뒤 다시 Green).
  - `size_gt` 의 `-gt` 를 `-ge` 로 → `하한과 같으면 실패` 가 FAIL.
  - `target_paths` 의 `/api/menus /api/pages/measure-…` 두 자리를 맞바꿈 → `프로필 s·m·l` FAIL.
  - `target_paths` 의 `bench)` 줄에서 `[ -z … ] || return 1;` 제거 → `측정 앱에 프로필은 거부` FAIL.
  - `ab_ok` 의 `[ "$n" = 0 ]` 조건을 지움(`[ "$c" = "$AB_N" ] && [ "$f" = 0 ]` 만 남김) → `judge` 의 Non-2xx 세 단언과 기존 `Non-2xx 가 있으면 실패` 가 FAIL(처리량만 보고 PASS 로 읽는 길이 열린다는 뜻).

```bash
nice -n 19 bash tests/measure.test.sh | grep -c '^FAIL'
```
Expected: 변이마다 1 이상(`ab_ok` 변이는 4), 되돌린 뒤 `통과 208 / 실패 0`.

- [ ] **Step 7: 커밋하지 않는다** — Task 5 에서 하네스 변경을 한 번에 커밋한다(시드·점검·swap 최고와 함께 읽혀야 한다). Task 0 은 이미 따로 커밋했다.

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
git status --short; git branch --show-current; git diff --stat 1704bd9 -- src/back bench/; git diff --stat 1704bd9 -- src/front
```
Expected: 작업 트리에는 Task 1·2 의 `measure.sh`·`tests/measure.test.sh` 와 (Task 4 를 마친 뒤라면) 시드 두 파일뿐 — Task 0 은 이미 커밋했다. 브랜치 `feat/phase1c-end-measure`. `src/back`·`bench/` 차이 **없음**(있으면 중단 — 측정 대상이 달라졌다). `src/front` 차이는 `e2e/stack.ts` 한 줄(Task 0)뿐이다.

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
Expected: exit 0, 해시 한 줄. 해시와 `git diff --stat 1704bd9 -- src/back`(비어 있음)를 결과 문서에 쓴다.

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

- [ ] **Step 6: swap 의 현재 값을 기록한다(여기서 정하지 않는다 — 그룹 시작마다 정한다).** 스펙 4절(결정 14): 허용치는 세션 시작 때 한 번이 아니라 **S6·S7 그룹을 시작할 때마다** VM `SwapFree` 를 다시 읽어 정한다. 이 Step 은 지금 값을 결과 문서의 조건 표용으로 적고, 900 MiB 에도 못 미치는지 미리 본다.

```bash
bash -c '. ./measure.sh; docker run --rm --platform "$(docker version -f "{{.Server.Os}}/{{.Server.Arch}}")" "$HTTPD" grep -E "SwapTotal|SwapFree" /proc/meminfo'
```
Expected: 두 줄. `SwapFree` 를 MiB 로 환산해 기록한다. **900 MiB 에도 못 미치면 멈추고 주 세션에 보고** — 허용치를 스스로 더 낮추지 않는다. 그룹마다 정하는 규칙(1024 미만이면 `SWAP_MIB_OVERRIDE=900`, 이상이면 지정하지 않음)은 Task 6 Step 1 의 `set_swap` 이 한다.

---

## Task 4: 시드 생성기·생성물, 부하 앞 점검 연결, 일회 대조, 스모크·변이 (스펙 2·3절, 결정 12·13)

**Files:**
- Create: `scripts/measure-public-seed.java`(생성기), `scripts/measure-public-seed.sql`(생성물 — 커밋)
- Modify: `measure.sh`

**셸 상태**: Bash 호출은 호출마다 새 셸이다. 아래 Step 2~7 은 한 셸에서 이어 돈다고 가정했다. 호출을 나눌 때는 블록 맨 앞에 `G="${TMPDIR:-/tmp}/ondolith-t4"; mkdir -p "$G"` 를 다시 쓰고, Step 4 는 `. ./measure.sh` 와 변수 정의까지 **한 호출에** 둔다.

**Interfaces:**
- 생성기: `java -cp <src/back/target/classes>:<jsoup jar> scripts/measure-public-seed.java > scripts/measure-public-seed.sql`. 본문 세 개(`s`≈2,000·`m`≈20,000·`l`≈190,000자)를 **같은 씨앗·같은 블록 분포**로 만들어 `RichText.forSave` 에 통과시키고, `clean(결과).equals(결과)`·요소 수/글자 수 ≥ 1/30·`$body$` 미포함을 단언한다(어기면 예외, 파일을 쓰지 않는다). stdout 이 SQL 이다.
- 생성물: 표준입력으로 `psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q -At`. 출력은 `slug|글자수|본문바이트` 세 줄(`measure-l`·`measure-m`·`measure-s` 순)과 `menus|전체|뿌리|제목바이트합` 한 줄.
- 하네스(`measure()` 의 코어 데우기, `settings` 삽입 바로 뒤): `LOAD_PROFILE` 이 있으면 시드를 적용하고 출력을 `PUBLIC_SEED` 에 담아 `run.log` 에 남긴다. 데우기 뒤(6단계 유휴 전)에 `preflight "$LOAD_LIST" "$mt"`, `preflight "$LOAD_ONE" "$want"`(`mt` = `menus` 줄의 넷째 칸, `want` = `measure-<크기>` 줄의 셋째 칸의 90%).
- `preflight <경로> <하한>`: 앱에서 한 번 받아(`wget -q` 가 200 이 아니면 실패 → `hf`) 응답 바이트를 `size_gt` 로 본다. 하한 이하이면 `hf`(exit 2). 실제 바이트는 `run.log` 에 남긴다. **JSON 바이트 식을 쓰지 않는다**(결정 13).

- [ ] **Step 1: 생성기를 쓴다.** `scripts/measure-public-seed.java` — 값은 모두 가짜(임의 한글·`example.test`·0 으로 채운 uuid)다. 아래는 **초안**이다(컴파일은 이 계획을 쓸 때 확인하지 않았다 — 첫 실행에서 고친다. 고쳐도 3.1 의 꼴·크기·단언은 지킨다).

```java
import dev.ondolithj.shared.RichText;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import org.jsoup.Jsoup;

/**
 * 1-C 끝 측정의 공개 시드 생성기(스펙 3.1·3.2). 편집기 출력 꼴의 본문을 만들어 제품의 RichText.forSave 에 통과시키고,
 * 결과가 clean 의 고정점인지 단언한 뒤 SQL 을 stdout 에 쓴다. 씨앗이 고정이라 같은 빌드에서 같은 바이트다.
 * 실행: java -cp <src/back/target/classes>:<jsoup jar> scripts/measure-public-seed.java > scripts/measure-public-seed.sql
 */
class MeasurePublicSeed {

	static Random r;

	// 임의 한글 단어(가짜 글). 한 단어 1~4자
	static String words(int min, int max) {
		StringBuilder b = new StringBuilder();
		for (int i = min + r.nextInt(max - min + 1); i > 0; i--) {
			if (b.length() > 0) b.append(' ');
			for (int j = 1 + r.nextInt(4); j > 0; j--) b.append((char) (0xAC00 + r.nextInt(11172)));
		}
		return b.toString();
	}

	static String inline() {
		String t = words(3, 12);
		return switch (r.nextInt(10)) {
			case 0 -> words(1, 4) + " <strong>" + t + "</strong>";
			case 1 -> words(1, 4) + " <em>" + t + "</em>";
			case 2 -> "<a href=\"/measure-s\">" + t + "</a>";
			case 3 -> "<a href=\"https://example.test/measure/" + r.nextInt(100) + "\"><strong>" + t + "</strong></a>";
			case 4 -> t + "<br>" + words(2, 8);
			default -> t;
		};
	}

	// 블록 비율(임의 기본값): 문단 55 · 목록 20 · 제목 12 · 인용 8 · 사진 5. li 안에 p, img 는 최상위(editor.json 의 꼴)
	static String block() {
		int k = r.nextInt(100);
		if (k < 55) return "<p>" + inline() + "</p>";
		if (k < 75) {
			String t = r.nextBoolean() ? "ul" : "ol";
			StringBuilder b = new StringBuilder("<" + t + ">");
			for (int i = 2 + r.nextInt(4); i > 0; i--) b.append("<li><p>").append(words(1, 5)).append("</p></li>");
			return b.append("</").append(t).append(">").toString();
		}
		if (k < 87) {
			String h = r.nextBoolean() ? "h2" : "h3";
			return "<" + h + ">" + words(1, 4) + "</" + h + ">";
		}
		if (k < 95) return "<blockquote><p>" + words(4, 12) + "</p></blockquote>";
		return "<img src=\"/api/media/00000000-0000-4000-8000-" + String.format("%012d", r.nextInt(100)) + "\" alt=\"" + words(1, 4) + "\">";
	}

	static String page(int target) {
		r = new Random(20261203L); // 같은 씨앗 → s·m 은 l 의 앞부분
		StringBuilder raw = new StringBuilder();
		for (String b = block(); raw.length() + b.length() <= target; b = block()) raw.append(b);
		if (!(RichText.forSave(raw.toString()) instanceof RichText.Ok ok)) throw new IllegalStateException("forSave 가 받지 않았다");
		String out = ok.html();
		if (!RichText.clean(out).equals(out)) throw new IllegalStateException("clean 의 고정점이 아니다");
		if (out.contains("$body$")) throw new IllegalStateException("달러 인용 표지가 본문에 있다");
		return out;
	}

	static final String MENUS = """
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

		-- 하네스가 읽는 줄: slug|글자 수|본문 바이트, menus|전체|뿌리|제목 바이트 합
		SELECT slug || '|' || length(body_html) || '|' || octet_length(body_html) FROM pages WHERE slug LIKE 'measure-%' ORDER BY slug;
		SELECT 'menus|' || count(*) || '|' || count(*) FILTER (WHERE parent_id IS NULL) || '|' || sum(octet_length(title)) FROM menus;
		""";

	public static void main(String[] args) throws Exception {
		StringBuilder head = new StringBuilder("-- 생성물 — 직접 고치지 않는다. scripts/measure-public-seed.java 로 다시 만든다(1-C 끝 측정 스펙 3.2).\n");
		StringBuilder rows = new StringBuilder();
		for (String[] z : new String[][] {{"s", "2000"}, {"m", "20000"}, {"l", "190000"}}) {
			String body = page(Integer.parseInt(z[1]));
			int elements = Jsoup.parseBodyFragment(body).body().getAllElements().size() - 1; // body 자신을 뺀다
			if ((long) elements * 30 < body.length()) throw new IllegalStateException(z[0] + " 요소 밀도가 1/30 보다 성기다");
			head.append("-- measure-").append(z[0]).append(": ").append(body.length()).append("자, 요소 ").append(elements).append("개\n");
			if (rows.length() > 0) rows.append(",\n");
			rows.append("('measure-").append(z[0]).append("', '측정 페이지 ").append(z[0]).append("', $body$").append(body).append("$body$, 'published')");
		}
		String sql = head + "INSERT INTO pages (slug, title, body_html, status) VALUES\n" + rows + ";\n\n" + MENUS;
		System.out.write(sql.getBytes(StandardCharsets.UTF_8));
		System.out.flush();
		System.err.print(head);
	}
}
```

- [ ] **Step 2: 생성하고 결정성·크기를 본다**(`src/back/target/classes` 는 Task 3 Step 3 의 빌드다).

```bash
G="${TMPDIR:-/tmp}/ondolith-t4"; mkdir -p "$G"
JSOUP="$HOME/.m2/repository/org/jsoup/jsoup/1.24.1/jsoup-1.24.1.jar"   # pom.xml 의 jsoup 판(1.24.1)과 같아야 한다
test -f "$JSOUP" && test -d src/back/target/classes || echo "jsoup jar 나 빌드가 없다 — Task 3 Step 3 을 먼저"
nice -n 19 mise x -- java -cp "src/back/target/classes:$JSOUP" scripts/measure-public-seed.java >scripts/measure-public-seed.sql
nice -n 19 mise x -- java -cp "src/back/target/classes:$JSOUP" scripts/measure-public-seed.java >"$G/again.sql" 2>/dev/null
cmp scripts/measure-public-seed.sql "$G/again.sql" && echo "재생성 일치"; wc -c scripts/measure-public-seed.sql
bash scripts/check-public.sh scripts/measure-public-seed.java scripts/measure-public-seed.sql; echo "check-public exit=$?"
```
Expected: 파일 머리에 `measure-s`·`-m`·`-l` 의 `N자, 요소 M개` 세 줄(stderr 에도), `재생성 일치`, `check-public exit=0`. **글자 수·요소 수·파일 바이트를 기록한다**(결과 문서에 쓴다). 단언에 걸리면(고정점 아님·밀도 부족·컴파일 오류) 생성기의 **꼴 규칙**을 고친다 — 크기·단언을 풀지 않는다. 파일이 1 MiB 를 넘으면 멈추고 보고한다(스펙 3.2 의 추정이 틀렸다).

- [ ] **Step 3: 하네스 연결.** `size_gt` 는 Task 1 이 이미 만들었다. `measure.sh` 의 `wait_for`·`run_ab` 근처(실행부)에 `preflight` 를 더한다.

```bash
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
```
`measure()` 의 코어 데우기 분기(`INSERT INTO settings …` 다음)에 시드를, 데우기 `docker run … wget` 뒤에 점검을 더한다. `local` 목록에 `PUBLIC_SEED want mt` 를 더한다.

```bash
		if [ -n "${LOAD_PROFILE:-}" ]; then
			PUBLIC_SEED=$(docker exec -i "$DB" psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q -At <"$ROOT/scripts/measure-public-seed.sql") \
				|| hf "공개 시드 적용"
			log "공개 시드 $LOAD_PROFILE (slug|글자수|본문바이트, menus|전체|뿌리|제목바이트합): $(printf '%s' "$PUBLIC_SEED" | tr '\n' ' ')"
		fi
```
```bash
		if [ -n "${LOAD_PROFILE:-}" ]; then
			want=$(printf '%s\n' "$PUBLIC_SEED" | awk -F'|' -v s="measure-${LOAD_PROFILE#public-}" '$1 == s { print int($3 * 9 / 10) }')
			mt=$(printf '%s\n' "$PUBLIC_SEED" | awk -F'|' '$1 == "menus" { print $4 }')
			preflight "$LOAD_LIST" "$mt"     # 메뉴 제목 바이트 합보다 커야 100개가 트리로 나왔다
			preflight "$LOAD_ONE" "$want"    # 시드 본문 바이트의 90% 보다 커야 404·빈 본문·통째로 지워진 본문이 아니다
		fi
```
(두 번째 블록은 코어 분기의 데우기 `docker run … || log "데우기 중 오류"` 바로 뒤, `fi` 안. 숫자를 못 읽으면 `size_gt` 가 실패해 `hf` 로 간다.) `docs/measure-lightsail.md` 「다시 재기」 블록에는 Task 9 에서 예시를 적는다.

- [ ] **Step 4: 일회 대조 — 시드가 정말 고정점인지(`GET` 의 `body_html` = 시드).** 일회용 스택(`seedcheck-*`, 하네스 `measure()` 1~3단계와 같은 꼴)을 띄워 시드를 넣고, 응답 JSON 을 **PostgreSQL 의 `jsonb` 가 읽어** `body_html` 과 비교한다 — Jackson 이스케이프를 가정하지 않는다. bash 에서 한다(zsh 아님). 코어 jar 는 Task 3 Step 3 의 것.

```bash
. ./measure.sh            # DB_IMAGE·JRE_IMAGE·HTTPD·core_config·wait_for 를 쓴다(main 은 돌지 않는다)
P=$(docker version -f '{{.Server.Os}}/{{.Server.Arch}}'); N=seedcheck-net; D=seedcheck-db; A=seedcheck-app; CD=$(mktemp -d)
docker network create "$N" >/dev/null
docker run -d --platform "$P" --name "$D" --network "$N" --cpus=1 -e POSTGRES_USER=m -e POSTGRES_PASSWORD=m -e POSTGRES_DB=m "$DB_IMAGE" >/dev/null
wait_for 60 docker exec "$D" pg_isready -h 127.0.0.1 -U m
core_config "$D" "$(openssl rand -base64 32)" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" >"$CD/ondolith-j.properties"
docker run -d --platform "$P" --name "$A" --network "$N" --cpus=1 -v "$PWD/src/back/target/ondolith-j-0.0.1-SNAPSHOT.jar":/app.jar:ro -v "$CD":/conf:ro \
	"$JRE_IMAGE" java -jar /app.jar --config=/conf/ondolith-j.properties >/dev/null
wait_for 90 docker run --rm --platform "$P" --network "$N" "$HTTPD" wget -q -O /dev/null "http://$A:8080/api/health"
docker exec "$D" psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q -c "INSERT INTO settings (key, value) VALUES ('site.name', '측정 사이트'), ('site.type', 'cms')"
docker exec -i "$D" psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -q -At <scripts/measure-public-seed.sql
for z in s m l; do
	docker run --rm --platform "$P" --network "$N" "$HTTPD" wget -q -O - "http://$A:8080/api/pages/measure-$z" >"$CD/$z.json" || echo "measure-$z 가 200 이 아니다"
	{ printf "SELECT (\$j\$"; cat "$CD/$z.json"; printf "\$j\$::jsonb ->> 'body_html') = body_html FROM pages WHERE slug = 'measure-%s';\n" "$z"; } \
		| docker exec -i "$D" psql -h 127.0.0.1 -U m -d m -v ON_ERROR_STOP=1 -At
done
docker rm -fv "$A" "$D" >/dev/null; docker network rm "$N" >/dev/null; rm -rf "$CD"
```
Expected: 세 번 모두 `t`(응답의 `body_html` 이 DB 의 시드와 **같다**). `t` 가 아니거나 비어 있으면(필드 이름은 `spring.jackson.property-naming-strategy=SNAKE_CASE` 라 `body_html` 인 것을 확인했다. 그래도 비어 나오면 `->>` 가 NULL 인 것이니 `head -c 300 "$CD/s.json"` 으로 JSON 의 키를 본 뒤 식을 고친다 — 고치기 전에 `rm -rf "$CD"` 를 하지 않는다) **시드가 고정점이 아니라는 뜻일 수 있다 — 멈추고 보고한다**(하한을 풀어 지나가지 않는다). 설정 파일의 키·기동 시 설정 오류가 나면 `measure.sh` 의 코어 분기와 같게 고친다(구현 때 확인). 끝나면 `docker ps -a`·`docker volume ls -qf dangling=true` 로 `seedcheck-*` 가 남지 않았는지 읽는다.

- [ ] **Step 5: 스모크 — 시드·점검·swap 최고·볼륨이 도는지(결과는 버린다).** 한 회차: S5, 프로필 `s`, 라벨 `smoke-pub`. 전후로 익명 볼륨 수도 본다(Task 0 의 `cleanup` 수정이 측정 하네스에서 통하는지).

```bash
docker volume ls -qf dangling=true | sort >"$G/v0"
LOAD_PROFILE=public-s TARGET=core JAR="$PWD/src/back/target/ondolith-j-0.0.1-SNAPSHOT.jar" LABEL=smoke-pub ./measure.sh S5 1; echo "exit=$?"
docker volume ls -qf dangling=true | sort >"$G/v1"; comm -13 "$G/v0" "$G/v1" | wc -l
```
(S5 는 swap 이 없고 `SWAP_MIB_OVERRIDE` 를 무시하므로 지정하지 않는다.)
Expected: `exit=0`, 새 익명 볼륨 **0**(0 이 아니면 새 볼륨을 `docker volume inspect` 로 보고 이 회차 것인지 가린다 — 남의 것은 건드리지 않는다), `results/smoke-pub/S5-1/run.log` 에 `공개 시드 public-s …` 줄(세 `measure-*` 줄과 `menus|100|10|…`)과 `점검 /api/menus: N바이트 (하한 M 초과)`·`점검 /api/pages/measure-s: N바이트 (하한 M 초과)` 두 줄. `summary.txt` 여섯째 줄 `앱swap최고(MiB)=…`(S5 는 swap 이 없어 `0.0` 이거나 `읽지 못함` 이다 — 어느 쪽인지 기록). **기록**: 점검 바이트와 `ab-one.txt`·`ab-list.txt` 의 `Document Length` 가 같은지(`grep 'Document Length' results/smoke-pub/S5-1/ab-*.txt`) — 같지 않아도 판정이 아니라 기록이다. 실패 사유별 처리:
  - `exit=2` 이고 `점검 … (하한 … 초과여야 한다)`: 본문이 하한 이하다 = 404·빈 본문·본문이 통째로 지워짐. 응답을 받아 어느 쪽인지 가른 뒤 시드(생성기)나 연결을 고친다. **하한을 풀지 않는다.**
  - `exit=2`, `공개 시드 적용`: SQL 오류 — 출력의 `psql` 메시지를 본다.
  - `exit=1`: 판정 FAIL 이다 — 스모크라도 사유를 읽고 5절로 간다.

- [ ] **Step 6: 변이 — 점검이 정말 거르는지.** 시드를 백업해 두고, **`measure-s` 줄(본문은 한 줄이다)의 문단을 허용 밖 `<script>` 로 임시로 바꾼다**(`clean` 이 `script` 를 내용째 지워 본문이 크게 줄어든다 — `<h2>` 하나를 바꾸는 정도로는 90% 하한에 안 걸린다. `m`·`l` 은 건드리지 않는다: 태그가 길어져 200,000자 CHECK 에 걸려 다른 이유로 멈춘다). Step 5 와 같은 명령을 돈다(라벨 `smoke-pub-mut`).

먼저 **백업이 원본과 같은 것을 확인한다**(백업이 안 된 채 변이하면 시드가 변이된 채 남는다). 확인된 **다음 호출에서** 변이한다.

```bash
G="${TMPDIR:-/tmp}/ondolith-t4"; mkdir -p "$G"
cp scripts/measure-public-seed.sql "$G/seed.bak" && cmp scripts/measure-public-seed.sql "$G/seed.bak" && echo "백업 확인"
```
```bash
G="${TMPDIR:-/tmp}/ondolith-t4"; [ -s "$G/seed.bak" ] || { echo "백업이 없다 — 변이하지 않는다"; exit 1; }   # exit 는 이 블록이 따로 도는 셸일 때만. 한 셸이면 이 줄에서 멈추고 보고
sed -i '' "/^('measure-s'/ { s|<p>|<script>|g; s|</p>|</script>|g; }" scripts/measure-public-seed.sql
LOAD_PROFILE=public-s TARGET=core JAR="$PWD/src/back/target/ondolith-j-0.0.1-SNAPSHOT.jar" LABEL=smoke-pub-mut ./measure.sh S5 1; echo "exit=$?"
cp "$G/seed.bak" scripts/measure-public-seed.sql && cmp scripts/measure-public-seed.sql "$G/seed.bak" && echo "시드 되돌림 확인"
```
복원이 확인되지 않으면 생성기(Step 2)로 다시 만들고 `cmp` 로 되돌림을 확인한 뒤에야 다음으로 간다.
Expected: `exit=2`, 메시지 `하네스 실패: 부하 앞 점검: /api/pages/measure-s 응답 …바이트 (하한 … 초과여야 한다)`. 시드를 되돌린 뒤(`cmp` 로 확인, 생성기로 다시 만든 파일과도 `cmp`) Step 5 를 다시 돌려 `exit=0` 을 본다.

- [ ] **Step 7: 스모크 결과를 버리고 정리한다.**

```bash
rm -rf results/smoke-pub results/smoke-pub-mut "$G"; ./measure.sh clean; docker ps -a --format '{{.Names}}' | grep -E '^(bench|seedcheck)-' || echo "bench-*·seedcheck-* 없음"
```
Expected: `정리 완료`, `bench-*·seedcheck-* 없음`.

---

## Task 5: 하네스 변경 전체 시험과 커밋

**Files:** Task 1·2·4 의 `measure.sh`·`tests/measure.test.sh`·`scripts/measure-public-seed.java`·`scripts/measure-public-seed.sql` (Task 0 의 `cleanup`·E2E 한 줄은 이미 따로 커밋했다 — 여기 넣지 않는다)

- [ ] **Step 1: 셸 시험 전체와 공개 점검.**

```bash
nice -n 19 bash -c 'for t in tests/*.test.sh; do bash "$t" || exit 1; done'; echo "exit=$?"
bash scripts/check-public.sh measure.sh tests/measure.test.sh scripts/measure-public-seed.java scripts/measure-public-seed.sql; echo "check-public exit=$?"
nice -n 19 mise x -- java -cp "src/back/target/classes:$HOME/.m2/repository/org/jsoup/jsoup/1.24.1/jsoup-1.24.1.jar" scripts/measure-public-seed.java 2>/dev/null | cmp - scripts/measure-public-seed.sql && echo "생성물이 생성기와 일치"
```
Expected: 각 파일의 마지막 줄 `실패 0`(check-public 17·html-sinks 42·measure **212**(= 처음 189 + Task 0 의 1 + Task 1 의 18 + Task 2 의 4. 단언 수를 세어 맞춘다)·pre-commit 4·summarize 17 꼴 — measure 만 늘어난다), `exit=0`, `check-public exit=0`, `생성물이 생성기와 일치`. 숫자를 완료 보고에 그대로 적는다.

- [ ] **Step 2: 기존 경로 불변 확인** — 프로필 없는 코어 회차의 `finish` 앞 다섯 줄과 `summarize.sh` 표가 그대로인 것은 시험이 고정한다(Task 2). 프로필 없는 `measure()` 가 시드·점검을 건드리지 않는 것은 `LOAD_PROFILE` 조건 블록이 둘뿐임을 코드로 읽어 확인한다(`grep -n LOAD_PROFILE measure.sh`).

- [ ] **Step 3: 커밋(하네스만, 문서·결과 없음).**

```bash
git add measure.sh tests/measure.test.sh scripts/measure-public-seed.java scripts/measure-public-seed.sql
git commit -m "측정: 공개 부하 프로필(LOAD_PROFILE)·편집기 꼴 시드와 생성기·부하 앞 점검, 앱 swap 최고 기록" -m "Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
git log --oneline -3
```
Expected: 커밋 하나(Task 0 의 커밋과 별개). 이 뒤로 측정 중 하네스를 고치면 스펙 5절 「하네스 결함」이다.

---

## Task 6: Phase A — S5·S6·S7 짝 18회 (스펙 1.1)

**Files:** `results/bench-1c/`, `results/core-1c/`(새, 커밋은 Task 8)

한 번에 하나, 호스트에서 다른 무거운 작업 없이. bash 에서 돈다(zsh 아님). **Step 1 의 변수·함수 정의(`CORE_JAR`·`HTTPD`·`set_swap`·`pair`·`group`)와 이후 Step 의 명령은 같은 셸에서 돌린다** — Bash 호출은 호출마다 새 셸이라 정의가 이어지지 않으므로, 호출을 나누면 정의를 다시 붙인다. 쌍 안 순서는 쌍마다 뒤집는다(측정 앱→코어, 코어→측정 앱, 측정 앱→코어).

- [ ] **Step 1: 함수 준비와 시작 기록.**

```bash
CORE_JAR="$PWD/src/back/target/ondolith-j-0.0.1-SNAPSHOT.jar"
HTTPD=$(bash -c '. ./measure.sh; echo "$HTTPD"')   # 고정 다이제스트 이미지(SwapFree 를 읽을 때 쓴다)
# set_swap: 티어 512 그룹(S6·S7)을 시작할 때마다 VM SwapFree 를 다시 읽어 그 그룹의 허용치를 정한다(스펙 4절, 결정 14).
# 1024 MiB 미만이면 SWAP_MIB_OVERRIDE=900(사용자 결정 2026-12-02), 이상이면 지정하지 않는다(1024). 900 MiB 에도 못 미치면 2 를 돌려 멈춘다.
set_swap() {
	local kb
	kb=$(docker run --rm --platform "$(docker version -f '{{.Server.Os}}/{{.Server.Arch}}')" "$HTTPD" awk '$1 == "SwapFree:" { print $2 }' /proc/meminfo) || return 2
	case $kb in '' | *[!0-9]*) echo "SwapFree 를 읽지 못했다" >&2; return 2 ;; esac
	if [ "$kb" -ge $((1024 * 1024)) ]; then unset SWAP_MIB_OVERRIDE
	elif [ "$kb" -ge $((900 * 1024)) ]; then export SWAP_MIB_OVERRIDE=900
	else echo "VM SwapFree $((kb / 1024)) MiB < 900 — 멈추고 보고" >&2; return 2; fi
	echo "그룹 swap 허용: ${SWAP_MIB_OVERRIDE:-1024} MiB (VM SwapFree $((kb / 1024)) MiB)"
}
pair() { # <시나리오> <회차> <첫째 bench|core> — 하네스 실패(exit 2)면 2, 그 밖(통과·판정 FAIL)은 0
	local s=$1 i=$2 t
	for t in $3 $([ "$3" = bench ] && echo core || echo bench); do
		if [ "$t" = bench ]; then LABEL=bench-1c ./measure.sh "$s" "$i"
		else TARGET=core JAR="$CORE_JAR" LABEL=core-1c ./measure.sh "$s" "$i"; fi
		[ $? -eq 2 ] && return 2
	done
	return 0
}
group() { local s=$1 i f; if [ "$s" = S5 ]; then unset SWAP_MIB_OVERRIDE; else set_swap || return 2; fi
	for i in 1 2 3; do if [ $((i % 2)) -eq 1 ]; then f=bench; else f=core; fi; pair "$s" "$i" "$f" || return 2; done; }
uptime
```
시작 시각과 `uptime` 을 기록한다. 그룹이 시작할 때 `그룹 swap 허용: … MiB (VM SwapFree … MiB)` 줄이 나온다 — 그룹마다 기록한다(S5 는 swap 이 없어 `set_swap` 을 부르지 않는다).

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
Expected: 같음. **그룹마다** 각 회차 `summary.txt` 의 `swap허용(MiB)` 이 그 그룹의 여섯 회차(측정 앱 3 + 코어 3)에서 같은지 본다 — `VMSwapFree시작` 은 회차마다 달라도 되므로 첫 칸만 잘라 센다. 한 줄이어야 한다(그룹 안에서 갈리면 하네스 결함 갈래).

```bash
for s in S6 S7; do echo "== $s"; grep -h 'swap허용' results/bench-1c/$s-*/summary.txt results/core-1c/$s-*/summary.txt | cut -d' ' -f1 | sort | uniq -c; done
grep -H 'swap허용' results/bench-1c/S[67]-*/summary.txt results/core-1c/S[67]-*/summary.txt   # VMSwapFree시작 의 흔들림 — 결과 문서에 그룹별 최솟값–최댓값으로 적는다
```
그룹끼리 허용치(900 대 1024)가 다를 수 있다 — 값이 바뀐 사실과 그룹 시작 때 읽은 `SwapFree` 를 그대로 기록하고 그룹 사이를 비교하지 않는다.

- [ ] **Step 4: 끝 기록.** `uptime`, 끝 시각, 총 회차 수(18)를 적는다. Phase B 로 가기 전에 `./measure.sh clean` 은 필요 없다(회차마다 하네스가 정리한다) — `docker ps -a | grep bench-` 만 읽어 본다.

---

## Task 7: Phase B — 공개 프로필 15회 (스펙 1.2)

**Files:** `results/core-1c-pub-s/`·`-m/`·`-l/`(새, 커밋은 Task 8)

Task 6 이 끝난 같은 세션에서 잇는다(변수·함수 정의는 Task 6 Step 1 의 `CORE_JAR`·`HTTPD`·`set_swap` 을 같은 셸에 다시 붙이고 아래 `pub`·`pubgroup` 도 같은 셸에서). 크기 순서는 반복마다 돌린다(1회: s m l, 2회: m l s, 3회: l s m). **swap 허용치는 그룹 시작마다 정한다**(Task 6 Step 1 의 `set_swap`): S5 사다리는 swap 이 없어 지정하지 않고(`unset`), S6 `l`·S7 `l`(과 조건부 진단의 `m`) 그룹은 각각 시작 때 `set_swap` 을 부른다.

- [ ] **Step 1: 함수.**

```bash
pub() { # <크기 s|m|l> <시나리오> <회차> — 하네스 실패면 2, 그 밖 0
	LOAD_PROFILE=public-$1 TARGET=core JAR="$CORE_JAR" LABEL=core-1c-pub-$1 ./measure.sh "$2" "$3"
	[ $? -eq 2 ] && return 2; return 0
}
pubgroup() { # <크기> <시나리오> — 그룹 시작 때 swap 허용을 정하고(Task 6 의 set_swap) 3회. 하네스 실패·swap 부족이면 2
	local i; set_swap || return 2
	for i in 1 2 3; do pub "$1" "$2" "$i" || return 2; done
}
```

- [ ] **Step 2: S5 사다리 9회.**

```bash
unset SWAP_MIB_OVERRIDE   # S5 는 swap 이 없다(허용 0). 앞 그룹의 값이 남지 않게 지운다
stop=0
for o in "1 s m l" "2 m l s" "3 l s m"; do
	set -- $o; i=$1; shift
	for z in "$@"; do pub "$z" S5 "$i"; [ $? -eq 2 ] && { stop=2; break 2; }; done
done
echo "stop=$stop"
for z in s m l; do bash scripts/summarize.sh results/core-1c-pub-$z; done
```
Expected: `stop=0`(2 면 **멈추고 보고** — 하네스 결함). 9회 모두 `summary.txt` 가 있다. 각 회차의 `run.log` 에 시드 줄·점검 줄이 있고 `점검 … : N바이트 (하한 M 초과)` 의 N 이 이어지는 `ab-one.txt` 의 `Document Length` 와 같은지 **기록한다**(`grep -h 'Document Length' results/core-1c-pub-*/S5-*/ab-one.txt` — 같지 않아도 판정이 아니다. 다르면 이유를 결과 문서에 적는다). **FAIL 이 있으면 S5 의 9회를 마저 돌린 뒤 멈추고 보고**(스펙 5절). 시간이 아주 오래 걸리면(첫 `l` 회차를 보고 판단) `AB_N` 을 줄이지 않고 보고한다.

- [ ] **Step 3: 최악 본문 S6·S7 각 3회**(Step 2 가 코어 FAIL 없이 끝났을 때만).

```bash
pubgroup l S6; rc=$?; echo "S6 l rc=$rc"   # 그룹 시작 때 SwapFree 를 읽는다. rc=2 면 하네스 실패·swap 부족 — 멈추고 보고
if [ "$rc" -eq 0 ]; then pubgroup l S7; rc=$?; echo "S7 l rc=$rc"; fi   # S7 그룹은 다시 읽는다 — 값이 S6 와 달라도 그대로 기록한다
bash scripts/summarize.sh results/core-1c-pub-l
```
Expected: 회차마다 `summary.txt` 첫 줄 `판정=PASS` 또는 `FAIL:…`. 각 그룹의 `swap허용(MiB)` 이 3회에서 같은지 본다(`grep -h 'swap허용' results/core-1c-pub-l/S6-*/summary.txt | cut -d' ' -f1 | sort | uniq -c`, S7 도 같게). `l` 이 FAIL 이면 그것은 **하네스 결함이 아니라 제품 사안**이다(스펙 5절 — 공개 익명 요청으로 서버를 죽일 수 있다): 그 시나리오의 3회를 다 돈 뒤 **조건부 진단**(스펙 1.2): 같은 시나리오에서 `m` 을 3회 더 돈다(먼저 `set_swap`, 그다음 `pub m S6 1` … — 결과는 `core-1c-pub-m/S6-*`·`S7-*`). 이 진단까지만 하고 멈춰 주 세션에 보고한다. FAIL 사유가 `Non-2xx`·`ab` 끊김·`OutOfMemoryError` 중 무엇인지는 `summary.txt` 첫 줄과 `ab-*.txt`·`app-log-tail.txt` 로 적는다(스펙 1.4 의 OOM 세 모양).

- [ ] **Step 4: 정리.**

```bash
./measure.sh clean; docker ps -a --format '{{.Names}}' | grep '^bench-' || echo "bench-* 없음"; uptime
docker volume ls -qf dangling=true | wc -l   # Task 0 의 시작 때 개수와 비교(측정 33회가 새 익명 볼륨을 남기지 않았는지 — 다른 프로젝트 몫은 섞일 수 있다)
```
Expected: `정리 완료`, `bench-* 없음`. 끝 시각·`uptime`·총 회차 수(15, 진단 포함 시 +최대 6)·`dangling` 볼륨 수의 시작·끝 값을 기록한다(기존 볼륨은 지우지 않는다).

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
Expected: 시나리오별 표(S5·S6·S7 × 측정 앱·코어), 코어 짝의 swap 최고, 크기별 `ms/건`. 시드의 글자 수·요소 수는 `scripts/measure-public-seed.sql` 머리 주석(`grep '^-- measure-' scripts/measure-public-seed.sql`)에서 그대로 옮긴다(`s`·`m`·`l` 각각 N자·요소 M개, 생성물 파일 바이트도). 그룹별 swap 허용·`VMSwapFree시작` 은 Task 6·7 의 `grep -H 'swap허용'` 출력에서 뽑는다.

- [ ] **Step 3: 앱 로그의 경고와 GC 폭주 흔적을 훑는다.** 공개 프로필 회차의 `app-log-tail.txt` 에 `WARN`·`ERROR`·`OutOfMemoryError` 가 있는지(```grep -c 'OutOfMemoryError\|ERROR' results/core-1c-pub-*/S*/app-log-tail.txt```) 본다. 있으면 어느 회차·어느 줄인지 결과 문서에 적는다. **판정이 못 잡는 모양**(전부 200 인데 극단적으로 느림 — 스펙 1.4)을 처리량으로 본다: `l` 의 S6·S7 `ms/건` 이 S5 의 `l` 보다 눈에 띄게 크면 사실로 적고 사용자 질문의 재료로 남긴다(기준을 만들지 않는다).

- [ ] **Step 4: 하네스 결함으로 버린 회차가 있었다면** 그 폴더가 남아 있지 않은지 확인하고(없어야 한다) 버린 사유를 결과 문서에 쓸 메모로 둔다.

- [ ] **Step 5: 결과 커밋.**

```bash
git add results/bench-1c results/core-1c results/core-1c-pub-s results/core-1c-pub-m results/core-1c-pub-l
git status --short results/env.txt && git add results/env.txt   # 바뀐 경우만
git commit -m "측정: 1-C 끝 코어 jar 결과 원본 — 짝 18회·공개 프로필 15회" -m "Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
```
Expected: 커밋 하나. 이 커밋 시점에 `git diff 1704bd9 -- src/back bench/` 가 비어 있고 `git diff --stat 1704bd9 -- src/` 는 `src/front/e2e/stack.ts` 하나뿐이다.

---

## Task 9: 문서, 공개 점검, PR 메모 (스펙 5·7절)

**Files:**
- Modify: `docs/measure-lightsail.md`, `docs/decisions.md`

- [ ] **Step 1: `docs/measure-lightsail.md` 에 새 소절** `## Phase 1-C 끝 코어 jar 측정 (<오늘 날짜>)` 를 「Phase 1-C3 코어 jar 사진 측정」 뒤, 「읽는 법과 한계」 앞에 쓴다. 내용(모두 Task 6~8 의 명령 출력 값):
  - 조건 표: 커밋 해시(`src/back` 이 `1704bd9` 와 같음 — `src/front` 는 E2E 한 줄만 다름)·코어 jar SHA-256·측정 앱 jar SHA-256·이미지 다이제스트(고정, 변화 없음)·Docker 판·**swap 조건은 그룹별 표**(그룹별 허용치와 시작 때 읽은 `SwapFree`, 회차별 `VMSwapFree시작` 최솟값–최댓값 — 그룹 사이를 비교하지 않는다)·호스트 부하(`uptime` 시작/끝)·쌍 순서·`dangling` 볼륨 수 시작/끝(Task 0 의 수정 뒤).
  - **(a) 짝 표**: S5·S6·S7 × {측정 앱, 코어}: 기동·앱 유휴·cgroup 최고·DB 유휴·판정·앱 swap 최고(최소–최대). 읽는 법을 문장으로: S5 의 코어−측정 앱 차이(앱 유휴 최솟값끼리·최댓값끼리, cgroup 최고)와 1-B 의 36.3/26.6·31.9 MiB 를 나란히 두되 **「세션·swap 조건·DB 판이 달라 원인으로 읽지 않는다」**. S6·S7 은 생존만, swap 최고는 기록만.
  - 공개 프로필 회차의 앱 유휴는 **공개 경로를 데운 뒤**(페이지·메뉴 첫 호출의 클래스 로딩 포함)의 값이라 (a) 의 S 회차 유휴와 나란히 두지 않는다.
  - **(b) 공개 프로필 표**: S5 × s·m·l, S6·S7 × l — 판정·앱 유휴·cgroup 최고·부하 중 앱 최고(표본)·swap 최고·처리량 목록(`/api/menus`)·단건·응답 바이트·점검 바이트.
  - **(c) m-1 표·문장**: 크기별 `1000/처리량`(ms, 3회 최소–최대)·응답 바이트·같은 회차 `/api/menus` 대조. 문장은 「본문 +N자에서 요청 한 건 +M ms. **`clean` 의 상한이다** — DB 읽기·Jackson·전송·`ab` 클라이언트가 섞였고 앱 CPU 포화는 재지 않았다」. p50·p99 는 원본에 있다고만 쓴다. 시드 `s`·`m`·`l` 의 글자 수·요소 수(생성물 머리 주석)·생성물 파일 바이트와 「대표값(블록 비율·문단 길이)은 임의다 — 글자 수와 노드 수가 함께 늘었다」를 적는다. 점검 바이트와 `Document Length` 가 같았는지(기록)도 한 줄.
  - **미실행 줄**: 실제 Lightsail, 사진 서빙, `s`·`m` 의 S6·S7(조건부 진단을 했다면 그 결과), `ab -c 1`, 서버 안 `clean`, 프런트 묶음.
  - FAIL·버린 회차가 있었으면 그 사유와 처리(스펙 5절)를 숨기지 않고 쓴다. 판정은 「N/M 통과」로 적고 **512MB 근거가 아니다·D-4 는 계속 보류한다**를 유지한다.
  - 「조건」 표 부하 도구 행 끝과 「다시 재기」 블록에 `LOAD_PROFILE=public-l TARGET=core JAR=… LABEL=… ./measure.sh S5 1` 예와 시드 생성기·생성물(`scripts/measure-public-seed.java`·`scripts/measure-public-seed.sql`) 소개, 저장소 구성 표에 한 줄.
  - 「마지막 jar — 유휴 S6·S7」 끝의 `**1-C 끝(1-C4 뒤) 전체 측정은 따로 남는다.**` 줄은 지우지 않고 뒤에 `→ <오늘 날짜>에 아래 절에서 했다` 만 덧붙인다(역사 보존).
  - 「결론」 에는 **모두 통과**이고 측정 범위 안에서 말할 수 있을 때만 한 줄을 더한다(FAIL 이 있으면 그 사실). 기존 결론 문장은 고치지 않는다.

- [ ] **Step 2: `docs/decisions.md`.** 파일 끝에 `## 1-C 끝 메모리 측정 결과 (<오늘 날짜>)` 를 쓴다: 한 일(스펙·계획 경로, 하네스 변경 커밋 해시), 결과 요약(표는 측정 문서를 가리킨다), **정한 것 표**(스펙 7절의 결정 1~15 와 구현 중 바뀐 것 — 「역할 에이전트 결정 — 사용자 확인 전」 그대로), **사용자에게 물을 것**(스펙 7절 1~4 — 지금은 묻지 않고 기본값으로 진행했으니 「최종 보고에 넣었다」고 적는다), Task 0 의 결과(E2E 전후 새 익명 볼륨 수 `>0` → `0`, Testcontainers 기록값, `mise.toml` 설명문 미수정), 확인 못 한 것, 시험 숫자(셸 전체. 백엔드 시험은 `src/back` 불변이라 「미실행」(Task 0 의 `MigrationTest` 한 클래스만 실행), 프런트 단위 시험은 `src/front/e2e/stack.ts` 한 줄만 바뀌어 「미실행 — `npm run typecheck` 는 Task 0 에서 실행」). 기존 줄은 **고치지 않고 뒤에 이어 쓴다**:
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
Expected: `exit=0` 둘, 이메일은 `…@users.noreply.github.com`, 작업 트리에 문서 두 파일 변경뿐. 백엔드 시험은 `src/back` 이 불변이라, 프런트 단위 시험은 E2E 한 줄만 바뀌어 **미실행**(이유와 함께 보고). 임시 파일(`mktemp` 폴더, 시드 백업)이 남지 않았는지 확인해 지운다.

- [ ] **Step 4: 커밋.**

```bash
git add docs/measure-lightsail.md docs/decisions.md
git commit -m "문서: 1-C 끝 메모리 측정 결과와 결정 기록" -m "Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
```

- [ ] **Step 5: PR 메모(초안만 — push·PR 은 사용자 승인 뒤).** 한국어로 다음을 쓴다: 무엇을 했나(하네스 변경 한 줄, 짝 18 + 공개 15 회차), 결과 한 문단(PASS/FAIL 개수, 증가폭은 기록이고 원인 아님, m-1 은 상한), **사용자 확인 요청**(스펙 7절 질문 1~4 — 지금까지 묻지 않고 기본값으로 진행했다고 명시. FAIL 이면 선택지), 확인 못 한 것(실제 Lightsail·사진 서빙·CPU 포화·서버 안 `clean`·Linux CI 아님), 시험 숫자. 본문 끝에 `🤖 Generated with [Claude Code](https://claude.com/claude-code)`.

---

## 스펙 대조표

| 스펙 | Task |
|---|---|
| 0 청소, 2.1 Docker 익명 볼륨 누수(결정 15) | 0(셸 시험·E2E 한 줄·Testcontainers 기록), 4 Step 5(측정 하네스 전후 볼륨), 7 Step 4, 9 |
| 1.1 짝 18회·쌍 순서·읽는 법 | 6, 9 |
| 1.2 공개 프로필·배치 15회·조건부 진단·같은 노드 밀도 | 1·4(하네스·시드), 7 |
| 1.3 m-1 처리량 차이·상한 문장 | 8 Step 2, 9 |
| 1.4 판정 — 기존 그대로·기록 항목·**OOM 이 어떻게 나타나도 잡히는가** | 1(`judge` Non-2xx 단언·`ab_ok` 변이), 6·7(summary), 8 Step 3, 9 |
| 2 하네스 변경(`size_gt`·점검·`cleanup -v`) | 0·1·2·4·5 |
| 3 시드(3.1 편집기 꼴·고정점, 3.2 생성기·생성물, 3.3 행·읽는 줄) | 4(Step 1~4), 5, 8, 9 |
| 4 조건·제약(Docker·swap 그룹별·이미지·jar·결과) | 3, 6~8 |
| 5 결과 갈래(코어 FAIL = 제품 사안 → 멈추고 보고) | 6·7 의 「멈추고 보고」, 9 |
| 6 위험·미실행 | 7·9 |
| 7 결정 1~15·사용자에게 물을 것(최종 보고에 넣는다) | 9 |
