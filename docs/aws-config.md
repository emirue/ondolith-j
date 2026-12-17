# AWS 구성 — CloudFront·S3·WAF·Lightsail 콘솔 값 (Phase 4-F)

`docs/deploy.md` 의 서버 위에 얹는 AWS 쪽 값이다. 콘솔에 넣을 값을 표로 적었다. CloudFormation·CLI 스크립트는 두지 않는다. 돌려 보지 못한 템플릿은 검증된 것처럼 보이기 때문이다(개요 R12).

- **모두 미실행이다.** AWS 자원을 만들지 않았고 AWS API 도 부르지 않았다(CLAUDE.md, U4).
- 이름·값은 예시다: `www.example.com`(방문자 도메인), `origin.example.com`(서버), `<버킷>`, `<배포 ID>`, `<계정 ID>`.
- 「확인」은 AWS 공식 문서(context7, 2026-12-16)나 이 저장소 코드로 직접 본 것, 「확인 안 함」은 문서에서 문장을 찾지 못한 것, 「사용자 확인 전」은 추천안이다(13절).
- 출처는 `https://docs.aws.amazon.com/` 아래 꼬리만 적는다: `CF:` = `AmazonCloudFront/latest/DeveloperGuide/`, `WAF:` = `waf/latest/developerguide/`, `WAFAPI:` = `waf/latest/APIReference/`, `S3:` = `AmazonS3/latest/API/`, `LS:` = `lightsail/latest/userguide/`.
- **전제**: 문서 요청은 모두 Spring 이 받고, 5xx 일 때만 S3 로 넘어간다. 4-D1 의 U7 (나)·R6·R7 이고 사용자 확인 전이다. (가)를 고르면 2·3·7절이 바뀐다.
- 한눈에: `/api/*` → `spring-api`, `/assets/*`·`/pay.html` → `s3-front`, 그 밖의 모든 문서 → origin group `html`(1차 `spring-html`, 2차 `s3-front`).

## 1. 원본(origin)

| 칸 | `spring-api` | `spring-html` | `s3-front` |
|---|---|---|---|
| 원본 도메인 | `origin.example.com` | `origin.example.com` | `<버킷>.s3.<리전>.amazonaws.com`(REST 끝점) |
| 프로토콜 | HTTPS only | HTTPS only | — |
| HTTPS 포트 | 8443 | 8443 | — |
| 최소 원본 SSL 프로토콜 | TLSv1.2 | TLSv1.2 | — |
| 원본 접근 | — | — | OAC(요청에 늘 서명) |
| 사용자 정의 헤더 | `X-Origin-Verify: <값>` | **같은 이름·같은 값** | 없음 |
| 연결 시도 | 3(기본) | **1** | 3(기본) |
| 연결 시한 | 10초(기본) | **3초** | 10초(기본) |
| 응답 시한 | **60초** | **10초** | 확인 안 함(문서끼리 어긋남) |
| keep-alive 시한 | 5초(기본) | 5초(기본) | — |
| 응답 완료 시한 | 비움 | 비움 | — |
| IP 주소 종류 | IPv4 only(기본) | IPv4 only(기본) | — |

- **원본 항목을 둘로 나누는 까닭**(PD-1): 연결 시도와 시한은 원본 항목의 설정이다. 문서는 빨리 S3 로 넘겨야 하고 API 는 60초를 기다려야 해서, 한 항목으로는 둘을 맞출 수 없다. 같은 도메인으로 원본 항목 둘을 둘 수 있는지는 확인 안 함이다(한 KB 글은 콘솔의 동작 편집이 같은 도메인의 첫 원본에 묶인다고 한다 — 2차 자료). **배포를 만든 뒤 각 동작의 원본 이름이 표와 같은지 다시 연다.** 어긋나면 `/api/*` 가 `spring-html`(응답 10초·시도 1회)을 타서 결제 POST 가 10초에 504 가 된다. 그때는 DNS 이름을 둘(`origin`·`origin-html`, 같은 IP, 인증서 SAN 둘)로 나눈다.
- **`spring-html` 의 값**(추정 — 실측 없음)
  - 연결 1번 × 3초라 서버가 멈췄으면 약 3초 안에 S3 로 넘어간다(계산). 시도가 1번이라 문서 GET 을 다시 보내지 않는다.
  - 응답 10초: 껍데기는 옛 값이 없을 때 가져오기를 최대 3초 기다리고(`ShellSource.TIMEOUT`), 질의는 둘까지다. 넘으면 504 → failover 다.
- **`spring-api` 응답 60초**(RB-9 — 사용자 확인 전): 결제 승인·환불·대사 반영 POST 가 30초를 넘을 수 있고, CloudFront 는 POST 를 다시 보내지 않는다.
  - 범위가 1–120초라 할당량 요청이 필요 없다(확인, `CF:cloudfront-limits.html`).
  - GET 은 응답 시한을 넘으면 연결 시도 수만큼 다시 보낸다(확인, `CF:RequestAndResponseBehaviorS3Origin.html`). A-508 은 최악 약 25초라(PB-6, 계산) 닿지 않는다.
- **keep-alive** 는 Tomcat 유휴 시한(20초, PB-1)보다 짧게 둔다. 원본이 먼저 끊은 연결을 다시 쓸 수 있다는 추정에 기댄 권고다(4-B).
- 사용자 정의 원본의 도메인은 DNS 이름이어야 하고 IP 는 안 된다. 포트는 80, 443, 1024–65535 다(확인, `CF:DownloadDistValuesOrigin.html`).
- 원본 연결은 IPv4 only 가 기본이다(확인, `CF:cloudfront-enable-ipv6.html`). 그래서 IPv6 방화벽에 8443 을 열지 않는다(9절).
- OAC 는 S3 REST 끝점에서만 동작한다. 웹사이트 끝점을 쓰지 않는다(확인, `CF:ecommerce-security-checklist.html`).

## 2. origin group `html`

| 칸 | 값 |
|---|---|
| 원본(차례) | 1차 `spring-html`, 2차 `s3-front` |
| failover 상태 코드 | **500, 502, 503, 504** |
| 원본 선택 기준 | Default |

- **넘어가는 조건**(확인, `CF:high_availability_origin_failover.html`): 1차가 목록의 상태 코드를 낼 때, 1차에 연결하지 못할 때(503 이 목록에 있을 때), 1차가 시한을 넘길 때(504 가 목록에 있을 때). GET·HEAD·OPTIONS 만 넘어가고, 2차에는 같은 요청이 간다. 원문에는 「OPTIONS 를 캐시하는 메서드로 두지 않으면 failover 하지 않는다」는 주의가 있다 — OPTIONS 요청에만 해당한다고 읽었으나(추정) GET·HEAD 만 허용한 기본 동작의 failover 에도 걸리는지는 **실측 전 확인 안 함**이다(`CF:high_availability_origin_failover.html`).
- **넣지 않는 코드**
  - 404: Spring 의 HTML 404 껍데기가 S3 로 넘어가 버린다(PD-1).
  - 403: 원본 확인 403 을 넘기면 설정 실수가 「메타만 조용히 사라짐」으로 가려진다(RD-17 (나), 7절).
- **Spring 이 503 을 내는 경우**(확인, `ShellController`·`ShellSource`): `ondolithj.shell-url` 이 비었을 때, 껍데기를 가져오지 못했고 옛 값도 없을 때, jar 판이 판 규칙 밖일 때, DB 질의가 실패했을 때. 방문자는 메타 없는 SPA 를 본다.

## 3. 동작(behavior)

경로 패턴 동작이 위에서부터 맞춰지고, 기본 동작이 마지막이다.

| 칸 | `/api/*` | `/assets/*` | `/pay.html` | 기본(`*`) |
|---|---|---|---|---|
| 원본 | `spring-api` | `s3-front` | `s3-front` | `html`(origin group) |
| 뷰어 프로토콜 | Redirect HTTP to HTTPS | 같음 | 같음 | 같음 |
| 허용 메서드 | GET, HEAD, OPTIONS, PUT, POST, PATCH, DELETE | GET, HEAD | GET, HEAD | **GET, HEAD** |
| 캐시 정책 | `CachingDisabled` | `CachingOptimized` | `CachingOptimized` | `CachingDisabled` |
| 원본 요청 정책 | `AllViewerExceptHostHeader` | 없음 | 없음 | **없음** |
| 응답 헤더 정책 | 없음 | `ondolithj-static` | `ondolithj-static` | `ondolithj-static` |
| 자동 압축 | 켬(효과 없음, 아래) | 켬 | 켬 | 켬(효과 없음) |
| 함수 | 없음 | 없음 | 없음 | 없음. RD-1 (가)면 Lambda@Edge 하나(7절) |

- **`/api/*`** 는 4-E 그대로다. Host 를 빼고 쿠키·헤더·쿼리를 모두 넘긴다(세션·`XSRF-TOKEN` 쿠키, `X-XSRF-TOKEN` 헤더). Host 를 넘기면 원본 인증서가 방문자 도메인과 맞아야 한다.
- `/api` 한 마디는 `/api/*` 에 들지 않아 기본 동작으로 가고, Spring 이 지금처럼 Problem Details 404 를 낸다(PD-4).
- **기본 동작은 GET, HEAD 만 받는다.** 다른 메서드는 CloudFront 가 403(Invalid method)으로 끊는다(확인, `CF:http-403-invalid-method.html`).
  - 그래서 4-D1 검토 M-3(문서 경로의 OPTIONS 가 api 체인을 타 `XSRF-TOKEN` 을 싣는 것)과 「토큰 붙은 POST 는 405」 한계가 원본에 닿지 않는다.
  - SPA 는 같은 출처라 문서 경로에 preflight 를 보내지 않는다(추정).
- **기본 동작에 원본 요청 정책을 두지 않는다.** 쿠키·쿼리·뷰어 헤더를 넘기지 않는다. 껍데기는 요청자·쿼리를 보지 않으므로(PD-3·12) 잃는 것이 없다.
  - `X-Forwarded-For` 는 정책과 관계없이 CloudFront 가 붙인다(확인, `CF:RequestAndResponseBehaviorCustomOrigin.html`). 원본 확인의 400 은 나지 않는다.
  - **쿠키를 넘기는 정책을 여기에 붙이지 않는다.** 응답이 세션에 따라 갈릴 길을 열지 않는다(D-2).
- **HTML 에서 `Set-Cookie`·`XSRF-TOKEN` 이 캐시되지 않는 조건**(겹으로 둔다)
  1. 기본 동작이 `CachingDisabled` 다. TTL 이 모두 0 이라 응답을 저장하지 않으므로(확인, `CF:using-managed-cache-policies.html`) 남의 적중으로 다시 나갈 길이 없다.
  2. 껍데기 체인은 `Set-Cookie` 를 내지 않는다. 깨진 `SESSION` 쿠키에도 그렇다(4-D1 P4D-1 시험).
  3. OPTIONS 는 원본에 닿지 않는다(위).
  - 「쿠키를 넘기지 않는 동작은 `Set-Cookie` 를 지운다」(`CF:Cookies.html`)는 레거시 캐시 설정 문맥의 문장이다. 정책 방식에서도 같은지는 확인 안 함이라 여기에 기대지 않는다.
- **오류 캐시**: `CachingDisabled` 는 4xx·5xx 를 캐시하지 않는다(확인, `CF:HTTPStatusCodes.html`). 배포 전체의 사용자 정의 오류 응답은 두지 않는다(4-E 결론).
- **`CachingOptimized`** 는 최소 TTL 1초라 원본이 `no-cache` 여도 엣지가 1초는 캐시한다(확인, 같은 문서). 쿼리·쿠키는 캐시 키에도 원본 요청에도 없다. `/pay.html?order=…` 의 쿼리는 브라우저가 읽는다.
- **압축**(R9 — 사용자 확인 전): CloudFront 압축은 캐시 정책에 Gzip·Brotli 가 켜져 있어야 하는데 `CachingDisabled` 는 꺼져 있다(확인, `CF:ServingCompressedFiles.html`). 그래서 문서와 API JSON 은 압축되지 않는다(문서 해석, 미실행). 앱도 압축하지 않는다. TTL 0 인 사용자 정의 정책에서 압축을 켤 수 있는지는 확인 안 함이다.
  - **사용자 정의 캐시 정책(R9 대안)을 `/api/*` 에 붙이지 않는다.** 최소 TTL 이 0 보다 크면 원본이 `no-store` 여도 캐시하고, `CachingDisabled` 가 아니면 같은 캐시 키의 동시 요청을 한 응답으로 합친다. 쿠키가 캐시 키에 없으면 한 사람의 API 응답이 다른 방문자에게 나간다(확인, `CF:cache-key-understand-cache-policy.html`·`CF:RequestAndResponseBehaviorCustomOrigin.html`). API 압축이 필요하면 Tomcat 압축뿐이다.

## 4. 응답 헤더 정책 `ondolithj-static`(사용자 정의)

| 헤더 | 값 | origin override |
|---|---|---|
| `Strict-Transport-Security` | max-age 31536000, includeSubDomains 켬, preload 끔 | **끔** |
| `X-Frame-Options` | `DENY` | **끔** |
| `X-Content-Type-Options` | `nosniff` | **끔** |
| `Referrer-Policy` | `strict-origin-when-cross-origin` | **끔** |
| `Content-Security-Policy` | `frame-ancestors 'none'` | **끔** |

- **override 를 모두 끈다.** 끄면 원본 응답에 있는 헤더가 이기고, 원본에 없을 때만 정책 값을 더한다(확인, `CF:understanding-response-headers-policies.html`). 그래서 Spring 이 낸 껍데기는 자기 CSP(PD-9: 빌드 CSP + `frame-ancestors`)와 HSTS 를 그대로 낸다. 켜면 PD-9 의 CSP 가 `frame-ancestors 'none'` 하나로 바뀐다.
- **CSP 를 `frame-ancestors 'none'` 하나만 두는 까닭**(RD-4 — 사용자 확인 전)
  - `/pay.html` 의 `<meta>` 는 결제 CSP 다. 헤더와 `<meta>` 는 둘 다 걸리므로, 정책 CSP 가 SPA CSP 면 교집합이 되어 `js.tosspayments.com` 이 막힌다.
  - failover 의 `index.html` 에는 빌드 `<meta>` CSP 가 같은 지시를 건다. 빠지는 것은 `<meta>` 가 걸 수 없는 `frame-ancestors` 하나뿐이다.
  - 콘솔 값은 짝 시험(P4D-1)이 지키지 못해, SPA CSP 를 또 적으면 어긋날 자리가 는다. 대안은 기본 동작에만 빌드 CSP 전체 정책을 따로 두는 것이다.
- 관리형 `SecurityHeadersPolicy` 는 `X-Frame-Options` 가 `SAMEORIGIN` 이라 쓰지 않는다(4-E).
- `/api/*` 에는 정책을 붙이지 않는다. 앱이 같은 헤더와 API CSP 를 낸다(`SecurityConfig`). HSTS 는 TLS 로 받은 요청에만 붙으므로(4-E 로컬 확인) U6 (나)에서 붙는다.

## 5. 배포(distribution) 설정

| 칸 | 값 |
|---|---|
| 대체 도메인 | `www.example.com` |
| 인증서 | ACM 의 `www.example.com`. **us-east-1 에서 발급하거나 가져온다**(확인, `CF:alternate-domain-names-move-create-target.html`) |
| 기본 루트 객체 | `index.html` |
| IPv6(방문자 쪽) | 켬. `X-Forwarded-For` 에 IPv6 이 오고, 앱은 /64 로 묶어 센다(4-A) |
| 사용자 정의 오류 응답 | 없음 |
| WAF | 10절의 web ACL |
| 표준 로그 | 선택. 켜면 쿠키 기록은 끈다(11절) |

- **기본 루트 객체**는 `/` 요청만 `/index.html` 로 바꿔 원본에 보낸다. 하위 경로에는 적용되지 않는다(확인, `CF:DefaultRootObject.html`). failover 때 S3 루트의 `index.html` 이 나가게 하려는 것이다. 1차(Spring)에도 `/index.html` 로 가는지는 실측하지 않았지만, 홈 처리기가 둘 다 받아(`ShellController.home`) 응답이 같다.

## 6. S3

| 칸 | 값 |
|---|---|
| 퍼블릭 액세스 차단 | 넷 모두 켬(확인, `CF:ecommerce-security-checklist.html`) |
| 정적 웹사이트 호스팅 | 끔 |
| 기본 암호화 | SSE-S3(기본값). SSE-KMS 로 바꾸면 OAC 에 키 권한이 더 필요한지는 확인 안 함 |
| 버킷 정책 | 아래 한 문장뿐 |

| 버킷 정책 칸 | 값 |
|---|---|
| Effect | `Allow` |
| Principal | `Service: cloudfront.amazonaws.com` |
| Action | **`s3:GetObject` 하나** |
| Resource | `arn:aws:s3:::<버킷>/*` |
| Condition | `StringEquals` `AWS:SourceArn` = `arn:aws:cloudfront::<계정 ID>:distribution/<배포 ID>` |

- 콘솔은 OAC 를 고를 때 정책을 만들어 복사하게 해 준다(확인, `CF:private-content-restricting-access-to-s3.html`). Action 이 `s3:GetObject` 하나인지 보고 붙인다. 같은 문서의 「read and write」 예(`s3:PutObject` 포함)는 베끼지 않는다. `s3:ListBucket` 도 넣지 않으므로 없는 키는 404 가 아니라 403 이다(확인, `S3:API_GetObject.html`).

**올리는 객체와 메타데이터**

| 키 | 무엇 | `Content-Type` | `Cache-Control` | 차례 |
|---|---|---|---|---|
| `assets/<이름>-<해시>.<확장자>` | 빌드 자산 | 확장자대로 | `public, max-age=31536000, immutable` | 1 |
| `assets/shell/<판>/index.html` | 판별 경로의 껍데기(R7). 프런트 빌드가 `dist/assets/shell/<판>/index.html` 로 만든다(4-G). `dist/index.html` 과 같은 바이트다 | **`text/html`**(필수) | `public, max-age=31536000, immutable` | 2 |
| `pay.html` | 결제 문서 | `text/html` | `no-cache` | 3 |
| `index.html` | failover 때 나가는 SPA | `text/html` | `no-cache` | 4 |

- **`<판>`** 은 jar 의 build-info 판이다. 프런트 빌드에 같은 판을 넣는다(`deploy.md` 1절). 껍데기는 `dist/assets/` 안에 있어 자산을 통째로 올리면 1에서 함께 올라간다 — 확장자가 `.html` 이라 `text/html` 이고 `index.html` 보다 먼저라 괜찮다. 서버의 `ondolithj.shell-url=https://www.example.com/assets/shell/` 과 맞춘다(`deploy.md` 4절). 서버는 이 파일을 CloudFront 를 거쳐 가져온다. 버킷은 OAC 로만 읽힌다(PD-6).
- **껍데기의 `Content-Type` 은 `text/html` 이어야 한다.** `ShellSource` 는 200 응답에 `text/html` 만 받는다(확인, 코드). 어기면 모든 문서가 503 → failover 라, 화면은 뜨고 메타만 사라져 눈에 띄지 않는다. 올린 뒤 A-602 의 `shell` 칸이 비어 있지 않은지 본다.
- **지우지 않는다**: 옛 자산과 옛 판의 껍데기. 옛 `index.html` 을 받은 브라우저가 옛 자산을, 되돌린 옛 jar(`deploy.md` 9절)가 옛 판의 껍데기를 찾는다. 올릴 때 「대상에만 있는 파일 지우기」 선택지를 쓰지 않는다.
- **같은 판 경로에 다시 올리지 않는다**(RD-2). 1년 캐시라 CloudFront 가 옛것을 낸다. 꼭 다시 올렸으면 그 경로를 무효화(invalidation)한다.
- **루트 `index.html`·`pay.html` 을 `no-cache` 로 두는 까닭**: `CachingDisabled` 는 엣지만 막는다. 메타데이터가 없으면 브라우저가 `Last-Modified` 로 짐작해 캐시할 수 있다(RFC 9111 휴리스틱 캐시).
- 차례(자산 → 껍데기 → 결제 문서 → `index.html`)를 지키면 새 문서가 아직 없는 자산을 가리키는 틈이 없다. jar 교체는 그 뒤다(`deploy.md` 8절).

### 업로드 버킷(선택 — 관리자 화면 「파일 저장소」, A-210·6-F2)

사진·첨부를 서버 디스크 대신 S3 호환 버킷에 둘 때만 만든다. 위 정적 버킷과 **다른 버킷**이고 이 사이트 전용이다(키는 DB 의 `stored_path` 그대로다).

| 칸 | 값 |
|---|---|
| 퍼블릭 액세스 차단 | 넷 모두 켬 |
| 버킷 정책 | 두지 않는다. CloudFront 도 브라우저도 버킷을 읽지 않는다 — 앱이 키로 읽어 같은 주소(`/api/media/…`·`/api/attachments/…`·`/api/shop/images/…`)로, 같은 권한 검사를 거쳐 내려준다 |
| 버전 관리 | **켬.** 버킷의 파일은 백업 묶음(A-604)·`deploy.md` 7절의 tar 에 들어가지 않는다. 지우거나 덮어쓴 파일은 이전 버전으로만 되살린다 |
| 기본 암호화 | SSE-S3(기본값) |
| 객체 소유권 | ACL 끔(버킷 소유자 강제). 앱은 ACL·암호화·저장 등급 머리를 보내지 않는다 |

**키(IAM 사용자의 액세스 키) — 최소 권한**

| Action | Resource |
|---|---|
| `s3:GetObject`·`s3:PutObject`·`s3:DeleteObject` | `arn:aws:s3:::<업로드 버킷>/*` |
| `s3:ListBucket` | `arn:aws:s3:::<업로드 버킷>` |

- `s3:ListBucket` 이 없으면 없는 키를 404 대신 403 으로 답한다 — 지워진 파일이 「없음」 대신 서버 오류(500)가 된다. 화면의 「연결 확인」이 이것을 `s3:ListBucket` 코드로 거부한다.
- 다른 버킷·다른 Action 은 주지 않는다. 키는 화면에서 넣고 서버가 봉인해 DB 에 둔다(설정 파일의 `seal.key`). 화면에 다시 보이지 않는다.
- 앱은 **화면에 넣은 키·리전만** 쓴다. 환경 변수·`~/.aws` 프로필·인스턴스 역할(메타데이터)은 읽지 않는다 — Lightsail 인스턴스에 역할을 붙여도 쓰이지 않는다.

**화면 칸**

- 엔드포인트를 비우면 AWS S3 이고 주소는 `https://s3.<리전>.amazonaws.com` 이다(가상 호스트 방식 — 「경로 방식 주소」는 끈다). 중국·GovCloud 같은 다른 파티션은 엔드포인트 칸에 주소를 넣는다.
- R2·MinIO 같은 S3 호환 저장소는 엔드포인트에 `https://호스트[:포트]` 를 넣는다. R2 리전은 `auto`, MinIO 는 대개 `us-east-1` 이고 「경로 방식 주소」를 켠다.
- 저장 전에 「연결 확인」이 `ondolith-j-check/` 아래에 시험 파일을 쓰고·읽고·지운 뒤 지운 키가 404 인지 본다. S3 로 저장할 때도 이 확인을 지나야 저장한다.
- 체크섬은 요구될 때만 보낸다(S3 호환 저장소가 모르는 머리를 거부하지 않게). 엔드포인트가 인스턴스 메타데이터 대역(169.254.0.0/16, IPv6 링크 로컬, `fd00:ec2::254`)으로 풀리면 접속하지 않는다.
- 이전 버전의 수명 주기 규칙(예: 이전 버전 N일 뒤 만료)은 비용에 맞춰 정한다(AWS 문서 확인 안 함 — 미실행).

**옮기기와 자동 백업(6-F3·F4)**

- 「버킷으로 옮기기」는 서버의 업로드 폴더에 남은 사진·첨부(앱 키 꼴의 파일만)를 위 권한으로 올리고, 버킷이 2xx 로 받고 HEAD 의 크기가 서버 파일과 같을 때만 서버의 사본을 지운다(자동 백업 묶음도 같다). 한 번에 40초까지이고 남으면 다시 누른다. 새 권한은 없다(HEAD 는 `s3:GetObject`).
- **옮기는 중에는 버킷 설정(화면 「파일 저장소」)을 바꾸지 않는다.** 설정이 바뀌면 쓰던 연결을 닫아, 보내던 파일이 실패로 끝난다(로컬에 남는다).
- 저장 위치가 S3 면 자동 백업 묶음도 이 버킷의 **`backups/`** 에 간다(`s3:PutObject`, 위 `/*` 에 든다). 앱은 그것을 지우지 않는다.
- **수명 주기 규칙은 접두사 `backups/` 로만 건다**(예: N일 뒤 만료 — 날수가 보관 기간이다). 접두사 없이 버킷 전체에 걸면 사진·첨부가 지워진다. 규칙이 없으면 백업이 모두 쌓인다(AWS 콘솔 값은 확인 안 함 — 미실행).
- 위 키에는 `s3:DeleteObject` 가 있어 앱 키가 새면 `backups/` 도 지울 수 있다. 버전 관리를 켜 두면 지운 객체는 이전 버전으로 남는다(`s3:DeleteObjectVersion` 은 주지 않는다).

## 7. 장애 때 보이는 것 — RD-1·RD-17

| 상황 | 문서 요청 | `/api/*` |
|---|---|---|
| 서버 재시작·멈춤(연결 실패) | 약 3초 뒤 S3 로 넘어간다. `/` 는 SPA 의 대기 화면이고, 깊은 주소는 아래 RD-1 이다 | 5xx(failover 없음) |
| 껍데기·DB 실패(Spring 503) | S3 로 넘어가 메타 없는 SPA | 그대로 |
| Spring 404 | HTML 404 껍데기 그대로 | Problem Details 404 |
| **원본 확인 403**(값 어긋남) | **사이트 전체가 JSON 403**. 403 은 failover 코드가 아니다 | 403 |

**RD-1 — 장애 때 깊은 주소**(사용자 확인 전. 4-D 스펙 추천은 (가), NFR-102 개정을 원하지 않으면 (나))
- **(나) 함수 없음 — 1~6절의 표가 이 값이다.** failover 는 같은 경로를 S3 에 보낸다. `/board/x/<uuid>` 같은 키는 없으므로 S3 의 XML 403 이 보인다(확인, `S3:API_GetObject.html`). `/` 만 기본 루트 객체로 대기 화면이 뜬다.
- **(가) Lambda@Edge 하나를 기본 동작의 origin request 이벤트에 단다.**
  - **함수는 이벤트 전체를 로그로 찍지 않는다.** origin request 이벤트의 `request.origin.custom.customHeaders` 에 `X-Origin-Verify` 값이 들어 있다(확인, `CF:lambda-event-structure.html`). `console.log(event)` 한 줄이면 비밀이 CloudWatch Logs 에 남는다. 함수의 로그 그룹과 수정 권한은 `origin.secret` 과 같은 수준으로 다룬다.
  - 규칙: 요청의 원본이 S3(`request.origin.s3` 가 있음)이고 마지막 마디에 `.` 이 없을 때만 경로를 `/index.html` 로 바꾼다. Spring 으로 가는 요청은 건드리지 않는다.
  - failover 때 2차 요청에서 한 번 더 불린다(확인, `CF:high_availability_origin_failover.html`). us-east-1 에서 만든다(확인, `CF:lambda-at-edge-function-restrictions.html`).
  - origin request 는 캐시 미스마다 돈다(확인, `CF:lambda-how-to-choose-event.html`). 기본 동작은 캐시하지 않으므로 모든 문서 요청에서 돈다.
  - NFR-102 「S3 하나 + CloudFront 하나」에 함수 하나를 더하는 개정이 필요하다. 함수 본문은 고른 뒤 시험과 함께 쓴다(R12).
- **`/sitemap.xml`·`/robots.txt`**(4-D2a): 기본 동작으로 Spring 에 간다. failover 때는 S3 에 그 파일이 없어 오류가 난다(키가 없으면 OAC 는 403 — 확인, 같은 절). 크롤러는 robots 가 4xx 이면 제한이 없는 것으로 읽는다(추정). 장애가 길 것 같으면 S3 에 정적 `robots.txt` 를 두는 안이 있다(4-G 는 만들지 않았다 — 사용자 확인 전, decisions.md 「Phase 4-G 구현 결과」).
- **버린 안**: 4-E 가 임시로 적은 viewer request CloudFront Function(확장자 없는 경로를 `/index.html` 로). CloudFront Functions 는 뷰어 이벤트에서만 돌아(확인, `CF:associate-function.html`) 원본이 S3 인지 모른다. 모든 문서를 `/index.html` 로 바꾸면 Spring 이 늘 홈 메타를 내므로 U7 (나)와 맞지 않는다(RD-1 (라)).

**RD-17 — 원본 확인 값 바꾸기**(4-D1 이 (나)로 만들었다: 403 을 failover 로 가리지 않는다)
1. 새 값을 만든다(`deploy.md` 3절 1번).
2. CloudFront 원본 **`spring-api` 와 `spring-html` 둘 다**의 `X-Origin-Verify` 값을 바꾸고 한 번에 저장한다.
3. 서버 설정 파일의 `origin.secret` 을 바꾸고 재시작한다(`deploy.md` 3절 3·4번).
4. 방문자 쪽에서 확인한다: `curl -sI https://www.example.com/` 이 200·`text/html`, `https://www.example.com/api/site` 가 200.
- 값이 하나라(RA-3) 2번부터 엣지에 다 퍼지고 재시작할 때까지 문서·API 가 모두 403 일 수 있다. 퍼지는 시간은 확인 안 함이다. 한산한 때 한다.
- `spring-html` 을 빠뜨리면 모든 문서가 JSON 403, `spring-api` 를 빠뜨리면 API 만 403 이다.

## 8. 켜는 차례

`deploy.md` 1·2절(서버 준비·루프백 curl 설치)을 마친 뒤다. 4-A 의 「원본 확인(3절 4번)이 끝나기 전에는 포트를 열지 않는다」를 지킨다.

1. Lightsail 고정 IP 를 붙이고 `origin.example.com` 의 A 레코드를 그 값으로 둔다. AAAA 는 두지 않는다(9절).
2. 방화벽을 정리한다(9절). 22 는 관리자 IP 로 좁히고, 8443 은 아직 닫아 둔다.
3. 원본 인증서를 받아 복사한다(`deploy.md` 4절 원본 TLS).
4. `origin.secret` 을 켠다(`deploy.md` 3절 1·3·4번 — 루프백 확인).
5. TLS 설정을 넣고 `server.address` 줄을 지운 뒤 재시작한다. `ondolithj.shell-url` 도 이때 넣는다. 서버 안에서 `curl --resolve origin.example.com:8443:127.0.0.1` 로 `/api/health` 가 200, 헤더 없는 `/api/site` 가 403 인지 본다.
6. S3 버킷을 만들고 6절의 차례로 올린다.
7. us-east-1 에 ACM 인증서와 web ACL(Count, 10절)을 만든다.
8. 배포를 만든다: 원본 셋, origin group, 동작 넷, 응답 헤더 정책, WAF. 이때 8443 이 닫혀 있어도 안전하다 — 문서 요청은 연결 실패 → 503 → S3 의 SPA 로 가고, `/api/health` 가 실패하니 대기 화면이 뜬다(PD-14).
9. 버킷 정책에 배포 ARN 을 넣는다(6절).
10. IPv4 방화벽의 8443 을 연다.
11. `www.example.com` 을 배포 도메인(`<배포 ID>.cloudfront.net`)에 잇는다. 그 전에는 껍데기 가져오기가 실패해 WARN 이 분당 한 줄 찍히고 문서는 failover 로 나간다.
12. 확인한다.
    - `/` 의 `Content-Security-Policy` 헤더에 `script-src` 가 있다(정책 값이 아니라 Spring 이 낸 것). A-602 의 `shell.version` 이 보인다.
    - `https://origin.example.com:8443/api/site` 는 403, `curl -X OPTIONS https://www.example.com/about` 은 CloudFront 의 403 이다.
    - 로그인한 뒤 `/admin` 이 그려진다.
13. WAF 의 샘플 요청을 보고 Block 으로 바꾼다(10절). 웹훅 주소를 등록한다(`deploy.md` 11절).

## 9. Lightsail

| 방화벽 | 규칙 | 값 |
|---|---|---|
| IPv4 | SSH TCP 22 | **관리자 IP 로 좁힌다.** 기본은 모든 IP 다. 브라우저 SSH 를 쓰면 「Allow Lightsail browser SSH」를 켠다 |
| IPv4 | HTTP TCP 80 | **기본 규칙을 지운다.** certbot HTTP-01 을 쓰면 발급·갱신 때문에 모든 IP 로 남긴다 |
| IPv4 | Custom TCP 8443 | 모든 IP. 8절 10번에서 연다 |
| IPv6 | SSH 22·HTTP 80(기본 규칙) | 지운다. 관리자가 IPv6 으로 들어오면 22 만 그 주소로 |
| IPv6 | 8443 | 열지 않는다. CloudFront 는 IPv4 로 붙는다(1절) |

- 새 Ubuntu 인스턴스는 IPv4·IPv6 방화벽 둘 다에 22·80 이 모든 IP 로 열려 있다. 두 방화벽은 따로 설정하고, 들어오는 방향만 거른다(확인, `LS:understanding-firewall-and-port-mappings-in-amazon-lightsail.html`).
- 규칙의 출발지는 IP 또는 CIDR 다(확인, `LS:amazon-lightsail-editing-firewall-rules.html`). CloudFront 의 관리형 접두사 목록은 VPC 보안 그룹용이고(확인, `CF:LocationsOfEdgeServers.html`), Lightsail 방화벽이 받는다는 문장은 찾지 못했다(확인 안 함).
  - CloudFront 대역을 손으로 넣는 것은 겹치는 방어다. 대역이 바뀌므로 필수로 두지 않고, 방어의 중심은 `origin.secret` 이다. 규칙 수 상한은 확인 안 함이다.
- **고정 IP**: 기본 공인 IPv4 는 멈췄다 켜면 바뀌고, 고정 IP 는 그대로다. 붙어 있을 때만 무료다(확인, `LS:understanding-public-ip-and-private-ip-addresses-in-amazon-lightsail.html`·`set-up-and-configure-plesk-stack-on-lightsail.html`).
- **AAAA 를 두지 않는 까닭**: CloudFront 가 IPv4 로만 붙으니 필요 없고, 두면 IPv6 방화벽도 맞춰야 한다. certbot HTTP-01 검증이 IPv6 으로 오는지는 확인 안 함이다.
- **25번 포트**: AWS 는 모든 Lightsail 에서 나가는 25번을 막고, 해제는 요청할 수 있다(확인, `LS:amazon-lightsail-quick-start-guide-cpanel.html`). 앱은 587·465 로 보낸다(`deploy.md` 5절). 나가는 방향이라 방화벽 규칙이 필요 없다.

## 10. WAF — web ACL(사용자 확인 전)

- **us-east-1**(콘솔의 「Global (CloudFront)」)에서 만든다(확인, `WAF:how-aws-waf-works-resources.html`).
- CloudFront 의 본문 검사 한도는 기본 16 KB 다. 넘는 부분은 보지 않는다(확인, `WAF:web-acl-setting-body-inspection-limit.html`).

| 차례 | 규칙 | 동작 | 범위(scope-down) |
|---|---|---|---|
| 1 | 관리형 `AWSManagedRulesCommonRuleSet` | 처음에는 **그룹 전체 Count**, 샘플을 본 뒤 Block. **`SizeRestrictions_BODY` 는 늘 Count** | 경로가 `/api/webhooks/payment/` 로 시작하지 않고, `/assets/` 로 시작하지 않는다 |
| 2 | 레이트 규칙, 집계 키 IP, 창 300초 | Count 로 시작해 Block | `/assets/` 로 시작하지 않는다(웹훅은 뺀다 — 아래 3번) |
| 3 | 레이트 규칙(웹훅 전용), 집계 키 IP, 창 300초 | Count 로 시작 | 경로가 `/api/webhooks/payment/` 로 시작한다. 한도는 2번보다 크게(결제사 IP 가 적다) |

- **`SizeRestrictions_BODY`** 는 8 KB 넘는 본문을 막는다(확인, `WAF:aws-managed-rule-groups-baseline.html`). 사진·첨부 올리기와 긴 글 저장이 403 이 된다.
- **웹훅을 CRS(1번)에서 빼는 까닭**: 결제사 서버는 브라우저가 아니고, 같은 묶음에 `NoUserAgent_HEADER` 도 있다. 막히면 입금이 주문에 반영되지 않고 A-603 에도 흔적이 없다. 레이트 규칙은 `User-Agent` 를 보지 않으므로 웹훅 경로도 별도 레이트 규칙(3번)으로 센다 — 웹훅 처리기는 서명 검사 앞에 설정 질의 하나를 하고(`WebhookController.java:164`) 앱에는 IP 한도가 없어, 이 규칙이 없으면 횟수 한도가 어디에도 없는 DB 접근 경로가 된다.
- **`/assets/` 를 빼는 까닭**: 서버의 껍데기 가져오기(JDK `HttpClient`)가 같은 배포·WAF 를 지난다. 막히면 모든 문서가 503 → failover 라 메타만 조용히 사라진다. JDK 기본 `User-Agent` 가 관리형 규칙에 걸리는지는 확인 안 함이다. 자산은 S3 의 GET 이라 이 규칙들로 얻는 것이 적다.
- **Count 로 시작하는 까닭**: 글 본문은 HTML 이 든 JSON 이다. CRS 의 XSS·LFI 본문 규칙이 정상 저장을 막는지 확인 안 함이다.
- **레이트 값**: 최소 10, 창은 60·120·300·600초다(확인, `WAFAPI:API_RateBasedStatement.html`).
  - **하한(계산)**: 앱의 `public-read-ip` 는 분당 120, 5분에 600 이다. WAF 값이 이보다 커야 앱의 429 가 먼저 난다. 문서·글 보기·`/api/site` 는 앱 한도가 없어 이 수에 더해진다.
  - 값은 Count 로 정상 방문자의 최대치를 본 뒤 정한다. 사무실처럼 공인 IP 하나를 나눠 쓰는 곳은 함께 센다(`deploy.md` 6절).
- **개요 #9(동시 요청의 합·큰 JSON)는 WAF 로 다 채우지 못한다.** 동시 요청 수를 묶는 규칙을 WAF 문서에서 찾지 못했고(확인 안 함) 레이트만 있다. 큰 JSON 의 해석 비용을 줄일 규칙도 없다. 크기 조건은 있지만 `SizeRestrictions_BODY` 를 Count 로 두면 크기도 막지 않는다. 남는 방어는 앱의 1 MiB 상한·IP 한도와 Tomcat 스레드 200 이다.
- CloudFront 가 방문자의 느린 본문을 모아 원본에 넘기는지는 확인 안 함이다(4-B PB-2 그대로).

## 11. 로그

- **CloudFront 표준 로그**를 켤지는 사용자 몫이다. 켜면 아래를 지킨다.
  - **Cookie logging 을 끈다.** 배포 전체 설정이고, 켜면 쿠키를 넘기지 않는 동작의 쿠키까지 남긴다(확인, `CF:DownloadDistValuesGeneral.html`). 재설정 쿠키 `ondolithj_reset` 의 값은 토큰 원문이고, 세션 쿠키도 남는다.
  - CloudWatch 배달(v2)로 필드를 고르면 `cs(Cookie)`·`cs-uri-query`·`cs(Referer)` 를 뺀다(확인, `CF:standard-logging.html`). 토스가 `/checkout/success`·`/exchange/success` 로 돌려보낼 때 쿼리에 `paymentKey`·`orderId`·`amount` 를 싣기 때문이다(확인, `PaymentResult.tsx`). `/checkout/success?paymentKey=…` 문서가 뜰 때 나가는 `/assets/*` 요청의 `Referer` 에 쿼리 전체가 실리므로(같은 출처라 전체 주소가 간다) `cs(Referer)` 도 뺀다(`PaymentResult.tsx` 가 주소를 바꾸는 것은 마운트 뒤다). `paymentKey` 만으로 할 수 있는 일은 확인 안 함이다(토스 문서를 열지 않았다). 소셜 로그인 콜백 `/api/auth/social/<프로바이더>/callback` 의 쿼리에도 인가 코드와 `state` 가 실린다(한 번만 쓰인다).
  - 레거시 로그는 필드를 고를 수 없다. 로그 버킷의 읽기 권한을 좁힌다.
- **실시간 로그**는 쓰지 않는다. 쓰게 되면 `cs-headers`(방문자 요청 헤더) 필드를 고르지 않는다(확인, `CF:real-time-logs.html`).
- **WAF 로그와 샘플 요청**에는 방문자의 `cookie` 헤더 값이 실린다(확인, `WAF:data-protection-examples.html`). web ACL 의 데이터 보호로 `cookie`·`referer` 헤더(SINGLE_HEADER)와 쿼리 문자열(QUERY_STRING) 값을 치환한다 — 로그와 샘플 둘 다에 걸린다(WAF 로그의 `args` 필드와 `Referer` 에 `paymentKey` 가 실린다, `WAF:logging-fields.html`). 로깅의 RedactedFields 는 샘플에 영향이 없다(확인, `WAFAPI:API_LoggingConfiguration.html`).
- 메일의 재설정·인증 토큰은 URL 조각(`#…`)에 있다(확인, `MailLinks.link`·`PasswordReset`). 브라우저가 서버로 보내지 않으므로 로그·`Referer` 에 실리지 않는다.
- `X-Origin-Verify` 는 CloudFront 가 원본 요청에 붙이는 헤더다. 방문자 요청에는 없으므로 CloudFront·WAF 로그에 남지 않는다(추정). 단 RD-1 (가)의 Lambda@Edge 는 이 값을 이벤트로 받는다(7절). 서버 쪽 로그 금지 설정은 `deploy.md` 3절이다.

## 12. 확인 못 한 것

| 무엇 | 기대는 곳 |
|---|---|
| 실제 CloudFront·S3·WAF·Lightsail 전부(미실행, U4) | 이 문서 전체 |
| 같은 도메인으로 원본 항목 둘을 둘 수 있는지 | 1절 |
| failover 문서의 OPTIONS 캐시 주의가 GET·HEAD 만 허용한 동작에도 걸리는지 | 2절 — 문서 전체의 전제 |
| CloudFront 가 직접 내는 오류(메서드 403, 원본 둘 다 실패한 502·504)에 응답 헤더 정책이 붙는지 | 4절 |
| 정책 방식 동작에서도 `Set-Cookie` 를 지우는지 | 3절 — 기대지 않게 썼다 |
| TTL 0 인 사용자 정의 캐시 정책에서 압축을 켤 수 있는지 | R9 |
| 배포 설정이 엣지에 퍼지는 시간 | RD-17 의 403 틈 |
| CloudFront 가 느린 본문을 모아 넘기는지 | PB-2 |
| WAF 의 동시 요청 수 규칙, CRS 의 글 본문 오탐, JDK `User-Agent` 판정 | 10절 |
| Lightsail 방화벽이 접두사 목록을 받는지, 규칙 수 상한 | 9절 |
| certbot HTTP-01 검증이 IPv6 으로 오는지 | 9절 |
| SSE-KMS 버킷과 OAC | 6절 |
| `paymentKey` 의 민감도 | 11절 |
| `spring-html` 시한 값(1회·3초·10초)이 맞는지 | 1절 — 실측 없음 |
| 실제 failover 시간 | 7절 — 설정으로 셈한 값뿐 |

## 13. 사용자 확인 전

| # | 무엇 | 이 문서의 값 | 대안 |
|---|---|---|---|
| U7 (나) | 문서를 모두 Spring 이 받는다(4-D1 전제) | 2·3절 | (가) 공개 경로만 Spring |
| RD-1 | 장애 때 깊은 주소 | (나) 함수 없음 | (가) Lambda@Edge + NFR-102 개정(4-D 스펙 추천) |
| RD-4 | 정책의 CSP | `frame-ancestors 'none'` 하나 | 기본 동작에만 빌드 CSP 전체 |
| RD-17 (나) | 403 을 failover 하지 않는다 | 2·7절 | (가) 403 도 failover |
| RB-9 | API 응답 시한 | 60초 | 경로마다 시한 줄이기 |
| R9 | 압축 | 문서·API 압축 없음 | Tomcat 압축, 사용자 정의 캐시 정책 |
| — | `spring-html` 시한 | 연결 1회·3초, 응답 10초 | 기본값(3회 × 10초, 30초) |
| — | WAF 규칙·레이트 값·Block 으로 바꿀 때 | 10절 | 관리형 규칙 더하기 |
| #9 | 동시 요청·큰 JSON 을 앞단에 | WAF 로 다 채우지 못한다 | 앱 쪽 상한(4-B 범위 밖) |
| U6 (나) | 원본 TLS | Tomcat 8443 | (가) HTTP, (다) LB |
| — | 판별 경로 이름 | `assets/shell/`(4-G 빌드가 이 경로로 낸다) | 다른 이름(`vite.config.ts` 와 `ondolithj.shell-url` 을 함께 바꾼다) |
| — | 표준 로그 | 켜면 쿠키·쿼리 필드를 뺀다 | 끈다 |
| — | 원본 IPv6 | AAAA 없음, IPv6 의 8443 닫음 | dual-stack |
