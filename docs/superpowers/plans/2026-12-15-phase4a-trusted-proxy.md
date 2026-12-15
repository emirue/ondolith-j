# Phase 4-A 믿을 프록시·원본 확인 구현 계획

**목표**: 스펙 `docs/superpowers/specs/2026-12-15-phase4a-trusted-proxy-design.md` 의 PA-1~7 을 만든다. RA-1~6 은 추천안이고 「사용자 확인 전」이다.

**범위**: 서버 코드와 시험만 바꾼다. 마이그레이션·의존성·프런트·`.github/`·빌드 설정은 바꾸지 않는다.

## 전역 제약

- 3-J 계획(`2026-12-15-phase3j-withdraw-dashboard.md`)의 Global Constraints 를 이어받는다.
  - `rm` 금지. 변이는 cp → `-Dtest` 로 Red → cp 로 복원 → `cmp` 0 → `git diff --stat` 이 변이 전과 같다.
  - 명령: `cd src/back && nice -n 19 mise exec -- ./mvnw -q -B test -Dtest='<클래스,…>'`. 무거운 일은 한 번에 하나다.
  - 커밋 전 `git add` 한 뒤 `bash scripts/check-public.sh $(git diff --cached --name-only)` 가 exit 0 이다.
  - push 하지 않는다. 트레일러는 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- E2E 는 로컬에서 돌리지 않는다(3-J 와 같다). P4A-8 의 `mise run e2e` 는 「미실행」으로 적는다.
- 컴파일 오류는 옳은 Red 가 아니다. 새 메서드는 스텁부터 넣는다(`key` 는 `of` 그대로, `originSecret` 은 늘 `""`).
- 시험 비밀 값은 누가 봐도 가짜인 글자다(`not-a-real-origin-secret-…`, 공백 없음). 31자 짝도 같은 글자에서 자른다.
- 시험 HTTP 는 `127.0.0.1` 이다(`TestHttp`). 로그인 성공은 204 다. 스펙이 「200」이라 적은 로그인은 204 로 단언한다.
- 1분 고정 창: 셈을 다 쓰는 시험(P4A-2·3 구멍·4·7·10)은 창이 바뀌어 실패하면 **다른 XFF IP·이메일로** 한 번 다시 돈다.
  `RateLimitTest.withinOneWindow` 는 `auth` 패키지 전용이라 `OriginCheckTest` 안에 같은 꼴을 둔다.
- 관측값: `of` 는 관리자 로그인 성공 작업 로그의 `host(ip)`(LoginController 는 admin.access 만 남긴다), `key` 는 로그인 한도 버킷(11번째 429)이다.

## 파일

| 파일 | 할 일 |
|---|---|
| `src/main/resources/application.properties` | `server.forward-headers-strategy=none` 한 줄과 까닭 주석(PA-7) |
| `config/ConfigFile.java` | 칸 `originSecret`, 9인자 생성자 유지, `load` 의 키 없음/있음 구분, `render` 는 값이 있을 때만(PA-2) |
| `Launcher.java` | `Map.of` 에 `ondolithj.origin-secret` 한 쌍(10쌍째, 늘 넘긴다) |
| `shared/RequestSizeLimit.java` | `refuse` 를 상태·문구를 받는 static 으로(PA-3). 부르는 곳 둘 |
| `shared/ClientIp.java` | 속성 이름, `of`(속성 → 없으면 `getRemoteAddr`), 믿을지 묻는 메서드(PA-5 ①~③), `key`(PA-6) |
| `shared/OriginCheck.java`(새) | `@Component`, `HIGHEST_PRECEDENCE + 1`, 생성자에서 값 검사·WARN, 헬스 예외 → 헤더 403 → XFF 400(PA-1·3·4·5 ④⑤). `ponytail:` RA-3 |
| 키 9줄 | AdminRateLimitFilter:53, LoginController:93(:146 은 `of`), VerifyController:76, SignupController:133, PasswordResetController:121, CartController:168, CheckoutController:241, OrdersController:215, PostsController:410 |
| `ponytail:` 다섯 | ClientIp:11, CartController:46, CheckoutController:64, OrdersController:49, Views:22 — 「설정이 없으면 한 버킷(RA-2)」으로 고친다 |
| `src/test/.../shared/OriginCheckTest.java`(새) | 아래 Task 2~5 의 시험 |
| `src/test/.../config/ConfigFileTest.java` | P4A-12, P4A-6(Broken 문구·`toString`) |
| `src/test/.../LauncherTest.java` | 설치 컨텍스트에 필터 없음, P4A-8 켜는 차례 + P4A-13 재시작(`exitHandler` 를 바꿔 끼울 수 있는 패키지라서) |

## Task 1 — P4A-5 Red 실측과 PA-7 한 줄

1. `OriginCheckTest` 에 P4A-5 시험을 먼저 쓴다. 설정 없음, `--spring.main.cloud-platform=kubernetes`.
   - XFF `203.0.113.66, 198.51.100.7` 를 붙인 관리자 로그인의 작업 로그 `ip` 가 `127.0.0.1` 이어야 한다.
2. **지금 코드 그대로** 돌린다. Red 면 실패 줄을 기록한다. Red 가 아니면 PA-7 의 전제가 틀린 것이니 멈추고 보고한다.
3. `application.properties` 에 한 줄을 넣고 Green.
4. 설정 있음 + kubernetes 변형(작업 로그 `ip` 가 198.51.100.7)은 Task 4 뒤에 더한다. 밸브가 XFF 를 고쳐 쓰는지는 변이 4 에서 본다.

## Task 2 — 설정 파일과 Launcher(PA-2, P4A-12, P4A-6)

- 시험(ConfigFileTest): 키 없음 → `""`. 빈 값·31자·안쪽 공백·비 ASCII → Broken, 문구에 `origin.secret` 이 있고 값은 없다.
  32자 → 그 값. 앞뒤 공백은 strip. `commit` → `load` 가 같다. 9인자 생성자로 `commit` 한 파일에 `origin.secret` 이 없다. `toString` 에 값이 없다.
- 검사 static 은 `OriginCheck` 에 두고 `ConfigFile` 이 부른다(스펙 PA-2). 이 Task 에서 클래스 뼈대만 만든다.
- Launcher 한 쌍은 Task 5 의 LauncherTest 가 지킨다.

## Task 3 — 거부 응답 함께 쓰기(PA-3)

- 동작이 바뀌지 않아 새 Red 가 없다. `RequestSizeLimitTest` 가 지킨다(헤더 넷·Problem Details).

## Task 4 — ClientIp 와 OriginCheck(PA-1·3·4·5·6)

단위 시험(`MockHttpServletRequest`, Docker 없음):
- 믿기: 한 줄·마지막 조각·`strip`·`::ffff:192.0.2.2` → `192.0.2.2`. 두 줄·`localhost`·`unknown`·`198.51.100.7:443`·빈 끝 조각·없음 → 믿지 않음.
- `key`(P4A-7): 같은 /64 둘은 같은 키, `2001:db8:1:3::1` 은 다른 키, IPv4 그대로, 못 읽는 값은 원래 글자.
- 생성자: 빈 값 → 꺼짐과 WARN 한 줄, 31자 → 예외이고 문구에 값이 없다(P4A-6), 32자 → 켜짐이고 출력에 값이 없다.
- 필터가 헤더 값을 strip 하지 않는다(앞뒤 공백 → 403). Tomcat 이 OWS 를 떼면 HTTP 로는 만들 수 없는 꼴이라 여기서 본다.

통합(설정 있음 컨텍스트 하나, 기본 한도 `startWith`):
- P4A-1: 경로 9개에 헤더 없이 403. 틀린 꼴(한 글자·31자·빈 값·대소문자·두 줄 중 첫 줄)도 403.
  응답은 Problem Details, 헤더 넷, `Set-Cookie` 없음. 거부된 로그인 20번 뒤 같은 XFF 와 XFF `127.0.0.1` 의 바른 로그인이 204.
  앞뒤 공백은 HTTP 로 보내 실제 결과를 적는다.
- P4A-3: 두 줄·끝 조각 넷·XFF 없음 → 400, 작업 로그 수가 그대로. 구멍 시험(버킷을 다 쓴 V 의 두 줄 로그인 → 400).
  두 줄은 `TestHttp.send` 의 머리 줄 두 개다(`header` 를 두 번 부른다).
- P4A-4(설정 있음): `X-Real-IP`·`Forwarded`·`CloudFront-Viewer-Address`·`True-Client-IP` 를 바꿔 보내도 작업 로그와 버킷이 XFF 마지막 값이다.
- P4A-11: 헤더 없는 `GET /api/health` 200. P4A-14: 헤더 없는 `%2F` 요청이 200 이 아니고 본문에 헬스 값이 없다.
- 필터 순서: `requestSizeLimit` < `originCheck` < `springSessionRepositoryFilter`.

별도 컨텍스트:
- P4A-4(설정 없음): XFF 와 위 넷을 보내도 작업 로그 `127.0.0.1`, 버킷 하나.
- P4A-5: 설정 없음·있음을 kubernetes 로 한 pg 에서 차례로 띄운다.

## Task 5 — 키 9줄과 회귀(PA-6, P4A-2·7·9·10, P4A-8·13)

- P4A-2: XFF `203.0.113.66, 198.51.100.7` 관리자 로그인 → 작업 로그 198.51.100.7. 앞 조각을 바꾼 실패 10번 → 11번째 429.
- P4A-7 통합: 같은 /64 두 주소의 실패 로그인이 한 버킷, 작업 로그에는 전체 주소.
- P4A-9: 로그인 → `/api/me` → CSRF 를 붙인 관리 쓰기(쪽 만들기 201).
- P4A-10: A 가 login-ip(10)·admin-ip(60)를 다 써도 B 의 로그인 204·관리 GET 200.
- LauncherTest: 설치 컨텍스트에 `OriginCheck` 빈이 없다.
- LauncherTest P4A-8·13(한 pg):
  1. 설정 없는 `ConfigFile` 로 띄우고 바른 헤더·XFF 로그인 → 204, 작업 로그 `127.0.0.1`.
  2. 같은 값을 넣은 `ConfigFile` 로 다시 띄우고 같은 요청 → 204, 작업 로그는 XFF 마지막 값.
  3. `Restart` 빈의 `request()` 로 재시작(사이트 유형 전환이 타는 `restartRunning` 과 같은 길) → 헤더 없음 403, 바른 헤더 204.
     `exitHandler` 를 바꿔 끼우고, 새 컨텍스트(`Launcher.current()`)를 닫은 뒤 pg 를 멈춘다.
- 기존 시험 P4A-8 목록(PostsApiTest·MailApiTest·PasswordResetApiTest·InstallApiTest)은 고치지 않고 전체 시험에서 녹색이어야 한다.
- 9줄 가운데 통합 시험이 덮는 것은 로그인 한 줄(+ 관리 한도)뿐이다. 나머지 줄의 Red 는 없다(미검증으로 적는다).

## Task 6 — 전체 시험·변이·문서

1. 백엔드 전체 `nice -n 19 mise exec -- ./mvnw -q -B test`(백그라운드 하나). 셸 `for t in tests/*.test.sh; do bash "$t" || exit 1; done`.
2. 변이(그 클래스만 `-Dtest=OriginCheckTest`):

| # | 변이 | Red 가 나야 할 시험 |
|---|---|---|
| 1 | 비밀 대조를 늘 참으로 | P4A-1 |
| 2 | XFF 줄 수 검사를 뺀다 | P4A-3 두 줄·구멍 |
| 3 | 마지막 조각 대신 첫 조각 | P4A-2 |
| 4 | `forward-headers-strategy` 줄을 뺀다 | P4A-5 |

3. `docs/decisions.md` 끝에 「Phase 4-A 구현 결과」(「사용자 확인 항목」·「미실행」 두 절). 개요 4-A 절에 결과 한 줄.
