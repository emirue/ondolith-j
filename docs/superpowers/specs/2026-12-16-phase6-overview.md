# Phase 6 편집·운영 편의 — 갭 분석·나누기·결정 필요 (개요)

작성: 2026-12-16, Phase 6 기획 담당(역할 에이전트). **사용자 확인 전.** 브랜치 `feat/phase6-overview`.

- 이 문서는 스펙이 아니라 개요다. 원문 W6 51개가 이 저장소에 이미 있는지부터 가렸고, 남은 일을 하위 단계로 묶었고, 코드를 만들기 전에 사용자가 고를 것을 모았다. 하위 단계마다 `superpowers:brainstorming` → 스펙 → 사용자 승인 → 계획 → TDD 순서로 간다(CLAUDE.md).
- 문서만 썼다. 코드·빌드·시험·Docker·측정·AWS 는 건드리지 않았고 **시험을 하나도 돌리지 않았다.** 3.1 「사용자 몫」은 답을 받기 전에 그 영역을 만들지 않는다. 추천은 역할 에이전트의 판단이지 결정이 아니다.
- 「확인」은 파일·코드·공식 문서를 직접 읽은 것이고 `파일:줄` 이나 문서 이름을 붙였다. 「추정」은 보지 않은 판단이다. **이번 작업에서 잰 숫자는 없다.**
- 읽은 것
  - 이 저장소: `docs/request-core.md`(4.2·4.3, 7절 — Phase 6 행 327), `docs/decisions.md`(D-1~D-4, 「Phase 6」·FR 번호 grep), `docs/appendix-a.md`(W6 가 가리키는 FR 행), Phase 4 개요(형식), 4-B·4-D 스펙(해당 줄), `docs/deploy.md`(7·9절), `docs/aws-config.md`(4·6절), 코드(grep 과 해당 줄).
  - 원문(읽기만): `81-work-breakdown.md:450-521`(Phase 6 표·작업 수), `80-roadmap.md:233-`, `10-requirements.md` 의 FR-216·218·310·311·713~726·728~730 행, `86-security-performance-checklist.md` 의 3.4~3.8(:82-86)·4.15~4.17(:108-110)(4절의 근거). `19-screen-io.md` 는 A-210(:2262)·A-211(:2378)·A-212(:2419)·A-604(:3980) 의 절 위치만 찾았고 읽지 않았다 — 하위 단계 스펙 몫이다.
  - 공식 문서(context7 은 월 한도 초과라 쓰지 못했다): 구글 지도 「Content Security Policy」, Cloudflare Turnstile 「Content Security Policy」, 구글 태그 「CSP guide」, GA4 「Single-page applications」·「Measure pageviews」, 카카오 지도 Web 「가이드」, 네이버 지도 v3 「Getting Started」, AWS SDK for Java 2.x 「Work with Amazon S3」·「Data integrity protection with checksums」·「Default credentials provider chain」, PostgreSQL `pg_dump`, Lightsail 「Create a bucket」·「Enable and suspend object versioning」.
- 줄인 이름
  - 백엔드 코드는 `src/back/src/main/java/dev/ondolithj/` 아래, 프런트는 `src/front/src/` 아래다. 시험은 이름으로 적는다.
  - `원문 NN:줄` 은 ondolith `docs/` 의 그 번호 문서다. W6-xx 의 원문 줄은 `81:(457+xx)` 이다(W6-01 = 81:458, W6-51 = 81:508).

## 1. 갭 분석 — W6 51개

판정 기준은 원문 산출물(Go 파일)이 아니라 **완료 기준의 동작**이다. 같은 동작을 이 저장소의 코드 줄이나 시험 이름으로 하나라도 대지 못하면 「있음」으로 적지 않았다.

| 라벨 | 뜻 |
|---|---|
| 있음 | 완료 기준의 동작이 이 저장소에 있다(재설계 포함) |
| 일부 | 일부 동작만 있다. 「남은 일」에 나머지 |
| 없음 | 동작이 없다 |
| 범위 밖 | CLAUDE.md 「유지」 다섯(카드 정보 저장 금지·게시판별 CREATE TABLE 금지·관리자 CRUD 자동 생성기 금지·런타임 플러그인 로더 없음·설치에 콘솔 토큰 금지)에 걸린다 |
| 해당 없음 | 이 저장소의 기존 결정(D-1 서버 템플릿 없음 등)으로 옮길 대상이 사라졌다. 근거 결정을 적는다 |

| W6 | 작업(줄임) | 상태 | 근거 | 남은 일 | 단계 |
|---|---|---|---|---|---|
| 01 | 본문 HTML 저장·정화 (FR-513) | 있음 | `shared/RichText.java`, V5·V14 `body_html`, `RichTextTest`, 부록 A FR-513(1-C 로 앞당김) | 없음. 허용 목록이 원문보다 좁다(decisions.md:479) — 넓히기는 U9 | — |
| 02 | 본문 사진 업로드·축소·썸네일 (FR-514) | 있음 | `shared/Photo.java:54-59`(화소 상한·1920·480)·`:342`(EXIF 방향), `admin/MediaUploadController.java`(A-310), `board/PostsController.java`(P-214) | 없음 | — |
| 03 | 에디터 내장·폼 연결 | 있음 | `shared/ui/RichEditor.tsx`(Tiptap 3.35.0, package.json), `e2e/editor.spec.ts:8`(한글 IME 조합 흉내) | 없음. 「JS 없이 평문 저장」은 SPA 라 대상 없음 | — |
| 04 | 갤러리 목록 (FR-515) | 있음 | `V17__gallery.sql`, 부록 A FR-515(2-E1) | 없음 | — |
| 05 | 공개 폼 스팸 방지 (FR-216) | 없음 | grep `honeypot\|turnstile` → 주석 한 줄(`admin/SettingsController.java:37`). decisions.md:1910·3270 이 Phase 6 으로 미뤘다 | honeypot(가입·재설정 요청·글·댓글), Turnstile(키 있을 때) | 6-C·6-G |
| 06 | 백업 내려받기 (FR-713, A-604) | 없음 | `config/ConfigFile.java:55` 에 `backup.dir` 만 있고 쓰는 코드가 없다(deploy.md:118·279) | 덤프 + 업로드 묶음, superuser·재인증·작업 로그 | 6-D |
| 07 | 방문 통계 GA4 (FR-714, 선택) | 없음 | grep `ga4\|analytics\|gtag` 0 | 칸·형식 검사·스크립트(CSP) | 6-G |
| 08 | 자동 백업 (FR-715) | 없음 | 06 과 같다 | 같은 JVM 스케줄러, 시각·보관 개수, 실패해도 이전 보존 | 6-E |
| 09 | 지도 삽입 (FR-716) | 없음 | grep `kakao\|naver\|google.maps` 0, 허용 목록에 지도 블록 없음(decisions.md:479) | 지도 블록 정화·그리기, 「지도 넣기」 | 6-H1·H2 |
| 10 | 회원가입 닫기 (FR-217) | 있음 | `auth.signup_closed`(`admin/SettingsController.java`), 부록 A FR-217(1-E3, `SignupApiTest`) | 없음 | — |
| 11 | 약관 보기 (P-411) | 있음 | `features/storefront/TermsView.tsx:8`, `CheckoutPage.tsx:201`, `commerce/order/TermsController.java:105` | 없음 | — |
| 12 | 파일 저장소 로컬/S3 (FR-717, A-210) | 없음 | grep `S3Client\|software.amazon` 0. 저장 부품·업로드 폴더를 쓰는 파일이 13개다(grep `PhotoStore\|AttachmentFiles\|uploadDir` — 설정 둘 포함) | 저장소 경계·S3·A-210·옮기기 | 6-F1~F3 |
| 13 | 500 원인 기록 (NFR-210) | 있음 | `shared/ApiErrors.java:161-168`(본문에 예외 없이 로그 한 줄) | 없음 | — |
| 14 | 주문 상태 쓰기 하나로 (FR-604) | 있음 | `commerce/order/OrderStatus.java:61-65`(비교-교환 UPDATE 하나) | 없음 | — |
| 15 | 결제 승인 충돌 구분 (FR-608) | 있음 | 부분 유니크 + 선점(부록 A FR-608), `PaymentApiTest` `P3D_11_*` | 없음 | — |
| 16 | 환불 뒤 주문 종료를 도메인으로 (FR-611) | 있음 | `commerce/payment/Refunds.java:126-129·726-732`(잠근 주문을 refunded 로), `P3G_13_*` | 없음 | — |
| 17 | 설정 중복 정리(소셜) | 해당 없음 | 소셜 로그인이 없다(EQ26, decisions.md:1923). 빈 비밀칸 규칙은 메일 설정에 있다(부록 A FR-708) | 없음. 다만 EQ26 은 「Phase 4 이후, 배정은 그때 묻는다」로 남긴 미결이다 — 소셜 로그인을 언제 할지는 아직 묻지 않았다 | — |
| 18 | 첨부 파일 수명 (FR-506) | 일부 | 게시판 삭제가 실물을 지운다(`board/BoardsController.java:345`, `AttachmentFiles.java:77`) | 「버킷이 삭제를 거부하면 행은 지우고 경고와 함께 성공」은 S3 와 함께 | 6-F3 |
| 19 | 정리 중 찾은 결함 5건 | 일부 | ⓐ 약관이 시행 「시각」이라 날짜 갈래가 없다(부록 A FR-619) ⓑ 결제 쓰기는 주문 행 잠금 뒤(`commerce/payment/PaymentLedger.java:25`) ⓒ 거부된 반품에 대한 수거·거부·정산은 상태 비교-교환이 0행이라 409(`commerce/payment/ReturnController.java:279·313·354`, 원문 422 — 「500 이 아님」은 같다) ⓓ 배송 뒤 전 품목 환불이면 refunded(`P3H_8_*`) | ⓔ 원문의 「자동 종료가 실패해 열린 주문」은 해당 없음: done 쓰기와 `close()` 가 주문 잠금 뒤 한 트랜잭션이고 실패하면 둘 다 되돌려져 환불은 `sent`·`record_failed` 로 남는다(`commerce/payment/Refunds.java:642-666·669-688`). 배송 전 전 품목 환불은 전체 취소가 닫는다(`RefundCloseApiTest:295`). 비슷한 갈래 하나(배송 전 전 품목 환불 뒤 송장 등록)를 확인 못 해 「일부」로 둔다(6절) | 확인 뒤 |
| 20 | 사업자 정보를 A-201 로 (FR-711) | 있음 | `shared/Business.java`, 부록 A FR-711 | 없음 | — |
| 21 | 검색 노출 A-211 (FR-718) | 일부 | 기본 설명 `site.description`(4-D2a), robots 고정 규칙(`ops/SitemapController.java:51`) | 대표 이미지, 소유 확인 셋, 「검색 노출 끄기」(메타 + `X-Robots-Tag`), robots 추가 규칙 | 6-B |
| 22 | 공유·주소 태그 (FR-511) | 있음 | 재설계: `ops/ShellController.java:297-304·403`(canonical·og:url·og:image·twitter:card), 4-D 스펙 PD-10·12. 원문은 canonical 에 쪽 번호를 남기고, 여기는 DB 값으로 만든 경로다(PD-12) | 없음 | — |
| 23 | 사이트맵 상품·카테고리 (FR-510) | 있음 | `ops/SitemapController.java:37-41`, `ShellApiTest` P4D_13 | 없음 | — |
| 24 | JSON-LD (FR-719) | 있음 | `ops/ShellController.java:120-123`(WebSite·Organization)·`:215-235`(Product·Offer) | 없음(4-D 스펙 PD-10 이 Organization 을 상호만으로 정했다). 넓힐지는 31 과 함께 6-I 에서 본다 | (6-I) |
| 25 | 대장의 결함 5건 | 있음 | ① A-507 전체 취소(`commerce/payment/RefundController.java:102`, `P3G_13_*`) ② P-507 두 번(`P3G_4_*`) ③ 부분 반품 뒤 delivered(`P3H_8_*`) ④ 음수 교환 차액 환불(3-H2 스펙 PX-9·10) ⑤ 개발 모드는 해당 없음(부록 A FR-306) | 없음 | — |
| 26 | 로그인 아이디 저장 (FR-218, 선택) | 없음 | grep `remember` 0 | 원문 `Path=/login` 쿠키를 읽어 줄 곳이 없다(껍데기는 요청자를 보지 않는다). 쿠키를 API 경로로 옮긴다(R6) | 6-A |
| 27 | 테마 로고·파비콘 (FR-310, 선택) | 없음 | `shared/ThemeSpec.java:43`(`logo`·`favicon` 거부), 부록 A FR-310(1-D 후속 U2) | 자리부터 정한다(U13) | 6-I |
| 28 | 테마 업로드 본문 상한·화면 제목 | 해당 없음 | 테마는 zip 이 아닌 JSON 한 파일(부록 A FR-307). 본문 상한은 맨 앞 필터(`shared/RequestSizeLimit.java:36-37`), 재인증은 따로 POST(FR-726) | 없음 | — |
| 29 | 환불 결과 기록·품목 환불액 한 곳 (FR-611) | 있음 | 교환 차액·반품 환불도 `Refunds` 를 지난다(3-H2 스펙 PX-23) | 없음 | — |
| 30 | 검색 노출 태그를 테마 조각으로 | 해당 없음 | 서버 템플릿이 없다(D-1). 태그는 껍데기 한 곳(`ops/ShellController.java`)이 낸다 | `X-Robots-Tag` 는 21 몫 | (21 에 딸림) |
| 31 | 홈 Organization 에 테마 로고 | 없음 | 27 에 딸림 | 27 뒤 | 6-I |
| 32 | 업무시간 (FR-711) | 있음 | `shared/Business.java:13`(`hours`), `SiteFooter.test.tsx` | 없음 | — |
| 33 | 메일 시험 발송 제목·내용 (FR-708) | 있음 | `mail/MailController.java:104·267-288` | 없음 | — |
| 34 | 테마 관리자 화면 A-212 (FR-311, 필수) | 없음 | `shared/ThemeSpec.java:43`(`screens` 거부), 부록 A FR-311(1-D 후속 U1) | 선언·저장·화면 권한·관리 화면·공개 값(U12) | 6-J1·J2 |
| 35 | 템플릿 실패 500·부팅 requires (FR-312·313) | 있음 | 재설계: `features/site/PublicErrorBoundary.tsx`, `shared/Themes.java:146`, 부록 A FR-312·313 | 없음 | — |
| 36 | 관리자 메뉴 숨김 (FR-720, 선택) | 없음 | 설정 키에 없다(`admin/SettingsController.java`). `SettingsPage.tsx:39` 의 「메뉴 숨김」은 권한별 폼 숨김이다. Phase 3 CQ23 (가)가 Phase 6 에 두었다 | 칸·고정 화면 다섯·`cms` 저장 때 보존·작업 로그 | 6-A |
| 37 | 512MB 사진 처리 메모리 | 있음 | `PhotoHeapTest`(decisions.md:1121), 디코드 전 메모리 검사(부록 A FR-514) | 없음 | — |
| 38 | 설치 직후 결함 둘 | 해당 없음 | decisions.md:117-118 | 없음 | — |
| 39 | cms 부팅 경고 한 줄 (FR-710) | 있음 | 부록 A FR-710(쓰지 않는 쇼핑몰 권한을 INFO 한 줄로, `GuardCheckTest`) | 없음 | — |
| 40 | 테마 활성화 경고 오탐 | 해당 없음 | decisions.md:119 | 없음 | — |
| 41 | 팩스 (FR-711) | 있음 | `shared/Business.java:13`(`fax`), `business.test.ts` | 없음 | — |
| 42 | 파일 칸 끌어다 놓기 (FR-721, 선택) | 없음 | grep `onDrop\|dragover` 0 | 상품 사진·테마 칸 | 6-A |
| 43 | S3 면 자동 백업도 버킷으로 (FR-722, 선택) | 없음 | 08·12 가 없다 | 둘 뒤 | 6-F4 |
| 44 | 역할·권한 빼기 R9 (FR-723) | 있음 | 부록 A FR-723(1-B2, `RolesApiTest`) | 없음 | — |
| 45 | 저장 성공 알림 (FR-724) | 일부 | `shared/ui/notice.tsx`, 부록 A FR-724 | 「성공 경로가 알림 없이 끝나면 시험이 잡는다」의 계약 시험이 없다(`shared/ui/notice.test.tsx:22-40` 은 부품 시험 셋). 46 과 함께 | 6-A |
| 46 | 파괴적 동작 확인 창 (FR-725) | 일부 | `shared/ui/confirm.tsx` 를 시험 밖 29파일이 쓴다(grep) | 「새 파괴적 폼이 확인 창을 빠뜨리면 시험이 잡는다」의 계약 시험을 찾지 못했다(`confirm.test.tsx` 는 부품 시험) | 6-A |
| 47 | 재확인 통일 (FR-726) | 있음 | `auth/Reauth.java`·`auth/ReauthController.java`, 부록 A FR-726 | 없음 | — |
| 48 | 두 번 보내기 방지 (FR-727) | 일부 | 공용 `useSave` 잠금(부록 A FR-727) | 내려받기 단추(받기 시작하면 다시 살아남)는 백업과 함께 | 6-D |
| 49 | 사이트 확장 골격 (FR-728, 선택) | 없음 | 부록 A 가 FR-728~730 을 아직 옮기지 않았다(appendix-a.md:5) | U14 답 전에는 계획에 넣지 않는다 | — |
| 50 | 사이트 관리자 화면 (FR-729, 선택) | 없음 | 49 와 같다 | 49 와 같다 | — |
| 51 | 앱 문자 인증 로그인 (FR-730, 선택) | 없음 | 49 와 같다 | 49 와 같다 | — |

**셈**: 있음 24 · 일부 6 · 없음 16 · 범위 밖 0 · 해당 없음 5 = 51.

- **가장 중요한 결과: 절반 가까이(24)가 이미 있다.** 원문이 Phase 6 에서 한 구조 정리·결함 수정 가운데 13~16·25·29 는 이 저장소에서는 Phase 3 이 처음부터 설계로 막았다(18·19 는 일부, 17 은 해당 없음). 4-D 껍데기가 검색 노출의 대부분(22~24)을, 1-B·1-C·1-E·2-E 가 에디터·사진·관리자 공통 동작(01~04·10·44·47)을 이미 만들었다. 45·46 은 동작은 있지만 원문 완료 기준의 계약 시험이 없어 「일부」다.
- **범위 밖은 0개다.** 유지 다섯에 그대로 걸리는 W6 는 없다. 경계에 선 것은 둘이다: 34 의 「모음형」 화면은 DEC-3.10(request-core.md:91)과 가깝고(U12), 49~51 은 빌드 시점 확장이라 「런타임 플러그인 로더」(request-core.md:92)는 아니다(U14).
- **없음 16 가운데 10개가 원문 「선택」 FR 에 딸린다**(07·26·27·31·36·42·43·49·50·51). 필수는 여섯이다: 스팸 방지(05), 백업(06·08), 지도(09), 파일 저장소(12), 테마 화면(34). 그중 스팸 방지가 가장 작다.

## 2. 하위 단계

순서 규칙
1. 외부 의존과 새 사용자 결정이 없거나 작은 것을 먼저 한다(6-A·6-B·6-C).
2. 백업(6-D → 6-E)은 U2·U3 답 뒤에 한다. 운영 가치가 크고 파일 저장소와 따로 설 수 있다.
3. 파일 저장소(6-F1 → F4)는 U4~U6 답 뒤, 백업 뒤에 한다. F4 가 백업과 S3 둘 다에 기댄다.
4. CSP 를 넓히는 것(6-G·6-H)은 U7 답 뒤에 한다. 답 전에는 `script-src 'self'` 를 건드리지 않는다.
5. 테마(6-I·6-J)는 U12·U13 답 뒤에 하고 나머지와 따로 간다.
6. 사이트 확장(49~51)은 U14 답 전에는 계획에 넣지 않는다.
7. 측정(4-I 꼴)은 Phase 6 개발이 끝난 뒤 한 번에 한다(CLAUDE.md 「측정 규칙」 — 기능을 붙이면 다시 잰다). 5절의 목록을 잰다.

한 단계는 4-D1 크기(구현 에이전트 하나가 백엔드+프런트를 한 번에)를 넘지 않게 잘랐다. 「검증」은 Red 로 시작할 시험의 종류다.

- **6-A 관리자·로그인 편의** (서버 + 프런트, 외부 의존 없음)
  - 무엇을: 36 메뉴 숨김(설정 키 하나, 고정 다섯은 422, `cms` 저장 때 커머스 항목 보존, 작업 로그에 이전·새 값), 42 끌어다 놓기(상품 사진·테마 칸), 26 아이디 저장(R6), 45·46 의 계약 시험(저장 성공 알림·확인 창). 36·42·26 은 U1 에 들어갔을 때만이고, 45·46 은 필수 FR 이라 늘 한다(FR-724·725 필수 — 확인, 원문 `10-requirements.md:203-204`). 크면 서버 쪽(36·26)과 프런트 쪽(42·45·46)으로 나눈다.
  - 왜 먼저: 새 표·외부 호출·CSP 변경이 없다.
  - 검증: 숨김 저장 API 의 422·작업 로그와 메뉴에서 빠짐(vitest), 끌어다 놓기에서 받을 수 없는 파일 거절·앞서 고른 것 유지(vitest), 아이디 저장 쿠키의 플래그(HttpOnly·Path·SameSite·만료)와 손댄 값 무시, 성공한 관리 저장이 알림을 내는지·파괴적 요청을 보내는 화면이 확인 창을 지나는지 보는 계약 시험 둘(방식은 스펙에서).
  - 사용자 확인 전: U1, R6.
  - 결과(2026-12-16): U1 (나)·R6 추천안대로 만들었다. 45·46 계약 시험(TS 구문 나무)이 찾은 위반 다섯을 고쳐 거부·환불 접수·발송 처리가 묻는다(3-G R-T7-4 를 뒤집음). 자세한 것은 `docs/decisions.md` 「Phase 6-A 구현 결과」.
- **6-B 검색 노출 마무리 — A-211** (서버 위주 + 관리 화면 하나)
  - 무엇을: 21 의 남은 넷과 30 의 헤더. 대표 이미지는 기존 사진 처리(A-310)로 올려 `og:image` 기본값이 된다. GA4 는 CSP 때문에 6-G 로 뺐다.
  - 왜 이 자리: 4-D 껍데기(`ops/ShellController.java:58` NOINDEX, `ops/SitemapController.java:51` ROBOTS)에 얹는 일이고 CSP 를 건드리지 않는다.
  - 검증: 끄기를 켜면 모든 공개 문서에 noindex 메타와 `X-Robots-Tag`, 끄면 둘 다 없음. 붙여 넣은 태그에서 값만 뽑고 PD-11 벡터로 이스케이프. robots 추가 규칙의 개행·지시어 밖 줄은 422 이고 통과한 줄은 `/robots.txt` 끝에 붙는다.
  - 사용자 확인 전: U11.
  - 결과(2026-12-16): U11 (가)대로 A-211(`/admin/seo`, `POST /api/admin/seo`)을 만들고 기본 설명 칸을 옮겼다. robots 추가 규칙은 기본 규칙을 덮지 못하게 원문 목록에서 Allow 를 뺐고, 소유 확인은 홈에만 싣는다. 404 는 설정과 상관없이 늘 헤더를 붙인다. 자세한 것은 `docs/decisions.md` 「Phase 6-B 구현 결과」.
- **6-C 스팸 방지 ① honeypot** (서버 + 프런트, 작다)
  - 무엇을: 05 의 앞 절반. 가입·재설정 요청·글·댓글 네 폼의 숨은 칸. 채운 제출은 저장하지 않는다.
  - 검증: 네 API 에 그 칸을 채워 보내면 행이 늘지 않는다. 지금은 모르는 칸을 버리고 저장하므로 Red 가 선다. Jackson 설정은 이름 규칙 한 줄뿐이고(`application.properties:3`), 모르는 칸 무시를 `PagesApiTest:411`·`MenusApiTest:396` 이 단언한다. 네 API 각각은 확인 안 함.
  - 사용자 확인 전: U10, R3.
  - 결과(2026-12-16): U10 (가)대로 숨은 칸(원문 이름 `website-url`)만 만들었다. R3 은 원문(네 폼 모두 422)과 달리 가입·재설정은 정상과 같은 204, 글·댓글은 원문대로 422 다 — 성공 응답이 새 id 라 가짜를 낼 수 없다. 댓글에는 IP 한도가 원래 없다. 자세한 것은 `docs/decisions.md` 「Phase 6-C 구현 결과」.
- **6-D 백업 내려받기 — A-604** (서버 + 화면 하나)
  - 무엇을: 06, 48 의 남은 것. superuser + 재인증 + 작업 로그(request-core.md:250). 만들기는 POST 202 로 받고, **뒤에서 만드는 실행기(한 번에 하나)를 이 단계가 만든다.** 다 만든 파일은 목록 id 로 내려받는다(R1). 묶음은 덤프(`pg_dump -Fc`) + 업로드(U3)다. 덤프에서 세션 두 표(`SPRING_SESSION`·`SPRING_SESSION_ATTRIBUTES`, `V2__auth.sql:33-53`)의 데이터는 `--exclude-table-data` 로 뺀다 — 살아 있는 세션 ID 가 평문이라 묶음을 받은 사람이 로그인 세션을 쓸 수 있다. `deploy.md` 7·9절은 고치되 새 복원 문서는 만들지 않는다(5절).
  - 검증: 받은 덤프가 `pg_restore --list` 로 읽힌다(Testcontainers 의 DB 컨테이너 안에서). 덤프에 세션 행이 0이다. 로컬 저장소일 때 업로드 파일 수·해시가 같다(S3 일 때는 U3). 묶음에 설정 파일·`seal.key` 가 없다. superuser 아님 403, 재인증 없음 403, 작업 로그 한 줄. 만드는 중의 두 번째 만들기 요청은 겹쳐 돌지 않는다. `pg_dump` 가 없거나 판이 낮으면 원인 문구가 나온다(가짜 실행 파일 경로로 Red).
  - 시험 환경 전제: 앱이 부르는 `pg_dump` 는 시험을 돌리는 호스트(맥·CI 러너)에 있어야 하고, DB 가 `postgres:18-alpine` 이라 18 이상이어야 한다. mise 로 고정할 수 있는지는 확인 안 함이다. 안 되면 시험만 컨테이너 안의 `pg_dump` 를 부르는 길을 스펙에서 정한다.
  - 사용자 확인 전: U2·U3, R1.
  - 결과(2026-12-16): U2 (가)·U3·R1 추천안대로 만들었다. 내려받기는 허락 POST(재인증·작업 로그)와 파일 GET(기록 없음, CloudFront 재전송에 안전)으로 나눴다. 시험의 `pg_dump` 는 DB 컨테이너 안의 것을 `docker exec` 래퍼로 부른다. 자세한 것은 `docs/decisions.md` 「Phase 6-D 구현 결과」.
- **6-E 자동 백업** (서버 + 같은 화면)
  - 무엇을: 08. 6-D 의 실행기에 시각 트리거와 보관만 얹는다. 같은 JVM 스케줄러(NFR-103), 시각(0~23시)·보관 개수(1~30), 만들다 실패하면 이전 백업이 남는다, 같은 날 재시작해도 다시 만들지 않는다, A-604 에 마지막 백업 시각.
  - 검증: 시계를 주입한 스케줄러 시험(`AutoConfirm`·`DepositExpiry` 의 꼴), 보관 개수를 넘으면 오래된 것부터 지움, 실패 때 이전 파일 그대로.
  - 선행: 6-D.
  - 결과(2026-12-16): `AutoBackup`(1분 스케줄러, 서버 시계)이 6-D 실행기에 `-auto` 묶음을 맡기고, 다 만든 뒤에만 자동 묶음만 보관 개수로 지운다(수동은 세지도 지우지도 않음 — 원문과 같다). 같은 날 판정은 설정 표의 마지막 성공·실패 시각이다. 설정 저장은 지시대로 superuser + 재인증이다 — 원문 FR-726 은 묻지 않는다(사용자 확인). 자세한 것은 `docs/decisions.md` 「Phase 6-E 구현 결과」.
- **6-F 파일 저장소** (다섯으로 나눈다 — U4 가 (가)일 때만)
  - **F1 저장소 경계, 로컬 구현만**: 13파일의 쓰기·읽기·지우기를 한 경계로 모은다. 동작은 바뀌지 않는다. 검증은 기존 시험 전부 녹색 + 경계의 단위 시험이다(R2).
  - **F2a S3 저장·서빙**: 업로드는 로컬 검증을 다 지난 뒤 버킷에 간다(원문 86:110). 새 올리기는 버킷에만, 서빙은 같은 처리기가 권한을 다시 보고 같은 주소로 낸다(사진 Range 206). 169.254 판정은 SDK HTTP 클라이언트의 DNS 해석 지점에서 한다(U5). 검증: 루프백 가짜 S3 서버(R4)에 올린 파일이 로컬에 없고 같은 주소로 내려받힌다. 엔드포인트가 169.254 로 풀리면 접속하지 않는다.
  - **F2b A-210 설정·연결 확인·봉인**: 저장·연결 확인·옮기기는 superuser + 재인증이다(원문 86:110, D15 R8). 연결 확인(시험 객체 쓰기·읽기·지우기)이 통과해야 저장되고, 실패하면 **오류 코드만** 그린다(원문 86:110). 키는 봉인한다(`shared/Seal.java`). 엔드포인트는 호스트·포트만 받는다(request-core.md:246). 검증: 연결 확인이 실패하면 설정이 바뀌지 않고 응답에 오류 코드 밖의 원문(서버 메시지·주소)이 없다. superuser 아님·재인증 없음 403.
  - **F3 옮기기·되돌리기·삭제 거부**: 12 의 나머지와 18 의 남은 것.
  - **F4 S3 자동 백업**: 43(U1). 설정 파일은 올리지 않는다. 버킷이 거부한 날은 로컬에 남기고 작업 로그에 실패.
  - 사용자 확인 전: U4·U5·U6, R2·R4.
  - F1 결과(2026-12-16): 경계 `shared/Storage`(`put`·`get`→`Optional<Resource>`·`delete`, 키는 stored_path)와 로컬 구현 `LocalStorage` 하나를 두고 `PhotoStore`·`AttachmentFiles`·`AttachmentsController` 의 두기·내주기·지우기를 그리로 돌렸다. 검증·임시 파일·디스크 여유·`Backups` 는 경계 밖이다. 옮기기 전에 Range 206 두 곳과 사진 삭제 실패 특성 시험을 더했다. 자세한 것은 `docs/decisions.md` 「Phase 6-F1 구현 결과」.
  - F2 결과(2026-12-17): F2a·F2b 를 함께 만들었다. AWS SDK 2.61.1 `s3` + `apache5-client`(Netty 뺌), 메타데이터 대역 판정은 Apache 이름 해석기 안이고 IP 리터럴도 그곳을 지난다(시험으로 확인) — SMTP 와 같은 `shared/MetadataAddress` 이고 IPv6 링크 로컬·`fd00:ec2::254` 구멍을 함께 막았다. `FileStorage` 가 요청마다 설정을 읽어 두기는 한쪽·읽기는 로컬 먼저·지우기는 양쪽이다. A-210 은 `/api/admin/storage`(+`/verify`)·`/admin/storage`. 옮기기·S3 자동 백업은 F3·F4. 자세한 것은 `docs/decisions.md` 「Phase 6-F2 구현 결과」.
  - F3·F4 결과(2026-12-17): 옮기기 `POST /api/admin/storage/migrate`(superuser + 재인증)는 서버가 업로드 폴더를 걸어 앱 키 꼴의 정규 파일만 넷씩 올리고 받은 뒤에만 로컬을 지운다(40초 + 15초, 시한은 남음, 겹치면 409, 옮기는 사이 지워진 파일은 버킷 사본도 지운다). 읽기도 키 꼴만 연다. 삭제 거부는 원문대로 WARN + 보통 성공(화면 경고 없음), 되돌리기는 F2 시험이 지킨다. S3 면 자동 묶음은 버킷 `backups/` 로 가고 서버에 남지 않는다(거부면 서버에 남기고 실패). 검토 반영으로 로컬을 지우기 전에 HEAD 크기를 대조하고, A-604 에 마지막 자동 백업 위치와 이틀 경고를 더했다. 자세한 것은 `docs/decisions.md` 「Phase 6-F3·F4 구현 결과」.
- **6-G 외부 스크립트 — Turnstile·GA4** (U7 뒤. 크면 둘로)
  - 무엇을: CSP 두 곳(빌드 `<meta>`·껍데기 헤더)을 U7 답대로 고친다.
  - Turnstile: 키가 있을 때만 위젯을 싣고 서버가 `siteverify` 로 확인한다. 시크릿은 봉인하고 바깥 주소는 코드 상수다(request-core.md:314). 비공개 칸을 받으려면 관리자용 설정 읽기 API 가 새로 필요하다(`admin/SettingsController.java:37` 주석이 예고 — 지금 설정 읽기는 공개 `/api/site` 뿐).
  - GA4: 칸은 U11 이 (가)면 원문처럼 A-211, 아니면 A-201 에 둔다. 형식 검사(`G-` + 영숫자). 비밀이 든 주소에는 싣지 않는다(request-core.md:260). SPA 에서는 그것만으로 모자란다.
    - 확인한 것: 재설정·인증 토큰은 주소의 조각(`#`)에 오고 첫 그리기 전에 주소에서 지운다(`features/account/resetToken.ts:1·7-13`). GA4 의 기본 `page_location` 은 `location.href` 에서 조각을 뺀 값이다. 「향상된 측정」의 「브라우저 기록 기반 페이지 변경」이 켜져 있으면 SPA 이동마다 page_view 가 가고, `send_page_view: false` 로도 그것은 멈추지 않는다 — GA 쪽 설정에서 꺼야 한다(GA4 「Measure pageviews」·「Single-page applications」).
    - 그래서: 토큰 경로는 들어갈 때·나올 때 모두 문서를 새로 읽게 하거나, 자동 page_view 를 끄고 경로만 직접 보낸다. 스펙에서 고른다.
  - 검증: 빌드 meta 와 껍데기 헤더의 CSP 짝 시험(4-D 선례), 키가 없으면 가짜 `siteverify` 호출 0, 토큰 없는 제출 거부, GA4 형식 422, 재설정·인증 경로에 스크립트 없음, 다른 화면에서 토큰 경로로 SPA 이동해도 GA 전송 0.
  - 사용자 확인 전: U7·U10, U1(GA4).
  - 결과(2026-12-17): 처음에는 만들지 않기로 했다가(U7 (라)) 「2026-12-17 사용자 지시」로 만들었다. Turnstile 은 `shared/Turnstile`(두 키가 다 있을 때만, 없음·거부 422, 확인 불가 502)과 A-201 의 따로 저장하는 구역(`/api/admin/turnstile`, superuser + 재인증)이다. GA4 는 A-211 칸과 `useAnalytics`(공개 화면만, 경로만 보낸다)다. CSP 두 곳에 Cloudflare·Google 출처만 더했다. 자세한 것은 `docs/decisions.md` 「Phase 6-G 구현 결과」.
- **6-H 지도** (U7·U8·U9 뒤. 둘로)
  - **H1 지도 블록 저장·그리기**: 서버 허용 목록(jsoup)과 DOMPurify 를 짝으로 넓히고, 블록에는 지도사·좌표·확대·이름만 남긴다. 글 화면은 U7 의 방식으로 그린다(별도 문서면 입구 하나를 더한다). 검증: XSS 벡터 파일에 지도 블록 변형(스크립트·이벤트 속성·주소 주입)을 더하고 짝 시험을 돌린다. 원문처럼 가짜 SDK 로 브라우저 시험을 한다(원문 81:466).
  - **H2 에디터 「지도 넣기」**: 장소 검색·지도 누르기·블록 넣기(Tiptap 노드). 키가 없으면 자리표시.
  - 사용자 확인 전: U7·U8·U9, R5.
  - 결과(2026-12-17): 만들지 않는다. 사용자가 U7 에서 「외부 스크립트 없이 간다」((라))를 골랐다. 자세한 것은 `docs/decisions.md` 「Phase 6 U7 사용자 답」.
  - 결과(2026-12-17, 다시): 「2026-12-17 사용자 지시」로 카카오만 만들었다. 별도 문서 없이 SPA CSP 두 곳에 카카오 출처만 더했다. H1 은 `div[data-map]` 빈 블록(지도사·위도·경도·확대·이름)을 jsoup·DOMPurify 짝으로 열고 `KakaoMap`(키와 블록이 있을 때만 SDK 한 벌, 없거나 실패면 이름 + 카카오맵 링크)으로 그린다. H2 는 Tiptap 원자 노드와 `MapPicker`(장소 검색·지도 누르기·확대·이름)다. 키는 A-201 의 칸(`/api/site` 의 `kakao_map_key`, 공개 값)이다. 자세한 것은 `docs/decisions.md` 「Phase 6-H 구현 결과」.
- **6-I 로고·파비콘** (작다, U13 뒤): 27·31, 24 의 Organization 넓히기. 검증: 지정이 없으면 기본 마크, 사진 처리를 거친 png·jpg 만 받음, JSON-LD `logo` 는 절대 주소.
  - 결과(2026-12-16): U13 (가)대로 A-201 에 사진 두 칸(`site.logo`·`site.favicon`)을 두었고, 테마 JSON 의 로고 거부는 그대로다. 파비콘은 404 밖 모든 껍데기의 `<link rel="icon">`, 로고는 공개 머리글과 홈 Organization `logo`(상호가 있을 때만)다. `/api/site` 에 두 값이 공개된다. 자세한 것은 `docs/decisions.md` 「Phase 6-I 구현 결과」.
- **6-J 테마 화면 A-212** (U12 뒤, 둘로)
  - **J1 선언·저장·권한**: `screens` 거부(`shared/ThemeSpec.java:43`)를 풀고, 값은 JSONB 한 표에 둔다(게시판별 CREATE TABLE 금지와 같은 길). 화면 스코프 권한을 두고, 테마를 바꿨다 되돌려도 값이 남는다.
  - **J2 관리 화면·공개 값**: 사이드바, 칸 종류별 입력(링크는 `shared/LinkCheck.java`, 사진은 A-310 처리), 공개 API 의 값.
  - J1 결과(2026-12-16): U12 (가)+(다)대로 설정형 화면만이다. 칸은 `text`·`textarea`·`url`·`image` 넷, 값은 `theme_screen_values`(테마 키·화면 키·JSONB, V33), 권한은 원문 D41 대로 `theme.edit_content` 에 `role_permissions.theme_screen` 범위다. 관리자 API 는 GET·POST `/api/admin/theme-screens/{key}`(재인증 없음, 기록에 값 없음)다. 테마를 지워도 값은 남는다. 자세한 것은 `docs/decisions.md` 「Phase 6-J1 구현 결과」.
  - J2 결과(2026-12-16): 관리 사이드바 「테마 설정」은 고칠 수 있는 화면만 주는 `GET /api/admin/theme-screens` 로 그리고, A-212 화면(`/admin/theme-screens/:key`)은 선언대로 칸 넷을 그린다(사진은 A-310 올리기, `page.update`). 공개 값은 익명 `GET /api/theme-screens`(JSON 까지, 공개 읽기 IP 한도)이고 그리기는 설치처 몫이다(U12 (가)). 제목·라벨·값의 방향 제어 문자는 서버가 거부한다(J1 M-3). A-403 화면 고르기는 J1 I-1 결정 대기라 만들지 않았다. 자세한 것은 `docs/decisions.md` 「Phase 6-J2 구현 결과」.
  - J3 결과(2026-12-16): J1 I-1 을 사용자 확정대로 풀었다 — 화면 범위 부여는 `(theme_key, theme_screen)` 쌍이고(V34, 짝 CHECK, 테마 키 없는 옛 행은 삭제) 켜진 테마의 같은 키일 때만 화면을 연다. A-403 은 켜진 테마의 화면 하나로 `theme.edit_content` 를 준다. A-212 저장은 폼이 연 `theme_key` 를 싣고, 테마가 바뀌었으면 409 다. 테마를 지우면 그 테마의 화면 범위 부여도 지운다(독립 검토 I-1). 자세한 것은 `docs/decisions.md` 「Phase 6-J3 구현 결과」.

**임계 경로**: U2 → 6-D → 6-E → U4·U5·U6 → 6-F1 → 6-F2a → 6-F2b → 6-F3 → 6-F4. 지도(6-H)는 이 길과 따로지만 U7 이 가장 늦게 풀릴 수 있다. 원문의 임계 경로 첫 작업은 W6-01(원문 81:519)인데, 여기서는 이미 있다.

## 3. 결정 필요

선택지 순서는 우열이 아니다. 「추천」은 확정이 아니다.

### 3.1 사용자 몫

| # | 질문 | 선택지 | 추천과 이유 | 되돌리는 비용 |
|---|---|---|---|---|
| U1 | **원문 「선택」 항목을 넣는가**: FR-218 아이디 저장, FR-720 메뉴 숨김, FR-721 끌어다 놓기, FR-310 로고·파비콘, FR-714 GA4, FR-722 S3 자동 백업 | (가) 모두 (나) 외부 의존이 없는 넷(218·720·721·310)만 넣고, GA4 는 U7, S3 백업은 U4 답을 따른다 (다) 모두 뺀다 | (나). 작고 새 공격 면이 거의 없다(아이디 저장 쿠키 하나) | 만들기 전이면 없음 |
| U2 | **백업을 만드는 방법**(FR-713·715, 필수) | (가) 앱이 `pg_dump -Fc` 를 자식 프로세스로 부른다(원문). 복원은 `deploy.md` 9절의 `pg_restore` 그대로다. 대가: `pg_dump` 는 자기보다 새 major 판의 서버를 덤프하지 않는다(확인, PostgreSQL 문서). 그래서 서버에 같은 판 이상의 클라이언트가 있어야 하고, DB 가 다른 호스트인 설치처는 클라이언트를 따로 깐다. NFR-103 통과 기준 「별도 프로세스가 없다」(decisions.md:33)를 글자대로 읽으면 걸리므로 「상주 프로세스가 없다」로 고쳐야 한다 (나) JDBC `COPY` 로 자체 형식을 만든다. 바이너리는 필요 없지만 복원 도구를 우리가 만들고 시험해야 하고 `pg_restore` 를 못 쓴다 (다) 앱 안 백업을 만들지 않는다. FR-713·715 를 사용자 승인 후 제외하고 `deploy.md` 7절 + Lightsail 스냅숏으로 간다 | (가). 덤프 형식을 직접 만들지 않고 복원 문서를 그대로 쓴다. 판이 맞지 않으면 A-604 가 원인을 보인다 | 중간. (가)→(다)는 화면·코드를 지우면 되지만, (나)는 받아 간 형식이 남는다. (가)는 시험 호스트에도 `pg_dump` 18 이상이 든다(6-D) |
| U3 | **백업 묶음의 내용과 보호** | 내용: 덤프 + 업로드. 설정 파일(`seal.key`·DB 비밀번호·`origin.secret`)은 넣지 않는다(FR-722 의 `secret_key` 규칙과 같다). 세션 두 표의 데이터는 덤프에서 뺀다(6-D). **저장소가 S3 일 때 「업로드」**: (ㄱ) 묶음은 덤프만 넣고 화면에 「사진·첨부는 버킷에 있다 — 버킷의 버전 관리를 켜 두어야 지켜진다」고 안내한다 (ㄴ) 버킷을 서버로 내려받아 묶는다. 보호: (가) 암호화 없음. TLS + superuser + 재인증 + 작업 로그이고, 받은 뒤는 운영자 몫이다(원문) (나) 암호 걸린 zip(라이브러리 추가) (다) 공개 키 암호화(서버에 공개 키 설정) | 보호는 (가) + 화면 경고 한 줄. 원문과 같고 의존성이 없다. 덤프 안의 봉인된 비밀은 `seal.key` 없이 열리지 않는다(`shared/Seal.java:16`) — 그래서 설정 파일을 따로 보관하지 않으면 복원해도 봉인 값이 열리지 않는다는 것을 같은 경고에 적는다. S3 일 때는 (ㄱ): (ㄴ)은 버킷 크기만큼 서버 디스크·전송·시간이 들고, Lightsail 버킷에는 객체 버전 관리가 있고 기본은 꺼짐이다(확인, Lightsail 「Enable and suspend object versioning」). 다른 S3 호환 저장소는 확인 안 함 | 낮음. (나)·(다)·(ㄴ)은 나중에 더할 수 있다 |
| U4 | **업로드를 S3 에 둘 수 있게 하는가**(FR-717, 필수) | (가) 원문대로. 기본은 로컬이고, A-210 에서 S3 호환으로 바꾸며, 옮기기가 있다 (나) 만들지 않는다. 사용자 승인 후 제외하고 로컬 디스크 + 스냅숏으로 간다 (다) S3 만 둔다(로컬 없앰). 설치와 시험이 버킷을 요구하게 된다 — 설치에 바깥 자원을 먼저 요구하지 않는다는 DEC-3.3(콘솔 토큰 금지, request-core.md:93)과 같은 취지에 닿는다 | (가). 지금 설치처는 바뀌지 않고, 디스크가 차거나 서버를 옮길 때 길이 생긴다. Phase 에서 가장 큰 일이라 (나)도 성립한다 | 높음. 한 번 버킷에 올린 파일은 옮기기 없이는 되돌릴 수 없다 |
| U5 | **S3 클라이언트** | (가) AWS SDK for Java 2.x 의 동기 `S3Client`. `endpointOverride` 와 `forcePathStyle(true)` 로 S3 호환 저장소를 가리킨다(확인, AWS SDK 안내 「Work with Amazon S3」) (나) JDK `HttpClient` 에 SigV4 서명을 직접 붙인다 (다) 다른 S3 호환 클라이언트(확인 안 함) | (가). 서명을 직접 만들지 않는다(CLAUDE.md 「검증된 라이브러리」). 대가와 조건:<br>· 소켓을 SDK 의 HTTP 클라이언트가 쥐므로 SMTP 꼴(`mail/SmtpTransport.java:260-276`)의 「접속 직전 169.254 판정」이 공짜가 아니다. HTTP 클라이언트의 DNS 해석 지점에서 판정한다(방법은 도입 때 확인).<br>· 기본 자격증명 체인은 시스템 속성·환경 변수·공유 설정 파일을 읽고 마지막에 EC2 인스턴스 메타데이터를 부른다(확인, 「Default credentials provider chain」). 자격증명·리전은 명시 값(봉인한 키)만 쓴다.<br>· 2.30.0 부터 올리기에 CRC32 체크섬을 기본으로 붙이고, S3 호환 저장소와의 호환을 위해 `LegacyMd5Plugin`·`WHEN_REQUIRED` 설정이 있다(확인, 「Data integrity protection with checksums」). 고를 값은 도입 때 가짜·실제 S3 호환 서버로 정한다.<br>· 의존성 크기와 상주 메모리는 재지 않았다(5절). 판·기본 HTTP 클라이언트·취약점은 도입 때 확인한다 | 중간. 경계(F1) 뒤라 구현 하나만 바꾸면 된다 |
| U6 | **S3 자격증명의 자리** | (가) A-210 에 넣고 DB 에 봉인한다(원문, request-core.md:238) (나) 설정 파일(0600)에 둔다. 화면 권한보다 큰 값으로 보는 것이다 (다) Lightsail 버킷의 인스턴스 연결(리소스 접근). Lightsail 문서에 이 길이 있다(확인). SDK 가 그 자격증명을 어떻게 받는지는 확인 안 함 | (가). 봉인·다시 안 보임·작업 로그에 값 없음이 이미 있다 | 낮음 |
| U7 | **외부 스크립트와 CSP**(GA4·Turnstile·지도) — 이 Phase 에서 가장 큰 결정 | 지금 CSP 는 빌드 `<meta>`(`vite.config.ts:10`)와 껍데기 헤더(`ops/ShellSecurity.java:31`) 두 곳이고 **교집합으로 걸린다**(aws-config.md:100). (가) 둘 다에 고정 출처를 더한다. 모든 설치처에서 키가 없어도 열린다. 구글 지도는 `'unsafe-eval'`·`blob:` worker 를 요구하고, 허용 목록 방식은 XSS 를 막지 못한다고 구글이 경고한다(확인) (나) 외부 스크립트가 필요한 화면은 별도 문서에 별도 CSP 를 둔다. 결제 문서 `pay.html`(`vite.config.ts:12-14`)이 별도 CSP 의 선례지만, 그것은 최상위로 여는 문서다. 지도를 글 화면 안의 iframe 으로 넣으려면 지금 막는 것을 풀어야 한다: SPA·껍데기 CSP 의 `frame-src 'none'`(`ops/ShellSecurity.java:31`), 지도 문서에 붙을 `frame-ancestors 'none'`·`X-Frame-Options: DENY`(aws-config.md 4절). 그래서 지도 문서 경로에 CloudFront 동작·응답 헤더 정책을 따로 두는 4-F 개정이 따른다. 지도 문서를 Spring 이 내면 껍데기 체인의 `frameOptions(deny)`(`ops/ShellSecurity.java:81`)도 걸린다. **같은 출처 문서라는 점이 (나)의 전제를 깎는다**: 같은 출처 iframe 은 `window.parent` 로 부모 DOM 과 `XSRF-TOKEN` 쿠키에 닿고, 새 창도 세션 쿠키가 붙는 같은 출처 문서다. 그래서 iframe 이면 `sandbox="allow-scripts"`(`allow-same-origin` 없음)가 전제이고, 그때 지도사 키의 도메인 검사가 통과하는지는 확인 안 함이다. 지도 문서의 `connect-src` 에서는 `'self'` 를 뺀다. Turnstile 은 폼 화면 자체라 이 길이 맞지 않는다 (다) `<meta>` 를 빼고 Spring 이 설정에 맞춰 헤더를 낸다. failover 때 S3 의 SPA 는 CSP 없이 뜬다(CloudFront 정책은 `frame-ancestors` 만, aws-config.md:99) (라) 외부 스크립트 기능을 만들지 않는다 | 지도는 (나) — 단 sandbox iframe 에서 지도사 SDK 가 도는지 확인되는 것이 조건이고, 안 되면 (가)와 (라)를 다시 견준다. Turnstile·GA4 는 (가)로 출처만 좁게 연다. SPA 전체에 `unsafe-eval` 을 걸지 않으려는 것이다. 필요한 출처: Turnstile 은 `script-src`·`frame-src` 에 `https://challenges.cloudflare.com`(지금 `frame-src 'none'`), GA4 는 `script-src-elem` 에 `https://www.googletagmanager.com` 과 `img-src`·`connect-src` 의 구글 출처 여럿(확인) | 중간. 넓힌 뒤 좁히면 그 기능이 깨진다. (나)의 iframe 은 4-F 콘솔 값도 바꾼다 |
| U8 | **지도사 범위**(FR-716, 필수) | (가) 셋(네이버·카카오·구글, 원문) (나) 하나부터 시작하고 사용자가 고른다 (다) 스크립트 없는 링크(지도 앱으로 여는 주소)만 (라) 사용자 승인 후 제외 | (나). 지도사마다 SDK·장소 검색·키 등록이 다르다(카카오는 사이트 도메인 등록 필수·`libraries=services`, 네이버는 `ncpKeyId`·geocoder 서브모듈 — 확인). 셋이면 가짜 SDK 시험도 세 벌이 된다 | 낮음. 둘째·셋째는 같은 블록 꼴에 더한다 |
| U9 | **정화 허용 목록을 넓히는가** — 지금은 사용자 답 「굵게·링크·사진」(decisions.md:479) | (가) 지도 블록 하나만 (나) 원문 D60 전체(표·밑줄·색·정렬·유튜브 iframe) (다) 그대로(지도 없음). 블록에 `data-*` 가 필요하면 DOMPurify `ALLOW_DATA_ATTR: false`(decisions.md:470)와 부딪힌다. 속성 이름을 하나씩 허용하고 짝 시험·XSS 벡터를 함께 고친다 | (가). U8 이 (라)·(다)면 (다) | 높음. 넓힌 뒤 저장된 본문은 좁히면 깎인다 |
| U10 | **스팸 방지 범위**(FR-216, 필수) | (가) 원문대로 honeypot + Turnstile. Turnstile 은 키가 있을 때만이고, 없으면 외부 호출 0 (나) honeypot 만 (다) 없음 | (가). honeypot 은 6-C 에서 먼저, Turnstile 은 U7 뒤. SPA·JSON API 에서 honeypot 이 걸러 내는 몫은 추정조차 없다 | 낮음 |
| U11 | **검색 노출(A-211)의 모양**(FR-718, 선택) | (가) 원문대로 A-211 을 따로 둔다. 대표 이미지·소유 확인(구글·네이버·빙)·끄기·robots 추가 규칙이고, 기본 설명은 A-201 에서 옮긴다 (나) A-201 에 칸을 더한다 (다) 끄기만. 끄기는 메타 + `X-Robots-Tag` 다. failover 때 S3 의 SPA 에는 둘 다 없다 | (가). failover 때 빠지는 것은 받아들인다 — 장애가 짧다는 가정이다(추정) | 낮음 |
| U12 | **테마 화면 A-212 를 D-1 아래에서 어떻게**(FR-311, 필수) | 테마는 JS 를 실행하지 않는다(D-1). 그래서 테마가 선언한 값을 그릴 템플릿이 없다. (가) 선언·저장·권한·관리 화면·공개 API 값까지만 만든다. 그리기는 React 소스를 고친 설치처 몫이다(D-1 「코드 수준 자유도」) (나) 코어 레이아웃 변형에 정해진 자리를 두고 그 키를 테마가 채운다 (다) 설정형 화면만 만든다. 모음형(목록 추가·삭제)은 DEC-3.10 「관리자 CRUD 자동 생성기 금지」(request-core.md:91)에 가깝다 (라) 사용자 승인 후 제외 | (가)+(다). 원문에서는 FR-311 과 DEC-3.10 이 함께 있었지만, 모음형은 경계가 흐리다 | 중간. 선언 형식은 한 번 내면 테마 작성자가 기댄다 |
| U13 | **로고·파비콘의 자리**(FR-310, 선택) — 테마는 정적 파일 없는 JSON 한 파일(부록 A FR-307) | (가) A-201 에 사진으로 올린다(기존 사진 처리, png·jpg. SVG·ICO 는 받지 않는다) (나) 테마 선언이 올린 사진 id 를 가리킨다 (다) 뺀다 | (가). 새 파일 형식을 받지 않는다 | 낮음 |
| U14 | **사이트 확장**(49~51, FR-728~730, 선택) | (가) Phase 6 밖으로 둔다. 코드 수준 확장은 소스를 고치는 길이다(D-1) (나) 코어를 Maven 라이브러리로 내고 사이트 저장소가 의존해 자기 jar 를 빌드한다. 빌드 시점이라 「런타임 플러그인 로더 없음」(request-core.md:92)에 걸리지 않는다 (다) 문자 인증 로그인만 | (가). 부록 A 에도 아직 없다(appendix-a.md:5). 고르면 부록 A 에 세 행을 옮긴다 | 없음 |

### 3.2 역할 몫 (사용자 확인 전)

| # | 질문 | 추천 | 대안 |
|---|---|---|---|
| R1 | 백업을 한 요청 안에서 만드는가 | 아니다. 만들기는 POST → 202 로 받아 6-D 가 만드는 실행기(한 번에 하나)가 `backup.dir` 에 만든다. 6-E 는 같은 실행기에 시각 트리거·보관만 얹는다. 내려받기는 다 만든 파일을 목록 id 로 GET 한다. 한 요청 안에서 다 만든 뒤 내주면 첫 바이트가 `spring-api` 응답 시한 60초(aws-config.md:33)를 넘기 쉽고, GET 은 CloudFront 가 다시 보내(aws-config.md:35) `pg_dump` 가 겹쳐 돈다. 디스크 여유는 `media.min-free` 꼴로 검사한다 | 바로 흘린다. 디스크는 안 쓰지만 실패가 잘린 파일이 되고 위 시한에 걸린다 |
| R2 | 저장소 경계(F1)를 언제 만드는가 | U4 가 (가)일 때만 만든다. 쓰는 곳이 로컬 하나면 추상화하지 않는다(CLAUDE.md) | 미리 만든다 |
| R3 | honeypot 을 채운 제출의 응답 | 성공과 같은 응답에 저장만 하지 않는다(원문 「저장하지 않는다」). 봇에게 알리지 않는다 | 422 |
| R4 | S3 시험 | 루프백 가짜 S3 서버(JDK `HttpServer`, 3-D CQ10 선례). 실제 S3 호환 서버로 한 번 도는 것은 실측으로 따로 적는다 | S3 호환 컨테이너를 늘 띄운다(시험 시간·메모리) |
| R5 | 지도 블록의 꼴 | 서버가 지도사·좌표·확대·이름만 남기고 나머지를 버린다. 좌표·확대는 숫자 범위로, 이름은 글자로만 그린다. 마크업은 스펙에서 정한다 | 원문 마크업 그대로 |
| R6 | 아이디 저장 쿠키의 경로(원문과 다른 곳) | 원문 `Path=/login` 은 쓸 수 없다. `/login` 문서는 요청자를 보지 않는 껍데기라(`ops/ShellController.java:44`, D-2) 쿠키를 읽어 줄 곳이 없다. 로그인 API 가 쿠키를 쓰고, 로그인 화면이 API 로 값을 받는다(경로는 `/api/` 아래) | 기능을 빼기(U1) |

## 4. 보안·성능 위험 — D86 을 Java·React 판으로

이 Phase 가 새로 여는 면만 적었다. 「이미 있음」은 확인한 것이다.

| 면 | 새로 여는 것 | 이미 있음 | 이 Phase 에서 더할 것 |
|---|---|---|---|
| 업로드 경로·S3 키 | 버킷 키, 경로 순회 | 파일 경로는 행의 `stored_path` 로만 만든다(`ops/MediaController.java:21`). 파일 이름을 재생성하고 tika 로 대조한다(부록 A FR-506) | S3 키도 서버가 만든 이름만 쓰고 요청 값은 넣지 않는다. 업로드는 로컬 검증을 다 지난 뒤 버킷에 가고, 내려줄 때는 같은 처리기가 권한을 다시 본다(원문 86:110) |
| 업로드 내용 | SVG·폴리글랏·EXIF·크기(로고·대표 이미지·테마 사진 칸) | 사진은 다시 인코딩해 EXIF 를 지운다(`shared/Photo.java:40`). 화소 상한은 디코드 전이다(`:54·120`). 첨부는 `attachment` + nosniff(`board/AttachmentsController.java:310-314`), 사진은 `inline` + CORP(`shared/PhotoStore.java:235`) | 새 사진 칸은 같은 처리만 지난다. SVG·ICO 는 받지 않는다(U13) |
| 에디터 HTML(XSS) | 지도 블록의 속성 | 서버 jsoup 허용 목록 + DOMPurify 짝 시험(decisions.md:470-472), `img` 는 `/api/media/<uuid>` 만 | 허용 목록·짝 시험·XSS 벡터를 함께 넓힌다(U9·R5) |
| 외부 스크립트·CSP | GA4·Turnstile·지도 SDK | 두 곳 모두 `script-src 'self'`(`vite.config.ts:10`, `ops/ShellSecurity.java:31`). 결제 문서만 따로다(`vite.config.ts:14`). 재설정·인증 토큰은 주소 조각에 오고 첫 그리기 전에 지운다(`features/account/resetToken.ts:7-13`) | U7. 비밀이 든 주소에는 외부 스크립트를 싣지 않고(request-core.md:260), SPA 이동으로 토큰 경로에 와도 GA 전송이 없게 한다(6-G). 같은 출처 지도 문서는 sandbox iframe 이 전제다(U7) |
| 백업 파일 | 덤프(비밀번호 해시·이메일·주문·봉인된 비밀·**살아 있는 세션 ID**), 업로드(비공개 첨부) | 손 백업 폴더 0700(deploy.md:273) | superuser + 재인증 + 작업 로그(request-core.md:250). 설정 파일 빼기(U3). 세션 두 표의 데이터 빼기(`--exclude-table-data`, `V2__auth.sql:33-53`). 파일 이름은 받지 않고 목록의 id 로만 고른다. `pg_dump` 는 셸 없이 인자 배열로 부르고 비밀번호를 명령줄에 싣지 않는다 |
| S3 자격증명·SSRF | 액세스 키, 엔드포인트, SDK 의 기본 자격증명 체인 | `shared/Seal.java`(AES-256-GCM, AAD = 키 이름), SMTP 169.254 판정은 접속 직전(`mail/SmtpTransport.java:260-276`) | 같은 봉인. 169.254 판정은 SDK HTTP 클라이언트의 DNS 해석 지점에서(U5). 자격증명·리전은 명시 값만 — 기본 체인은 인스턴스 메타데이터를 부른다(확인). 엔드포인트는 호스트·포트만 받는다(request-core.md:246). 키는 화면에 다시 보이지 않는다. 저장·연결 확인·옮기기는 superuser + 재인증이고 연결 확인은 오류 코드만 그린다(원문 86:110) |
| 버킷 공개 | 업로드 버킷 | 프런트 버킷은 OAC·`s3:GetObject` 만(aws-config.md 6절) | 업로드 버킷은 프런트 버킷과 따로, 공개 차단. 서명 주소를 화면에 싣지 않는다(request-core.md:266) |
| 검색 노출 | 소유 확인 값, robots 추가 규칙 | PD-11 이스케이프(`ops/ShellController.java`), robots 고정 규칙(`ops/SitemapController.java:51`) | 붙여 넣은 태그에서 값만 뽑는다(형식·길이). robots 는 줄 단위로 검사한다(개행·지시어). failover 때 noindex 가 빠진다는 것을 문서에 적는다(U11) |
| Turnstile `siteverify` | 바깥 호출 | 외부 API 주소는 코드에 둔다(request-core.md:314) | 호출 시한을 두고, 실패하면 거부한다. 시크릿은 봉인한다 |
| 아이디 저장 쿠키 | 이메일이 든 쿠키 | 세션 쿠키 플래그 시험(request-core.md:228) | HttpOnly·Path·SameSite. 손댄 값은 쓰지 않는다(검증 방법은 스펙) |
| 테마 화면 값 | 링크·사진·긴 글 | `shared/LinkCheck.java`, 사진 처리, React 이스케이프 | 값 크기 상한, 링크 스킴 검사 |
| 메뉴 숨김 | — | 권한은 서버가 판정한다 | 숨김은 편의일 뿐이고 주소로는 열린다(원문 FR-720) |

**성능·메모리**(모두 추정. 재지 않았다)
- `pg_dump` 는 JVM 밖의 자식 프로세스라 512MB·1GB 서버(NFR-101, D-4 보류)에서 앱과 메모리를 나눠 쓴다.
- 업로드 묶음은 파일을 메모리에 모으지 않고 흘려 써야 한다. 묶음 크기만큼 디스크가 든다(R1).
- S3 를 거쳐 서빙하면 요청 스레드가 전송 내내 잡힌다(Tomcat 스레드 기본 200, 4-B PB-1).
- SDK 의 상주 메모리와 기동 시간 증가가 있다.
- 사진 처리 자리 `Semaphore(1)` 은 저장소와 무관하게 그대로다. 사진 처리는 이미 메모리 상한 안에 묶여 있다(`PhotoHeapTest`).

## 5. Phase 4 와의 접점

- **4-D 껍데기·CSP**
  - CSP 는 세 곳이다: 빌드 `<meta>`, 껍데기 헤더, CloudFront 응답 헤더 정책(`frame-ancestors` 만, aws-config.md:99-102). 앞의 둘은 교집합이다. 6-G·6-H 는 4-D 의 CSP 짝 시험을 함께 고친다.
  - 6-B 는 `ops/ShellController.java`(NOINDEX·메타)와 `ops/SitemapController.java`(ROBOTS)에 얹는다. 대표 이미지는 PD-10 의 `og:image` 기본값이 된다.
  - failover 때 S3 의 SPA 에는 Spring 이 넣는 것(noindex·소유 확인·메타)이 하나도 없다.
- **4-B 한도**
  - 올리기 한도(`upload-ip` 시간당 300, 첨부 동시 8, 사진 자리 하나, 본문 1 MiB)는 저장소가 S3 여도 같은 자리에서 센다.
  - 백업 만들기는 요청 안에서 하지 않는다(R1). 다 만든 파일을 내려받는 GET 은 관리자 한도(분당 60) 안의 요청 하나지만 크면 오래 간다. `connection-timeout=20s`(PB-1)는 유휴 시한이라 흐르는 응답은 끊지 않는다고 본다(추정).
- **4-E 백업·업그레이드 문서 — 중복해서 만들지 않는다**
  - `deploy.md` 7절(손 백업 3종)과 9절(복원)이 이미 있다. 새 복원 문서는 만들지 않지만 9절은 그대로 쓸 수 없다. 9절은 `.dump`·`uploads-$T.tgz`·jar·properties 를 따로 읽고(`deploy.md:259-266·313-318`), 앱 묶음에는 설정 파일·`seal.key`·jar 가 없다. 묶음만으로는 봉인된 비밀(SMTP 비밀번호·PG 키)을 되살리지 못한다.
  - 그래서 6-D 가 고칠 것:
    - 9절에 앱 묶음을 푸는 줄과 「설정 파일(`seal.key`)은 따로 보관해야 봉인 값이 열린다」를 더한다. A-604 경고에도 같은 문장(U3).
    - `deploy.md:118`(`backup.dir` 미사용)·`:279`(관리자 백업 없음)를 고친다.
    - 7절 끝에 「A-604 로도 받는다」 한 줄.
  - `ReadWritePaths` 는 확인했다: `ReadWritePaths=/opt/ondolith-j`(`deploy.md:71`)이고 `backup.dir` 기본값은 설정 파일 옆 `backups`(`config/ConfigFile.java:55`)라 그 안에 든다. 설치처가 `backup.dir` 을 밖으로 바꾸면 그 줄도 고쳐야 한다는 것을 문서에 적는다.
- **4-F AWS**
  - U7 (나)에서 지도를 iframe 으로 넣으면, 지도 문서 경로에 따로 동작과 응답 헤더 정책(`frame-ancestors 'self'`, `X-Frame-Options` 없음)이 필요하다. 지금 정책은 `DENY`·`frame-ancestors 'none'` 이다(aws-config.md 4절). Spring 이 내면 `ops/ShellSecurity.java:81` 의 `frameOptions(deny)` 도 고친다.
  - 업로드 버킷은 프런트 버킷과 다른 비공개 버킷이다(request-core.md:266). `aws-config.md` 6절은 프런트 버킷뿐이라, 6-F2b 가 절 하나(버킷·최소 권한 키·수명 주기 — FR-722 「버킷의 백업은 앱이 지우지 않는다」)를 더한다. AWS 는 미실행으로 남는다.
- **4-G·4-H 릴리즈**: 새 의존성(U5 의 SDK 등)은 `pom.xml` 에 판을 명시하고, 릴리즈 취약점 게이트(`scripts/release.sh`, OSV-Scanner)를 지난다.
- **4-I 측정** — 개발 뒤 한 번, 다시 잴 것
  - 백업 만들기 중 메모리: 앱 + `pg_dump` 합. 512MB 는 4-I 처럼 VM swap 조건이 맞아야 잰다.
  - S3 SDK 를 넣은 jar 의 유휴 메모리.
  - S3 경유 사진 서빙의 처리량(가짜 S3 로).
  - 사진 처리는 다시 재지 않아도 된다(37).

## 6. 확인 못 한 것

- **context7 월 한도 초과**로 라이브러리 문서 조회를 못 했다. 그래서 공식 문서 열세 쪽(머리말)만 직접 열었다. 그 문서로 확인한 것: SDK 의 기본 자격증명 체인 순서와 인스턴스 메타데이터 호출, 2.30.0 부터의 CRC32 기본 체크섬과 `LegacyMd5Plugin`, GA4 의 SPA 기록 기반 page_view·`page_location` 기본값(조각 제외)·`send_page_view` 의 한계. 다음은 확인 안 함이다.
  - AWS SDK for Java 2.x: 최신 판(Maven Central 조회 실패), 기본 HTTP 클라이언트와 그 DNS 해석에 판정을 거는 방법, 의존성 크기, 취약점·유지 상태, 실제 S3 호환 저장소에서 체크섬 기본값이 어긋나는지.
  - Turnstile·GA4·지도 SDK: 판·유지 상태, 요금·이용 약관·호출 한도.
  - 카카오·네이버 지도 SDK 의 CSP 요구: 두 문서 모두 CSP 를 다루지 않는다(확인). 실제 필요한 출처는 브라우저로 재야 한다.
  - sandbox iframe(`allow-same-origin` 없음) 안에서 지도사 SDK 의 키 도메인 검사가 통과하는지.
  - Tiptap 으로 지도 노드를 만드는 API.
  - GA4·Turnstile 을 쓸 때 개인정보 처리방침에 고지할 의무(법률 판단).
- **AWS·PostgreSQL**
  - Lightsail 버킷의 인스턴스 연결로 SDK 가 자격증명을 받는 방법(U6 (다)).
  - 다 만든 큰 파일을 흘려보내는 GET 이 CloudFront 를 지날 때의 시한: `spring-api` 응답 시한 60초가 패킷 사이에도 걸리는지, 그 GET 이 다시 보내지는지.
  - 시험 호스트(맥·CI 러너)에 `pg_dump` 18 이상을 mise 로 고정할 수 있는지.
  - `pg_dump` 에 비밀번호를 넘기는 방법: `pg_dump` 문서 쪽에는 `PGPASSWORD` 가 없고 libpq 환경 변수 절을 가리킨다. 그 절은 열지 않았다.
- **코드**
  - 19: 배송 전 전 품목을 환불한 뒤 송장을 등록하면 주문이 열린 채 남는가. `OrderAdminController` 에서 그것을 막는 관문을 찾지 못했다. ⓔ 의 원문 갈래 자체는 코드로 닫혔다(1절 표).
  - 45·46: E2E 에 저장 알림·확인 창 계약 시험이 있는지는 `src/front/src` 의 `*.test.tsx` grep 으로만 보았다.
  - 15·16·25 는 시험 이름과 스펙 줄로만 대조했고, 이번에 시험을 돌리지 않았다.
  - 6-C: 네 API 각각이 모르는 칸을 버리는지(저장소 전체 설정과 두 시험으로는 확인).
- **원문**: `19-screen-io.md` 의 A-210·A-211·A-212·A-604 절은 위치만 찾았다. 화면·API 명세는 하위 단계 스펙에서 읽는다.
