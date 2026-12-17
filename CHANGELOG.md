# CHANGELOG

판은 릴리즈 때 jar(`-Drevision`)와 프런트(`ONDOLITHJ_VERSION`)에 같게 넣는다(Phase 4-G, `docs/deploy.md` 1절). 기본 판은 `0.0.1-SNAPSHOT` 이다. 릴리즈가 생기면 판마다 절을 만든다.

## 표시 규칙(NFR-307·308)

- 마이그레이션은 앞으로만 간다(NFR-303). 업그레이드한 뒤 옛 판으로 돌아가는 길은 업그레이드 전 백업의 복원뿐이다(`docs/deploy.md` 9절).
- **[되돌릴 수 없음]** 실행하면 원래 데이터가 사라져 반대 SQL 로 되살릴 수 없는 마이그레이션.
- **[트랜잭션 밖]** Flyway 가 트랜잭션 없이 돌리는 문장(`CREATE INDEX CONCURRENTLY`, 트랜잭션을 끈 스크립트 설정 등)이 든 마이그레이션. 중간에 실패하면 일부만 적용된 채로 남는다.
- **[파괴적 변경: 사이트]** 사이트 저장소가 기댈 수 있는 약속 — 백엔드 패키지 `dev.ondolithj.site` 와 프런트 `src/extension/api.ts` — 을 호환되지 않게 바꾼 변경. 사이트 저장소는 코어 태그를 올리기 전에 이 표시를 본다(사이트 확장 스펙 2.3).

## 미출시

마이그레이션 V1~V37(`src/back/src/main/resources/db/migration`).

### [되돌릴 수 없음]

- **V12 `signup`**: `UPDATE users SET email_verified_at = now() WHERE email_verified_at IS NULL`. 이메일 인증 이전의 계정(설치 관리자 포함)이 잠기지 않게 인증 시각을 채운다. 어느 계정이 원래 비어 있었는지는 남지 않는다.
- **V34 `grant_theme_key`**: `DELETE FROM role_permissions WHERE theme_screen IS NOT NULL`. V33 의 테마 화면 범위 부여(테마 키 없음)를 지운다. 어느 테마에서 준 부여였는지 행에도 작업 로그에도 없어서 채우지 않고 지운다. 권한은 줄기만 하고(fail-closed), 필요하면 A-403 에서 다시 준다.
  - V32 이하에서 바로 올라가는 설치에는 그런 행이 없다. V33 을 돌린 DB 에만 해당한다.

### [트랜잭션 밖]

- 없다. 모든 마이그레이션이 Flyway 기본값대로 마이그레이션마다 트랜잭션 하나로 돈다.
- 근거(2026-12-18 grep, V1~V37 37파일):
  - `CONCURRENTLY`·`ADD VALUE`·`VACUUM`·`executeInTransaction` 이 든 파일이 0개다.
  - 마이그레이션 폴더에 `.sql` 말고 다른 파일(스크립트 설정 `*.sql.conf`)이 없다.
  - `application.properties` 와 Java 코드에 `spring.flyway.*` 설정이 없다. 설치는 `Flyway.configure()` 에 데이터 소스와 위치만 주어 돌린다(`InstallService`).

### 참고 — 데이터 손실이 아닌 것

- V13·V28·V29·V30·V33·V34 의 `DROP CONSTRAINT`·`DROP TRIGGER` 는 같은 파일에서 바뀐 제약·트리거를 다시 만든다. 스키마만 바뀐다.
- V33 은 테마 선언 크기 상한을 4,096 → 131,072 B 로 넓히고, 표 `theme_screen_values` 와 권한 `theme.edit_content`(operator 에 전역), `role_permissions.theme_screen` 칸을 더한다. 지우는 행은 없다.
- V26 은 권한 `order.update` 의 설명 문구만 바꾼다.
- V35 는 표 `social_accounts`(소셜 연결, 사용자 삭제에 CASCADE)를 더한다. 지우는 행은 없다.
- V36 은 빈 표 `api_keys`(사이트 확장의 앱 키, 발급자 삭제에 SET NULL)를 더한다. 코어만 쓰는 설치에도 생긴다. 지우는 행은 없다.
- V37 은 빈 표 `app_login_codes`(앱 문자 로그인의 인증번호 해시)·`app_sessions`(앱 토큰 해시)를 더한다. 코어만 쓰는 설치에도 생긴다. 지우는 행은 없다.
- V10 의 `themes_not_builtin` 제약은 `NOT VALID` 다. 이미 있던 행은 검사하지 않는다.
- **V31 은 기존 교환 행을 옮기지 않는다.**
  - V30 까지의 판에서 「교환한 품목에 환불」을 이미 만든 DB 가 V31 로 올라가면, 그 품목의 남은 수량 반품 요청이 영구히 422 다(`docs/decisions.md` M-1).
  - 그래서 첫 릴리즈는 V31 까지 함께 낸다. 3-H3 이 3-H2 보다 늦게 나가면 안 된다.

### 업그레이드 때 알아야 할 것

- **새 서버 전제**
  - 관리자 백업(A-604)이 `pg_dump` 를 부른다. 서버에 `postgresql-client-18`(DB 와 같은 판 이상)이 있어야 한다. 없으면 백업 만들기만 실패하고 앱은 뜬다(`docs/deploy.md` 7절).
  - 백업 폴더 `backup.dir`. 설정 파일에 없으면 설정 파일 옆 `backups` 다. 앱이 처음 만들 때 0700 이고, 이미 있던 폴더는 권한을 바꾸지 않는다. 기본 배치(`/opt/ondolith-j`)면 systemd `ReadWritePaths` 를 바꾸지 않아도 된다.
- **새 의존성**: AWS SDK for Java 2.61.1(`s3`·`apache5-client`, Netty 전송은 뺐다). 업로드 저장소를 S3 로 바꿀 때만 클라이언트를 만든다(A-210).
- **새 의존성**: `spring-security-oauth2-client`(판은 Spring Boot 가 관리, 지금 7.1.2). 따라 들어오는 것: `spring-security-oauth2-core` 7.1.2, `com.nimbusds:oauth2-oidc-sdk` 11.38.2, `nimbus-jose-jwt` 10.9.1, `content-type` 2.3, `lang-tag` 1.7, `jcip-annotations` 1.0-1, 시험 범위에서 실행 범위로 옮긴 `json-smart`·`accessors-smart` 2.6.0, `asm` 9.7.1. OSV(2026-12-17) 알려진 취약점 0건. 소셜 로그인(구글·카카오·네이버)의 토큰 교환·사용자 정보 부품만 쓰고 `oauth2Login` 필터는 쓰지 않는다.
- **Turnstile·GA4(6-G)**: 키·측정 ID 를 넣기 전에는 바깥 요청도 스크립트도 없다.
  - A-201 「자동 입력 방지」에 사이트 키와 비밀 키를 둘 다 넣으면 가입·비밀번호 찾기·새 글·댓글이 Cloudflare Turnstile 확인을 요구한다. 서버가 `challenges.cloudflare.com` 으로 HTTPS 를 나가야 한다. 확인할 수 없으면(불통·비밀 키 오류·저장된 비밀 키를 열 수 없음) 그 폼은 502 로 거절된다.
  - A-211 에 GA4 측정 ID 를 넣으면 공개 화면에 gtag.js 가 실린다. GA4 속성의 향상된 측정에서 「브라우저 기록 기반 페이지 변경」을 꺼야 한다 — 켜 두면 화면을 옮길 때마다 질의까지 든 전체 주소가 간다.
- **카카오맵 지도 블록(6-H)**: 글·페이지 편집기에 「지도 넣기」가 생겼다. 본문에는 `<div data-map="kakao" data-lat data-lng data-zoom [data-label]>` 빈 블록만 남는다(스크립트·키 없음).
  - A-201 에 카카오맵 JavaScript 키를 넣어야 편집기에서 지도를 고르고 글 화면에 지도가 그려진다. 키는 페이지에 실리는 공개 값이다(`/api/site` 의 `kakao_map_key`). 카카오 개발자 콘솔에 사이트 도메인을 등록하는 것은 운영자 몫이다(`docs/deploy.md`).
  - 키가 없거나 SDK 를 받지 못하면 지도 자리에 이름과 카카오맵 링크만 나온다. 키가 있어도 지도 블록이 없는 화면에서는 SDK 를 싣지 않는다.
- **소셜 로그인**: 관리자 「소셜 로그인」(A-206)에서 켜기 전에는 꺼져 있다. 켜려면 프로바이더 콘솔에 화면의 콜백 주소(`<사이트 주소>/api/auth/social/<프로바이더>/callback`)를 등록한다. 서버가 프로바이더(`accounts.google.com`·`oauth2.googleapis.com`·`openidconnect.googleapis.com`·`kauth.kakao.com`·`kapi.kakao.com`·`nid.naver.com`·`openapi.naver.com`)로 HTTPS 를 나가야 한다.
- **사이트 확장(PR1)**: 코어만 쓰는 설치는 동작이 같다 — 빈 표 `api_keys` 만 생긴다. 사이트 저장소가 `dev.ondolithj.site.SiteLauncher` 로 만든 실행 jar 에서만 앱 API(`/api/app/**`, 머리글 `X-Ondolith-App-Key`, 기본 꺼짐)와 관리자 「커스텀 API」(A-213)가 있다.
  - 백엔드 빌드가 `target/ondolith-j-<판>-plain.jar`(클래스만 든 보통 jar)를 하나 더 낸다. 릴리즈·배포는 지금처럼 실행 jar 하나다.
- **사이트 확장(PR2) — 사이트 관리자 화면·권한**: 코어만 쓰는 설치는 동작이 같다. `/api/admin/system`(A-602)의 `site` 칸은 사이트 jar 에만 있다.
  - 사이트 jar 에서만: 사이트가 등록한 권한(`site.한마디`)이 기동 때 권한 표에 들어간다(이름만 고치고 지우지 않는다). 역할 편집기(A-404)가 키 옆 이름과 함께 주고 빼며, 모두가 갖는 역할(member·anonymous)과 게시판 범위로는 줄 수 없다. 관리자 메뉴 맨 앞에 「사이트」 묶음이 생긴다.
  - 사이트 jar 에서 코어 jar 로 되돌려도 뜬다. 권한 표의 `site.*` 행과 그 부여는 남고 권한으로는 효력이 없다. 다만 남은 `site.*` 가 든 역할은 최고 관리자만 사용자에게 주거나 뺄 수 있고, 그런 역할을 가진 비활성 계정은 최고 관리자만 다시 열 수 있다. 남은 부여는 최고 관리자가 A-404 에서 뺀다. 같은 키를 다시 등록하면 남은 부여가 살아나므로, 키를 뺄 때는 역할의 부여도 뺀다.
  - 사이트가 기댈 수 있는 약속에 더했다: `SitePermission`·`SiteExtension(permissions)`·`@SiteAdmin`·`SiteAdminTools`, 프런트 `src/extension/api.ts`. 만드는 법은 `docs/deploy.md` 14절.
- **사이트 확장(PR3) — 앱 문자 로그인·문자(SMS) 설정**: 코어만 쓰는 설치는 동작이 같다 — 빈 표 둘(V37)만 생긴다.
  - 사이트 jar 에서 사이트가 `SiteExtension.phone`(PhoneLookup)을 주면 `POST /api/app/auth/code|verify|logout` 이 열린다. 없으면 앱 키를 확인한 뒤 404 다. `@AppApi(PERSON)` 처리기는 `X-Ondolith-Session` 의 앱 토큰(유휴 180일)이 유효할 때만 열리고, 아니면 401 「로그인이 필요합니다」다.
  - 인증번호 문자는 사이트의 `SiteExtension.sms`(SmsSender)로, 없으면 관리자 「문자(SMS)」(A-215)의 네이버 클라우드 SENS 설정으로 보낸다. SENS 를 쓰면 서버가 `sens.apigw.ntruss.com` 으로 HTTPS 를 나가야 한다. 설정이 비어 있으면 인증번호 요청은 202 인데 문자가 나가지 않는다 — 기동 로그 WARN 한 줄과 A-215 경고로만 알 수 있다.
  - 문자 상한은 코드 상수다: 요청 IP 시간 20통, 번호 10분 3통·하루 10통, 확인 IP 10분 30번. 메모리라 재시작하면 풀린다. 보내지 못한 인증번호 문자는 작업 로그 `sms.failed`(가린 번호)로 남는다.
  - 관리자 백업(A-604)의 덤프에서 인증번호 표(`app_login_codes`)의 데이터는 뺀다. 앱 토큰 표는 들어가므로, 백업 뒤에 끊은 앱 토큰은 복원하면 되살아난다(`docs/deploy.md` 9절).
  - 사이트가 기댈 수 있는 약속에 더했다: `Auth.PERSON`, `PhoneLookup`·`SmsSender`·`AppSessions`·`Phones`, `SiteExtension(permissions, phone, sms)`(한 인자 생성자는 그대로). `AppCaller.subject()` 는 이제 토큰이 유효할 때 대상을 담는다. 만드는 법은 `docs/deploy.md` 14절.
- **동작 변화**
  - 메일(SMTP) 호스트가 IPv6 링크 로컬(`fe80::/10`)이나 `fd00:ec2::254` 로 풀려도 `blocked` 다. 전에는 IPv4 169.254/16 만 막았다. S3 와 같은 판정을 쓴다.
  - A-402 강제 재설정과 탈퇴가 그 계정의 소셜 연결을 함께 지운다.
  - 새 설정 키(없으면 기본값): `ondolithj.rate-limit.social-ip`(소셜 로그인 시작·콜백, IP 분당 20), `ondolithj.social.connect-timeout`(5s)·`ondolithj.social.read-timeout`(10s), `ondolithj.turnstile.connect-timeout`(5s)·`ondolithj.turnstile.read-timeout`(10s).
  - CSP(빌드 `<meta>`·껍데기 헤더)를 넓혔다. 키가 없는 설치에도 같다: `script-src` 에 `https://challenges.cloudflare.com`·`https://www.googletagmanager.com`, `frame-src` 는 `'none'` 에서 `https://challenges.cloudflare.com`, `img-src` 에 `https://www.googletagmanager.com`·`https://*.google-analytics.com`, `connect-src` 에 그 둘과 `https://*.google.com`. 6-H 는 `script-src` 에 `https://dapi.kakao.com`·`https://*.kakaocdn.net`, `img-src` 에 `https://*.kakaocdn.net`, `connect-src` 에 `https://dapi.kakao.com` 을 더했다. 결제 문서(`pay.html`)의 CSP 는 그대로다.
  - `/api/site` 에 `turnstile_site_key`·`ga4_id` 칸이 생겼다(꺼져 있으면 null).
  - NFR-103 을 고쳤다. 백업 만들기 동안에만 `pg_dump` 자식 프로세스가 돌고, 상주 프로세스는 없다. 자동 백업(6-E, 기본 꺼짐)은 같은 JVM 의 스케줄러가 1분마다 본다.
