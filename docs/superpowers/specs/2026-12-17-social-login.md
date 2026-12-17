# 소셜 로그인 — 구글·카카오·네이버 (FR-208·213·709, P-106·107·111, A-206)

원문: ondolith `docs/74-social-login.md`, `12-screens-public.md` P-106~111, `19-screen-io.md` P-106·107, `13-screens-admin.md` A-206, `15-access-control.md` 5절.
원문을 따른다. 아래 「원문과 다른 것」만 다르다.

## 사용자 답 (2026-12-17)

- 소셜 버튼으로 계정을 만들지 않는다. 로그인한 사람이 「연결」해야 소셜 로그인이 된다. 같은 이메일이어도 자동 연결하지 않는다.

## 구조

- Spring Security `spring-security-oauth2-client` 의 부품(`ClientRegistration`·`OAuth2AuthorizationRequest`·토큰 교환·사용자 정보 읽기)을 쓴다. OAuth 를 직접 구현하지 않는다. `oauth2Login()` 필터는 쓰지 않는다 — 로그인 성공은 `LoginController` 와 같은 길을 지나야 한다. API 와 새 의존성의 취약점은 도입 때 context7·OSV 로 확인한다.
- 프로바이더 셋과 그 주소는 코드 상수다. 클라이언트 ID·시크릿·켜기는 설정 표에서 요청마다 읽는다. 시크릿은 봉인한다.
- 표 `social_accounts(user_id, provider, provider_uid, created_at)`, UNIQUE(`provider`,`provider_uid`), UNIQUE(`user_id`,`provider`), 사용자 삭제에 CASCADE.

## 주소

| 주소 | 누구 | 하는 일 |
|---|---|---|
| `GET /api/auth/social/providers` | 누구나 | 켜진 프로바이더 이름 |
| `POST /api/auth/social/{provider}` | 누구나(CSRF) | 로그인 시작. `state` 를 세션에 두고 `{authorize_url}` 을 준다 |
| `POST /api/me/connections/{provider}` | 로그인 + 재인증 | 연결 시작. 같은 모양 |
| `GET /api/auth/social/{provider}/callback` | 누구나 | `state` 대조(1회용·프로바이더 일치), 코드 교환, 로그인 또는 연결, **302 만 한다** |
| `GET /api/me/connections`, `DELETE /api/me/connections/{provider}` | 본인 | 목록(프로바이더·연결 시각만), 해제(재인증) |
| `GET`·`POST /api/admin/social` | superuser + 재인증(저장) | A-206. 콜백 주소는 보여 주기만 한다 |

- 콜백 주소는 설정 파일의 사이트 주소 + 경로다. 요청의 Host 를 쓰지 않는다.
- 콜백의 결과는 화면 주소의 짧은 코드로만 넘긴다(`/login?social=…`, `/me/connections?social=…`). 프로바이더의 글·코드·토큰은 화면·로그에 남기지 않는다.
- 화면: 로그인 화면의 단추, `/me/connections`, 관리자 「소셜 로그인」.

## 지켜야 할 것

- 연결되지 않은 소셜 계정: 세션 없이 「연결된 계정이 없습니다. 로그인한 뒤 연결하세요」. 계정 유무를 말하지 않는다.
- 로그인 성공: 세션 ID 재발급, `sessions_valid_from` 은 연결을 읽는 질의에서 함께 읽은 값, 비활성 거부, 이메일 미인증은 비밀번호 로그인과 같은 처리, 관리자면 작업 로그.
- 연결 시작 때의 사용자와 콜백 때의 세션 사용자가 같아야 한다. 그 사이 회수된 세션은 연결하지 못한다(쓰는 문장에서 확인).
- 마지막 로그인 수단은 해제할 수 없다(`password_hash = ''` 이고 연결이 하나). 동시 해제 두 건에도 지켜진다.
- A-402 강제 재설정(회수)과 탈퇴는 연결을 함께 지운다. 같은 트랜잭션.
- 키 없이 켜면 422. 빈 시크릿은 「그대로」. 저장은 작업 로그(값 없음).
- 로그인 시작·콜백에는 IP 한도를 건다(익명이 세션 행을 만든다).
- 바깥 호출에는 연결·읽기 시한을 둔다. 시험은 127.0.0.1 의 가짜 인가 서버로만 한다. 실제 프로바이더 왕복은 「미실행」.

## 원문과 다른 것

| 원문 | 여기 | 이유 |
|---|---|---|
| `/auth/{provider}[/callback]` | `/api/auth/social/…` | CloudFront 가 `/api/*` 를 Spring 으로 보낸다 |
| 시작은 POST → 302 | POST → `{authorize_url}` | CSP `form-action 'self'` 는 폼 제출 뒤 리다이렉트도 막는다 |
| 콜백 주소를 요청에서 계산 | 설정의 사이트 주소 | 메일 링크와 같은 규칙, Host 위조를 막는다 |
| 같은 이메일 계정이 있으면 그렇다고 안내 | 안내 문구 하나, 이메일 범위를 요청하지 않음 | 계정 열거를 만들지 않고 받는 개인정보를 줄인다 |
| 연결 시작 폼에 비밀번호 | 이 저장소의 재인증 | 재인증 길이 하나다 |
| 로그인하면 재인증 창이 열림 | 소셜 로그인은 비밀번호 없는 계정에만 연다 | 프로바이더 계정 탈취가 파괴적 작업까지 가지 않게 |
