# Phase 4 배포 패키징 — 범위·나누기·결정 필요 (개요)

작성: 2026-12-15, Phase 4 기획 담당(역할 에이전트). **사용자 확인 전.** 브랜치 `feat/phase4-overview`.

- 이 문서는 스펙이 아니라 개요다. Phase 4 를 하위 단계로 나누고, 스펙을 쓰기 전에 정할 것을 모았다. 하위 단계마다 `superpowers:brainstorming` → 스펙 → 사용자 승인 → 계획 → TDD 순서로 진행한다(CLAUDE.md).
- 문서만 썼다. 코드·빌드·시험·CI·Docker·측정·AWS 는 건드리지 않았다. 사용자에게 묻지 않았고, 모르는 것은 3절 「결정 필요」에 올렸다. 3.1 「사용자 몫」은 답을 받기 전에 그 영역을 만들지 않는다.
- 「확인」은 파일·코드를 직접 읽은 것이고 `파일:줄` 을 붙였다. 「추정」은 보지 않은 판단이다. AWS·GitHub·Spring Boot 문서는 이번에 열지 않았으므로 그 동작에 관한 말은 모두 추정이다. **이번 작업에서 잰 숫자는 없다.**
- 읽은 것
  - 이 저장소: `docs/request-core.md`(1·2·4절, 3.8, 7절 — Phase 4 행 326), `docs/decisions.md`(D-1~D-4 와 「Phase 4」 언급 전부 — `grep -n`), `docs/measure-lightsail.md`(「Phase 4 필수 항목 후보」, 「Phase 3 끝」), Phase 0 스펙 1·2.5절, Phase 3 개요 2.0절.
  - 원문(읽기만): `81-work-breakdown.md` Phase 4, `72-deploy-lightsail.md` 전체, `70-operations.md`(릴리즈·헬스·메트릭·Docker 절), `86-security-performance-checklist.md`.
  - 원문 86 에는 「Phase 4」라는 글자가 없다. 그래서 6절(운영 환경), 8절(HTTP·런타임), 1.12·3.7·3.11·4.8 행을 Phase 4 에 해당하는 행으로 읽었다.
- 줄인 이름
  - `phase0-design.md` 는 `docs/superpowers/specs/2026-11-11-phase0-design.md` 다.
  - `phase3-commerce-overview.md` 는 `docs/superpowers/specs/2026-12-10-phase3-commerce-overview.md` 다.
  - 백엔드 코드는 `src/back/src/main/java/dev/ondolithj/` 아래에 있다. 시험은 `src/back/src/test/…`, 프런트는 `src/front/` 아래다.
  - `원문 NN:줄` 은 ondolith `docs/` 의 그 번호 문서다.

## 1. 입력 — 항목 표

「결정」 칸의 U# 는 사용자 몫(3.1), R# 은 역할 몫(3.2)이다. 「—」는 이미 정해진 항목이다.

| # | 항목 | 출처 `파일:줄` | 하위 단계 | 결정 |
|---|---|---|---|---|
| 1 | 같은 출처: CloudFront 하나에 S3 와 `/api/*` 를 붙인다 | request-core.md:253 | 4-E·4-F | — |
| 2 | `/api/*` 는 캐시하지 않는다. 쿠키와 필요한 헤더는 원본으로 넘긴다 | request-core.md:254, 원문 72:174-181 | 4-E·4-F | — |
| 3 | 원본 우회 차단: CloudFront 를 거치지 않은 요청을 API 가 거부한다 | request-core.md:255, decisions.md:34 | 4-A | R1 |
| 4 | 프록시 뒤 IP(D86 1.12). 모든 IP 버킷이 사이트 전체에서 하나가 된다: 로그인·관리자·reset·signup·담기·비회원 주문·조회, 작업 로그 `ip` | decisions.md:153 (같은 갈래: 2781·3050·5730·5972·6831), ClientIp.java:11-14 | 4-A | R2 |
| 5 | IPv6 /64 묶기, 조회수 키, 제한기 키 상한 | decisions.md:1907·4001·5938·7091 | 4-A | R2 |
| 6 | Tomcat 스레드·연결 시한이 없다(원문은 헤더 10초·읽기 30초·쓰기 60초·유휴 120초) | decisions.md:4857, 원문 86:177 | 4-B | R3 |
| 7 | IP 단위 한도: 검색·공개 목록, 계정 여럿으로 업로드 자리를 쥐는 것, 글 작성 한도 없음(M-7) | decisions.md:4004·4591·4825·5043, SearchController.java:29, measure-lightsail.md:642 | 4-B | R4 |
| 8 | A-508 대사 예산 20초에 조회 하나의 시한 30초를 더하면 50초다(계산). CloudFront 기본 응답 시한 30초를 넘는다 | ReconcileController.java:51·137, TossGateway.java:46, 원문 72:182, 원문 86:185 | 4-B | R5 |
| 9 | 동시 요청의 합, 1 MiB 안의 큰 JSON → 앞단(WAF) 한도 | decisions.md:587·6223 | 4-E·4-F | — |
| 10 | NFR-305: `--version` 과 헬스가 두 판을 보인다 | decisions.md:37 | 4-C(jar)·4-D(프런트 판)·4-G | U8 |
| 11 | 헬스가 DB 연결을 반영하고 내부 구조는 드러내지 않는다(W4-05) | 원문 81:373, 원문 70:472-479 | 4-C | U8 |
| 12 | D-2 ①: Spring 이 S3 의 `index.html` 에 제목·OG·canonical·JSON-LD 를 넣는다. 이스케이프하고, 비공개 값은 싣지 않으며, 세션별로 캐시하지 않는다 | decisions.md:14-21 | 4-D | — |
| 13 | 껍데기를 가져오는 방법과 jar·프런트 판 어긋남 | decisions.md:27 | 4-D | R6·R7 |
| 14 | HTML 문서 요청을 모두 Spring 으로 보내면 대기 화면과 부딪힌다. 설치 컨텍스트는 S3 위치를 모른다 | decisions.md:41-42, phase0-design.md:146-148 | 4-D·4-F | U7 |
| 15 | Q2: 없는 페이지의 HTML 404 상태, `sitemap.xml`·`robots.txt`, 기본 설명 설정 | decisions.md:444·490·4967 | 4-D | — |
| 16 | `GuardCheck` 의 첫 마디 거부를 `/{slug}` 껍데기 처리기 앞에서 좁힌다 | decisions.md:598, GuardCheck.java:181 | 4-D | — |
| 17 | U4 FOUC: 첫 응답에 테마를 싣는 일을 다시 본다 | decisions.md:1570, PublicShell.tsx:11 | 4-D | R14 |
| 18 | BQ27 글 본문 링크의 `nofollow` | decisions.md:3289 | 4-D | U12 |
| 19 | 보안 헤더를 API 와 프런트 양쪽에. 공개 HTML 의 `frame-ancestors`, HSTS | request-core.md:230, decisions.md:161·580, vite.config.ts:9, 원문 86:89 | 4-D(Spring 껍데기)·4-E | — |
| 20 | 응답 압축은 앞단에서 한다 | phase0-design.md:78, 원문 86:187 | 4-E | R9 |
| 21 | 원본 TLS·인증서(CloudFront→Lightsail) | phase0-design.md:78, 원문 72:176 | 4-E | U6 |
| 22 | JVM 힙·스택, systemd 유닛(`ProtectSystem=strict`) | phase0-design.md:78, 원문 72:24-71, 원문 86:144 | 4-E | U5 |
| 23 | 시간대를 설치 때 맞춘다(서울 리전도 기본은 UTC) | request-core.md:205, 원문 72:17 | 4-E | — |
| 24 | 배포 문서에 넣을 것: `site.url` 은 https, 나가는 25번 포트(추정), SPF·DKIM·DMARC | decisions.md:2001·2522 | 4-E | — |
| 25 | 재설정 쿠키 값이 토큰 원문이다 → CDN·프록시의 쿠키 로깅을 끈다 | decisions.md:2592 | 4-E | — |
| 26 | RI-4: 관리자 한도(IP 당 분당 60)를 창고 작업이 함께 쓴다 → 운영 문서에 한 줄 | decisions.md:7752-7755 | 4-E | — |
| 27 | 웹훅 경로를 WAF 에서 빼고, 웹훅 주소를 등록한다 | 원문 72:196-200, decisions.md:6539 | 4-E | — |
| 28 | 백업 3종(DB·설정·업로드)을 손으로 뜨는 절차. 업그레이드 ① 단계. 앱 안의 백업 기능은 Phase 6 | 원문 72:204-235, decisions.md:61, request-core.md:327 | 4-E | — |
| 29 | NFR-301·304: 업그레이드 3단계, 설정·업로드·테마가 바뀌지 않는다 | decisions.md:35-36·61 | 4-E(문서)·4-I(실측) | — |
| 30 | CHANGELOG(NFR-307·308): 되돌릴 수 없는 마이그레이션과 트랜잭션 밖 마이그레이션을 표시한다(W4-03) | 원문 81:371, decisions.md:61 | 4-E | — |
| 31 | 모니터링: 로그 표, 실기동 로그에 DSN·비밀이 없음을 확인(W4-12, 원문 위험 「로그 설계」) | 원문 81:380·402, 원문 72:258-277, 원문 86:149 | 4-E | — |
| 32 | 메트릭 노출(W4-06), Docker 이미지(W4-07) | 원문 81:374-375, 원문 70:481·499 | 4-E | R8 |
| 33 | 설치 문서(W4-09), 배포 가이드(W4-10) | 원문 81:377-378, README.md:29-31 | 4-E | — |
| 34 | NFR-102 산출물 둘, jar 에 프런트를 넣지 않는다 | decisions.md:26·32 | 4-G | — |
| 35 | jar 판 체계가 없다(`0.0.1-SNAPSHOT`) | pom.xml:13 | 4-G | R11 |
| 36 | 프로덕션 소스맵을 올릴지 | request-core.md:214 | 4-G | U9 |
| 37 | 릴리즈 파이프라인(W4-01) | 원문 81:369, request-core.md:29 | 4-G·4-H | U1·U2 |
| 38 | 릴리즈 전 취약점 게이트(W4-02). 건너뛰면 중단된다 | 원문 81:370, 원문 70:107-110, 원문 86:147, request-core.md:222 | 4-H | R10 |
| 39 | NFR-306: linux/amd64·arm64 JRE 에서 같은 시험이 통과한다 | decisions.md:38 | 4-H | R13 |
| 40 | CI 트리거는 `pull_request` 만, 권한은 read, 비밀은 Secrets 에만 | CLAUDE.md:26, request-core.md:215-219, ci.yml:5-9 | 4-H | U1·U3 |
| 41 | AWS 자원을 만들지 않는다 | CLAUDE.md:63 | 4-F·4-I | U4 |
| 42 | D-4 티어 보류. 512MB(S6·S7·M7)는 네 번째로 미측정 | decisions.md:44-47, measure-lightsail.md:671 | 4-I | U5 |
| 43 | 기능을 붙이면 다시 잰다 | CLAUDE.md:67 | 4-I | — |
| 44 | 업그레이드·다운그레이드 실측(W4-11), 제3자 배포(W4-13, 사람만 할 수 있다) | 원문 81:379·382·386-388 | 4-I | U4·U14 |
| 45 | 카카오 공유 디버거로 미리보기 확인 | decisions.md:17 | 4-I | U4 |
| 46 | 같이 내야 하는 묶음: 3-D·3-E 를 함께 낸다. 3-H3 이 3-H2 보다 늦게 나가면 안 된다 | phase3-commerce-overview.md:229, decisions.md:6259·6537·7724 | 4-H(첫 릴리즈 조건) | — |
| 47 | 운영 전 조건 R-9 ②: CQ2 수동 실측(결제창·CSP·웹훅) | decisions.md:6260·6538-6540 | 운영 전(사용자) | U16 |
| 48 | `main` 에 없는 커밋 30개(이 개요 커밋 전 기준). CI 를 거치지 않았다 | `git log main..HEAD`(확인), measure-lightsail.md:669 | 전제 | U15 |
| 49 | Q22 썸네일·상품 이미지 `no-store` 를 CDN 배포 때 다시 볼지 | measure-lightsail.md:643, decisions.md:447·891 | — | U10 |
| 50 | 상품 목록 1쪽이 61~62 req/s | decisions.md:7900, measure-lightsail.md:704 | 4-B | U11 |
| 51 | W4-14 홈을 사이트 유형에 맞춰 채우기. 지금 `HomePage.tsx` 에 상품·글 참조가 없다(grep 0) | 원문 81:381 | — | U13 |
| 52 | W4-04 기본 테마 42종 | 원문 81:372 | 해당 없음(D-1 (가), decisions.md:5-10) | — |
| 53 | 소셜 로그인(EQ26) | decisions.md:1923 | 범위 밖 | — |
| 54 | Q12 헬스에 판을 노출할지 | decisions.md:182 | 4-C | U8 |
| 55 | NFR-103 크론·큐는 같은 JVM 안의 스케줄러 | decisions.md:33 | 이미 있음(4절) | — |
| 56 | FR-101~110 미설치 때 설치 API 밖은 404 | decisions.md:39 | 이미 있음(4절) | — |

## 2. 하위 단계

순서 규칙: 앱 소스만 건드리는 단계(4-A~4-D — 빌드 설정·`.github/` 제외)를 먼저 하고, 문서(4-E)와 AWS(4-F)가 뒤를 잇는다. 빌드 설정(4-G)과 `.github/`(4-H)는 마지막에 둔다. 지금 CI 를 거치지 않은 커밋이 쌓여 있으므로, CI 를 바꾸는 커밋이 그 더미와 섞이지 않게 하려는 것이다.

「가짜 origin」은 두 가지로 쓴다.
- (ㄱ) git 원격: bare 저장소를 `origin` 으로 둔다.
- (ㄴ) 루프백 대역: 루프백 HTTP 서버가 CloudFront 의 헤더를 흉내 내거나 S3 의 `index.html` 을 흉내 낸다.

CloudFront·S3 자체의 동작은 어느 쪽으로도 검증되지 않는다. 그 부분은 「미실행」이다.

- **전제(U15)** — 쌓인 30커밋을 PR·CI 로 `main` 에 넣는다. push 는 사용자 승인 뒤에만 한다. Phase 4 코드는 그 위에서 시작한다.
- **4-A 믿을 프록시와 원본 확인** (서버 코드)
  - 무엇을: 원본 확인 필터(#3)를 두고, `ClientIp` 한 곳(#4·#5)만 고친다.
  - 검증: (ㄴ)로 한다. 헤더가 없거나 틀리면 403 이고, 맞는 연결만 방문자 IP 를 버킷 키로 쓴다. IPv6 은 /64 로 묶는다.
  - 선행: 전제.
  - 결과(2026-12-15): 구현했다(`OriginCheck`·`ClientIp.key`·`origin.secret`·`forward-headers-strategy=none`). RA-1~6 은 사용자 확인 전이다. 백엔드 전체 시험은 녹색이고 변이 넷이 Red 다. E2E·실제 CloudFront 는 미실행이다. 자세한 것은 decisions.md 「Phase 4-A 구현 결과」.
- **4-B 시한과 IP 단위 한도** (서버 코드)
  - 무엇을: Tomcat 시한(#6), 검색·공개 목록·글 작성 IP 한도(#7·#50), A-508 예산을 30초 안으로(#8).
  - 선행: 4-A — IP 키가 옳아야 한도가 뜻을 가진다.
  - 결과(2026-12-15): 구현했다(유휴 시한 20초·`max-swallow-size=0`·IP 한도 셋·첨부 동시 8·A-508 조회 5초). RB-n 은 사용자 확인 전이고, RB-5 는 IP 한도만 만들었다. E2E·실제 CloudFront 는 미실행이다. 자세한 것은 decisions.md 「Phase 4-B 구현 결과」.
- **4-C 판 보고와 헬스** (서버 코드)
  - 무엇을: `--version`, 헬스의 DB 반영(#10·#11). 판 노출은 U8 의 답을 따른다.
  - 결과(2026-12-15): `--version`(jar 판) 만 만들었다. 헬스의 DB 반영(#11)과 판 노출(U8)은 남았다.
- **4-D 공개 HTML 껍데기 — D-2 ①** (서버 코드 + 프런트 소스 일부)
  - 무엇을: #12~#19. 껍데기에 든 프런트 판을 헬스가 함께 보인다(#10).
  - 검증: (ㄴ)으로 한다. 루프백 정적 서버를 S3 처럼 두고 메타 주입·이스케이프·404·판 어긋남을 시험한다.
  - 판별 경로 껍데기(R7)와 그 안의 프런트 판은 시험이 손으로 만든다. 실제 빌드 산출물과의 연결은 뒤의 4-G 가 한다.
  - 크다. 스펙에서 껍데기·메타·404 와 sitemap·robots·설정으로 둘로 나눌 수 있다.
  - 선행: U7.
  - 결과(2026-12-16): 4-D1 을 구현했다(껍데기 가져오기·전용 체인·내용 메타·404 껍데기·판 보고). U7 (나)·U8 (나)·R6·R7 은 추천안으로 만들었고 사용자 확인 전이다. 백엔드 전체 2291건·프런트 1234건이 녹색이고, 변이는 E2E 것과 감싸기 필터로 녹색이 된 Task 3 의 하나를 빼고 Red 다. E2E(CI 몫)·실제 CloudFront·S3 는 미실행이고, 4-D2(sitemap·robots·기본 설명·R14)는 남았다. 자세한 것은 decisions.md 「Phase 4-D1 구현 결과」.
  - 결과(2026-12-16, 4-D2a): sitemap·robots·A-201 기본 설명을 구현했다(RD-11 (가) 추천안 — 사용자 확인 전). 백엔드 전체 2300건·프런트 1237건이 녹색이고 변이 아홉이 모두 Red 다. E2E 미작성, R14 테마는 4-D2b 로 남았다. 자세한 것은 decisions.md 「Phase 4-D2a 구현 결과」.
  - 결과(2026-12-16, 4-D2b): R14 테마를 공개 껍데기에 실었다(`<html>` 속성·`#theme-boot`, `/admin`·404 제외, RD-10 (가) 추천안 — 사용자 확인 전). `PublicShell` 은 첫 응답까지 껍데기의 테마를 두고, 받거나 셸이 사라지면 지운다. 백엔드 전체 2310건·프런트 1246건·셸 7파일이 녹색이고 변이 여덟이 Red 다. E2E 와 실제 브라우저의 FOUC 는 미실행이다. 자세한 것은 decisions.md 「Phase 4-D2b 구현 결과」.
- **4-E 운영 문서** (문서만 — `docs/`, `CHANGELOG.md`)
  - 무엇을: #1·#2·#9·#19~#33, 그리고 #29 의 절차.
  - 실기동 로그에 비밀이 없는지는 로컬 Docker 의 jar 로 확인할 수 있다. Lightsail 에서의 확인은 미실행이다.
  - 결과(2026-12-15): `docs/deploy.md`·`CHANGELOG.md` 를 썼다. 설치·백업·업그레이드(V31→V32)·복원·`origin.secret`·TLS·로그 검사는 로컬 Docker 로 돌려 확인했고, AWS·systemd 는 미실행이다. 기동 로그에 JDBC 주소가 찍히는 것 등 사용자 확인 항목은 decisions.md 「Phase 4-E 구현 결과」.
- **4-F AWS 구성 기술** (문서 표 또는 스크립트 — R12·U4)
  - 무엇을: CloudFront 동작(behavior)·캐시·오리진 요청·응답 헤더 정책, S3 접근, Lightsail 방화벽. 쓸 수는 있지만 결과는 「미실행」이다.
  - 결과(2026-12-16): `docs/aws-config.md` 에 콘솔 값을 표로 썼다(스크립트 없음 — R12). 원본 둘·origin group·동작 넷·S3·WAF·Lightsail·로그·켜는 차례를 담았고, `docs/deploy.md` 의 4절 임시안(CloudFront Function)을 걷어 냈다. AWS 는 모두 미실행이고 값은 사용자 확인 전이다. 자세한 것은 decisions.md 「Phase 4-F 구현 결과」.
- **4-G 릴리즈 산출물 빌드 설정** (`pom.xml`·`vite.config.ts`)
  - 무엇을: jar 판(#35), 프런트 판 새기기(#10), 소스맵(#36), 판별 경로(R7).
  - 서버 쪽 판 보고(4-C)와 단계를 나눈 것은 순서 규칙 때문이다.
  - 결과(2026-12-16): jar 판은 `${revision}`(`-Drevision=<판>`, 기본 `0.0.1-SNAPSHOT`, flatten 없음), 프런트는 `ONDOLITHJ_VERSION` 판을 `index.html` 에 새기고 `dist/assets/shell/<판>/index.html` 을 만든다. 소스맵은 `false` 를 적었다. 백엔드 전체 2303건·프런트 1243건·셸 6파일이 녹색이고 변이 여덟이 Red 다. AWS 업로드는 미실행이다. 자세한 것은 decisions.md 「Phase 4-G 구현 결과」.
- **4-H 릴리즈 workflow·취약점 게이트·두 아키텍처** (`.github/`·`scripts/`)
  - 무엇을: #37~#40, #46. 첫 릴리즈는 3-D·3-E·3-H3(V31)가 모두 든 `main` 커밋에서만 만든다.
  - 검증: (ㄱ)로 태그·릴리즈 스크립트를 시험한다. 실제 Release·push 는 U1·U2 의 답이 나온 뒤에 한다.
  - 결과(2026-12-16): `scripts/release.sh <판>` 을 만들었다(U1 (가)·U3 (가) 추천안 — `.github/` 그대로, Secrets 0). 막는 것은 판·SNAPSHOT·dev, 더러운 트리, main 아님, 태그, V31 없음, `release/<판>` 있음, OSV-Scanner 2.7.1(mise 고정) 없음·0 아님이다. 셸 7파일이 녹색이고 변이 열여섯이 Red 다. 임시 clone 에서 실제로 한 번 돌려 jar·zip·`SHA256SUMS` 와 자기 확인을 보았다. Release·태그·arm64(R13)는 미실행이다. 자세한 것은 decisions.md 「Phase 4-H 구현 결과」.
- **4-I 측정과 실측** (개발 뒤 한 번)
  - 로컬 Docker 로 하는 것: 코어 다시 재기(#43), jar 교체 업그레이드의 앞뒤 해시 비교(#29). 512MB 는 VM swap 이 맞아야 잴 수 있다.
  - 미실행으로 남는 것: Lightsail·CloudFront 실측(#44·#45), W4-13.

임계 경로: 전제 → 4-A → 4-D → 4-E → 4-G → 4-H → W4-13(사용자).

원문의 임계 경로는 W4-01 → W4-09 → W4-10 → W4-11 → W4-13 이다(원문 81:386). 원문은 릴리즈가 있어야 문서에 내려받기 주소를 적을 수 있다며 릴리즈를 앞에 둔다(원문 81:388). 여기서는 두 가지로 그 순서를 맞춘다.
- 산출물 이름은 U1 의 답으로 정해진다. 4-E 는 그 이름으로 쓴다.
- 문서의 명령이 실제로 도는지는 4-H 뒤에 4-I 와 W4-13 이 다시 돌려 확인한다.

## 3. 결정 필요

추천은 역할 에이전트의 판단이며 사용자 확인 전이다. 선택지 순서는 우열이 아니다.

### 3.1 사용자 몫

| # | 질문 | 선택지 | 추천 | 되돌리는 비용 |
|---|---|---|---|---|
| U1 | **배포·릴리즈 workflow 트리거.** CLAUDE.md:26·request-core.md:216 은 `pull_request` 만 허용한다 | (가) 공개 저장소에 릴리즈 workflow 를 두지 않는다. 로컬 `scripts/` 가 jar·프런트 묶음·체크섬을 만들고, Release 는 사용자 승인 뒤 손으로 만든다. 규칙 개정 없음. (나) `workflow_dispatch` 를 쓰고 그 job 만 `contents: write`. 규칙 개정 필요. (다) `push: tags`. 규칙 개정이 필요하고, 태그 push 가 곧 공개 릴리즈가 된다. (라) 릴리즈를 만들지 않는다. 비공개 저장소가 태그에서 직접 빌드한다(request-core.md:29) | (가) — 규칙을 그대로 두고 쓰기 권한·Secrets 없이 시작한다. (라)도 성립한다 | 낮음. (가)에서 (나)로 옮기려면 같은 스크립트를 workflow 에서 부르면 된다 |
| U2 | **GitHub Release 를 만드는가**(원격 변경) | (가) 태그마다 Release 를 만들고 jar·프런트 zip·`SHA256SUMS` 를 붙인다. (나) 태그만 둔다 | U1 이 (가)·(나)·(다)면 (가), (라)면 (나) | 낮음. 지운 Release 를 받아 간 곳은 되돌릴 수 없다 |
| U3 | **Secrets 등록** | (가) 공개 저장소에 0개. S3 올리기·CloudFront 무효화는 설치처(비공개 저장소)가 한다. (나) 공개 저장소에 AWS 자격증명(장기 키 또는 OIDC — 추정) | (가) | (가)는 비용 없음. (나)는 키를 회수해야 한다 |
| U4 | **AWS 자원** — 만들지 않는다(CLAUDE.md:63) | (가) 이번 Phase 는 AWS 없이 끝내고, #44·#45·4-F 를 「미실행」 목록으로 넘긴다. (나) 사용자가 시험용 Lightsail·CloudFront 를 만들어 한 번 실측한다 | (가). 첫 실제 배포 전에 (나) | 없음 |
| U5 | **D-4 티어와 JVM 힙** | (가) 1GB 를 목표로 정한다(decisions.md:46 의 공통 의견). (나) VM `SwapFree` 를 900 MiB 이상으로 맞춘 뒤 S6·S7·M7 을 다시 잰다. (다) 실제 Lightsail 에서 잰다(U4) | (나)를 해 보고, 안 되면 (가) | 문서·systemd 의 힙 값 한 줄 |
| U6 | **원본 TLS**(CloudFront→Lightsail) | (가) 원본은 HTTP. 비밀 헤더와 방화벽으로 막는다. 원본 구간이 평문이다(추정). (나) Tomcat 이 TLS 를 한다. 인증서 갱신 도구가 서버에 더해져 NFR-102 문장(decisions.md:32)을 고쳐야 한다. (다) Lightsail 로드밸런서. 유료 AWS 자원이다 | (나) — 추정. AWS·Boot 문서로 확인한 뒤 정한다 | 설정·문서. 코드 변경은 작다(추정) |
| U7 | **HTML 요청을 어디로 보내는가**(D-3 수정, #14) | (가) 공개 콘텐츠 경로 꼴만 Spring 으로, 나머지는 S3 로. (나) HTML 은 모두 Spring 으로 보내고, 원본 오류 응답은 S3 껍데기로 돌린다(가능한지 추정). (다) 로봇에게만 메타 — D-2 「사람과 로봇에게 같은 HTML」과 어긋나 버린다 | (나) — AWS 문서로 확인 전 | CloudFront 동작 설정. 코드는 껍데기 처리기의 경로뿐 |
| U8 | **Q12 헬스의 판 노출**(decisions.md:182) | (가) 지금처럼 헬스에 판을 싣는다(NFR-305 그대로). (나) 헬스에서 빼고 A-602·`--version` 에만 둔다(원문 70:477-479). NFR-305 통과 기준을 고쳐야 한다 | (나). decisions.md:182 의 추천과 같다 | 낮음 |
| U9 | 프로덕션 소스맵 | (가) 올리지 않는다. (나) 올린다(소스는 이미 공개) | (가). 쓸 오류 수집 도구가 없다 | 빌드 설정 한 줄 |
| U10 | Q22 공개 사진 캐시 | (가) `no-store` 그대로. (나) 공개 사진만 CDN 캐시. 권한 검사가 있는 첨부는 제외 | (가). 서버는 버틴다(measure-lightsail.md:643) | 헤더 한 줄과 CloudFront 동작 |
| U11 | 상품 목록 61~62 req/s | (가) 4-B 의 IP 한도로 묶고 질의는 그대로 둔다. (나) 질의를 고친다(Phase 3 범위) | (가) | 낮음 |
| U12 | BQ27 `nofollow` | (가) 붙이지 않는다. (나) 글 본문 링크에 `rel` 을 붙인다. 정화 설정·DOMPurify·짝 시험이 필요하다 | (가). 스팸이 보이면 (나) | 중간 |
| U13 | W4-14 홈을 유형별로 채우기 | (가) Phase 4 밖. (나) Phase 4 에 넣는다 | (가). 배포 패키징과 성격이 다르다 | 없음 |
| U14 | W4-13 제3자 배포 | 사람이 해야 한다. 누가 언제 할지 | — | — |
| U15 | 쌓인 30커밋을 PR·CI 로 넣기 | push 승인 | 4-A 전에 | — |
| U16 | R-9 ② CQ2 수동 실측 | 결제를 운영하기 전에 사용자가 한다 | — | — |

### 3.2 역할 몫 (사용자 확인 전)

| # | 질문 | 추천 | 대안 |
|---|---|---|---|
| R1 | 원본 확인 방법 | CloudFront 가 붙이는 비밀 헤더를 필터가 대조한다. 값은 설정 파일(0600)에 둔다. 방화벽은 문서로 겹친다 | CloudFront 대역 목록 대조(대역이 바뀐다), 둘 다 |
| R2 | 방문자 IP 의 출처 | R1 을 통과한 연결만 `X-Forwarded-For` 의 마지막 값을 쓴다(원문 72:138-139). 「X-Forwarded-For 는 믿지 않는다」(ClientIp.java:11)는 R1 을 통과한 연결에 한해 바꾼다. IPv6 은 /64 로 묶는다 | `CloudFront-Viewer-Address`(정책 추가 필요 — 추정), Tomcat 내장 원격 IP 처리(속성은 context7 로 확인) |
| R3 | Tomcat 시한 값 | 원문 86:177 의 값. Boot 4.1 속성 이름은 context7 로 확인한다 | 기본값 유지 |
| R4 | IP 단위 한도를 걸 곳 | 기존 `RateLimiter` 에 IP 키를 쓴다. 검색·공개 목록·상품 목록·글 작성에 걸고 기본값은 설정 키로 둔다 | 경로마다 따로 |
| R5 | A-508 시한 | 대사 경로만 조회 하나 5초(원문 86:185). `ReconcileController.java:51` 의 「공장에 시한 인자」 | 예산 줄이기 |
| R6 | 껍데기를 가져오는 방법 | 설정 파일의 URL 에서 JDK `HttpClient` GET 에 ETag 조건부 요청과 짧은 캐시. SDK·자격증명은 쓰지 않는다 | AWS SDK + IAM(의존성·메모리 증가), 기동 때 한 번 |
| R7 | jar·프런트 판 어긋남 | 프런트 묶음을 판별 경로에 두고, jar 는 자기 판의 껍데기를 가져온다. NFR-301 ①과 ② 사이에 옛 jar 가 새 껍데기를 내는 틈이 없어진다. 대가로 프런트만 고쳐도 판이 오른다 | 한 경로의 `index.html` + 1-D 결정 14 꼴의 「모르는 값은 기본」 |
| R8 | 메트릭·Docker 이미지 | 둘 다 두지 않는다(원문 70:481·499 결론) | — |
| R9 | 응답 압축 | CloudFront 가 압축하고 앱은 하지 않는다. 캐시 끈 동작에서도 압축되는지는 추정이다 | Tomcat 압축 |
| R10 | 취약점 게이트 도구 | OSV-Scanner(`pom.xml`·`package-lock.json`, request-core.md:222). 판·SHA 는 도입 때 확인한다 | OWASP Dependency-Check, `npm audit` |
| R11 | jar 판 넣기 | 태그에서 판을 넣는다. 방법은 Maven 문서로 정한다 | 손으로 `pom.xml` 수정 |
| R12 | 4-F 의 형태 | 문서 표(콘솔 값). 돌려 보지 못한 템플릿은 검증된 것처럼 보이기 때문이다 | aws CLI 스크립트, CloudFormation |
| R13 | 두 아키텍처 시험 | `pull_request` CI 에 arm64 러너 job 을 더한다(공개 저장소 무료인지는 추정) | QEMU |
| R14 | U4 FOUC — 껍데기에 테마를 실을지 | Spring 이 껍데기를 내므로 테마 CSS 변수를 함께 싣는다. 추가 요청은 없다(추정) | 그대로 둔다(내용 번쩍임만 가림) |

## 4. 이미 있는 것과 확인 못 한 것

**이미 있음(확인)**
- NFR-103 같은 JVM 안의 스케줄러: PaymentExpiry.java:57, DepositExpiry.java:74, AutoConfirm.java:52, CartSweep.java:28, Views.java:41
- secure 쿠키는 `site.url` 이 https 인지로 정한다: InstallService.java:76, Launcher.java:125. 원문 72:146-158 처럼 `X-Forwarded-Proto` 에 기대지 않는다
- 메일 링크는 Host·`X-Forwarded-*` 를 읽지 않는다: MailLinks.java:8
- API 보안 헤더와 `frame-ancestors 'none'`: SecurityConfig.java:31
- 설정 파일 키: ConfigFile.java:82-90
- 설치 방화벽 경고: README.md:31
- 설치 뒤 설치 API 는 404: InstallApiTest.java:317
- FR-101~110 미설치 때 없는 경로는 404: SecurityDefaultsTest.java:30(설치 컨텍스트로 띄운다)·64
- CI 는 `pull_request`·read 권한·SHA 고정: ci.yml:5-9·21
- A-602 시스템 정보: SystemController.java:52
- A-603 웹훅 수신 이력: ReconcileController.java:274

**일부만 있음(확인)**
- 헬스
  - 있는 것: state 와 jar 판을 낸다(HealthController.java:13-27, pom.xml:159 build-info).
  - 없는 것: DB 확인, 프런트 판, `--version`(`src/back/src/main/java` grep 0).
- 요청 시한
  - 있는 것: 커넥터 60초(BoardMediaApiTest.java:459), 본문 1 MiB(RequestSizeLimit.java:39), 폼 1MB(application.properties:20), 업로드 본문 읽기 408(PhotoStore.java:44).
  - 없는 것: 스레드·쓰기·유휴 시한.
- 프록시 IP
  - 고칠 곳이 한 곳(ClientIp.java:12-14)으로 모여 있을 뿐, 판정은 아직 `getRemoteAddr` 다. **이미 있다고 볼 수 없다.**

**확인 못 함(추정)**
- AWS: CloudFront 오류 응답을 S3 껍데기로 돌릴 수 있는지, 캐시를 끈 동작의 압축, 오리진 인증서 요구, `CloudFront-Viewer-Address`, Lightsail 의 나가는 25번 포트.
- GitHub: arm64 러너 비용.
- Boot 4.1: Tomcat 시한 속성 이름, SSL 인증서 다시 읽기.
- Vite: 소스맵 기본값.
- 이번에는 문서를 열지 않았다. 각 하위 단계 스펙에서 확인한다.
- 쌓인 30커밋이 Linux CI 에서 통과하는지는 미실행이다.
