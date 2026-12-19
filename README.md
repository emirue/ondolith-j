# ondolith-j

[ondolith](https://github.com/emirue/ondolith)(Go) 의 기능을 백엔드 Spring Boot(API) 와 프런트 React(SPA) 로 다시 만드는 **공개 코어**다. ondolith 와는 분리된 저장소다.

| 구분 | 스택 | 배포 |
|---|---|---|
| 백엔드 | Spring Boot, Java, Maven, PostgreSQL | Lightsail |
| 프런트 | React, TanStack Query, React Hook Form + Zod, Tailwind CSS, shadcn/ui | S3 + CloudFront |

판은 모두 최신 안정판을 쓰고, 고를 때마다 확인한다.

## 상태

기능(설치·계정·게시판·페이지·검색·쇼핑몰·결제·소셜 로그인·관리자 화면·사이트 확장)은 구현돼 있고, 백엔드·프런트·브라우저 시험을 통과한다. 만든 릴리즈는 아직 없어 소스에서 빌드한다. 바뀐 것은 [`CHANGELOG.md`](CHANGELOG.md), 결정은 [`docs/decisions.md`](docs/decisions.md), 스펙은 [`docs/superpowers/specs/`](docs/superpowers/specs/), 계획은 [`docs/superpowers/plans/`](docs/superpowers/plans/).

## 처음 설치하기

1. **DB 와 서버 준비** — PostgreSQL 에 계정(superuser 아님)과 빈 DB 를 만들고 서버에 Java 를 둔다. 명령은 [`docs/deploy.md`](docs/deploy.md) 1절.
2. **jar 만들기** — `cd src/back && ./mvnw -q -B -DskipTests package` 로 `target/` 에 실행 jar 가 생긴다. 프런트는 `cd src/front && npm ci && npm run build` 의 `dist/`.
3. **띄우기** — 설정 파일(`ondolith-j.properties`)이 없으면 **설치 모드**로 뜬다. systemd 로 띄우는 법은 `docs/deploy.md` 2절.
4. **설치 화면** — 프런트 주소로 들어가 DB·사이트·관리자 계정을 적고 「설치」를 누른다. 몇 초 뒤 홈이 나온다. 서버 안에서 curl 로 하는 방법도 `docs/deploy.md` 2절에 있다.
5. **관리자 화면** — 홈의 「로그인」으로 방금 만든 관리자 계정에 들어가면 머리글에 「관리자」 링크가 생긴다(주소는 `/admin`). 사이트 이름·메일·백업 같은 설정은 거기서 한다.

## 개발

도구 판은 [mise](https://mise.jdx.dev) 로 고정한다(Java 25, Node 26.13.0, 릴리즈용 OSV-Scanner 2.7.1). Docker 가 있어야 시험이 돈다.

```bash
mise install --locked java node
mise run test     # 셸 + 백엔드(Testcontainers) + 프런트 시험
mise run e2e      # 실제 jar 로 설치 → 대기 → 홈 브라우저 흐름
mise run db       # 개발용 PostgreSQL(127.0.0.1:5432, 가짜 계정 dev/dev)
```

로컬 실행: `src/back` 에서 `./mvnw spring-boot:run`(설정 파일이 없으면 설치 모드), `src/front` 에서 `npm run dev` 를 띄우고 Vite 주소로 들어간다.

릴리즈 묶음(jar·프런트 zip·`SHA256SUMS`)은 `main` 에서 `scripts/release.sh <판>` 으로 만든다. 취약점 검사(OSV-Scanner)를 통과해야 만들어진다. 자세한 것은 [`docs/deploy.md`](docs/deploy.md) 12절.

## 설치할 때 주의

**설치가 끝날 때까지 방화벽으로 서버 포트를 막아 두고 설치한다.** 설치 전에는 포트에 닿는 누구나 설치 API 를 부를 수 있다(설치가 끝나면 설치 API 는 닫힌다). 설정 파일(`ondolith-j.properties`)은 권한 0600 으로 만들어지고 DB 비밀번호와 봉인 키가 들어 있으니 백업 때도 그대로 지킨다.

## 문서

- [`docs/request-core.md`](docs/request-core.md): 요청서(범위·결정 항목·보안 요구)
- [`docs/measure-lightsail.md`](docs/measure-lightsail.md): Spring Boot + PostgreSQL 을 Lightsail 512MB/1GB 에 올릴 수 있는지 잰 메모리 실측 결과
