# 배포·운영 안내 — Lightsail 한 대 + CloudFront

서버 한 대(Lightsail)에 jar 와 PostgreSQL 을 올리고, CloudFront 하나가 서버(문서·`/api/*`)와 S3(자산·결제 문서, 서버 장애 때의 SPA)를 함께 낸다(같은 출처). 콘솔 값은 `docs/aws-config.md` 에 있다. 주소·이름·값은 모두 예시다(`example.com`, `<...>`).

**확인 범위(2026-12-15)**
- 로컬에서 돌려 확인했다(맥 Docker 의 `postgres:18-alpine`, 루프백, 이 저장소의 jar):
  - 설정 파일로 기동, curl 설치(superuser 가 아닌 DB 주인 계정, 마이그레이션 32개 적용)
  - 백업 3종, jar 교체 업그레이드(V31 → V32. 설정 파일·업로드의 sha256 이 같고 테마가 그대로)
  - `origin.secret` 켜기와 잘못된 값의 종료, `config/application.properties` 로 포트·한도·로그 수준 바꾸기
  - Tomcat PEM TLS 와 인증서 다시 읽기, `pg_restore` 로 새 DB 에 복원하고 옛 jar 로 기동
  - 기동 로그의 비밀 검사, Linux JRE 25(`eclipse-temurin:25-jre`)의 기본 시간대와 바꾸는 법, SIGTERM 종료 코드 143
- **미실행**: 실제 Lightsail·CloudFront·S3·WAF, systemd 유닛, `timedatectl`, certbot, aws CLI, 실제 SMTP 업체, 토스 웹훅. 이 부분은 공식 문서(Spring Boot·systemd·AWS·PostgreSQL)로 확인한 내용이거나 추천안이다.
- 「확인 안 함」은 문서로도 확인하지 못한 것이다. 「사용자 확인 전」은 아직 정하지 않은 선택의 추천안이다(번호는 `docs/superpowers/specs/2026-12-15-phase4-deploy-overview.md` 의 U·R).

## 1. 서버 준비

- 플랜은 **1GB 를 추천한다**(D-4 보류, U5 — 사용자 확인 전). 512MB 로 올린다면 **swap 1GB 가 필수다**(2026-11-25 사용자 결정, `docs/measure-lightsail.md`).
- 배포판은 Ubuntu LTS, 설치할 것은 JRE 25 와 PostgreSQL 18 이다. 둘의 설치 명령은 확인 안 함이다(원문 ondolith 는 PostgreSQL 18 을 PGDG 저장소에서 받았다).
- **시간대를 먼저 맞춘다.** 서울 리전도 기본은 `Etc/UTC` 다(원문 ondolith 의 Lightsail 실측). 관리자 기간 조회와 주문번호의 날짜는 JVM 기본 시간대를 따른다.
  ```bash
  sudo timedatectl set-timezone Asia/Seoul
  ```
  - JRE 25 는 `/etc/localtime` 을 따른다(로컬 컨테이너에서 확인: 기본 `Etc/UTC`, 바꾸면 `Asia/Seoul +09:00`).
  - 환경 변수 `TZ=Asia/Seoul` 이나 `-Duser.timezone=Asia/Seoul` 도 같은 결과였다. 바꾼 뒤에는 앱을 다시 시작한다.
- 계정·폴더·DB 를 만든다. DB 계정은 superuser 가 아니라 DB 의 주인이면 된다(로컬에서 확인).
  ```bash
  sudo useradd --system --home-dir /opt/ondolith-j --shell /usr/sbin/nologin ondolithj
  sudo install -d -o ondolithj -g ondolithj -m 700 /opt/ondolith-j /opt/ondolith-j/config
  sudo install -o ondolithj -g ondolithj -m 644 ondolith-j-<판>.jar /opt/ondolith-j/ondolith-j.jar
  sudo -u postgres createuser --pwprompt ondolithj
  sudo -u postgres createdb -O ondolithj ondolithj
  ```
- 릴리즈 묶음은 `scripts/release.sh` 가 만든다(12절). 내려받을 Release 는 아직 없으니(U2) 그동안은 소스에서 만든다. **jar 와 프런트에 같은 `<판>` 을 넣는다**(4-G). jar 는 자기 판의 껍데기를 가져온다(4절).
  - jar: `src/back` 에서 `./mvnw -B -DskipTests -Drevision=<판> package` 를 돌리면 `target/ondolith-j-<판>.jar` 가 나온다. `--version` 이 `ondolith-j <판>` 이다. 시험은 Docker 가 있어야 돈다.
  - 프런트: `src/front` 에서 `npm ci && ONDOLITHJ_VERSION=<판> npm run build` 를 돌리면 `dist/`(`index.html`·`pay.html`·`assets/`)가 나온다. 판별 경로의 껍데기 `assets/shell/<판>/index.html` 도 그 안에 있다. 소스맵은 내지 않는다(U9 (가)).
  - 판 글자는 영문·숫자·`.+-` 1~64자이고 `.`·`..` 은 안 된다(4-D 스펙 PD-7). 어기면 프런트 빌드가 실패한다.
  - 판을 빼면 둘 다 `0.0.1-SNAPSHOT` 이다. 이 판으로 만든 묶음은 운영 S3 에 올리지 않는다. 판 경로는 1년 불변 캐시라, 같은 판을 다시 올리면 CloudFront 가 옛것을 낸다(`docs/aws-config.md` 6절).
  - 같은 일을 검사와 함께 하는 것이 12절의 `scripts/release.sh` 다. `SNAPSHOT`·`dev` 판은 거기서 막힌다.

## 2. systemd 와 설치

앱은 작업 폴더의 `ondolith-j.properties` 를 읽는다(`--config=<경로>` 로 바꿀 수 있다). 파일이 없으면 **설치 모드**로, 있으면 운영 모드로 뜬다. 파일이 잘못됐으면 종료 코드 1 로 끝난다.

지원하는 실행 형태는 Boot 실행 jar 하나(`java -jar`)다. 사이트 확장 jar 도 같다. 풀어 놓은 클래스 폴더나 `java -cp` 로 띄우는 형태는 지원하지 않는다.

작업 폴더의 `config/application.properties` 는 Spring Boot 가 jar 안의 설정보다 나중에 읽는다(Boot 문서·로컬 확인). 주소·포트·TLS·한도·로그 수준은 이 파일에 둔다. 비밀 값은 여기가 아니라 `ondolith-j.properties` 에 둔다. 설치하는 동안은 루프백에만 연다.

```properties
# /opt/ondolith-j/config/application.properties
server.address=127.0.0.1
server.port=8080
```

(Docker 컨테이너 안에서 띄울 때는 `server.address` 줄을 빼고 컨테이너 포트를 `127.0.0.1:8080:8080` 처럼 호스트 루프백에만 연다. 컨테이너 안의 루프백은 호스트에서 닿지 않는다.)

```ini
# /etc/systemd/system/ondolith-j.service
[Unit]
Description=ondolith-j
After=network.target postgresql.service

[Service]
User=ondolithj
Group=ondolithj
WorkingDirectory=/opt/ondolith-j
# java 경로는 `command -v java` 로 확인해 적는다
ExecStart=/usr/bin/java -jar /opt/ondolith-j/ondolith-j.jar
# SIGTERM 으로 멈추면 JVM 이 143 으로 끝난다(로컬 확인). 실패로 세지 않게 한다
SuccessExitStatus=143
Restart=on-failure
RestartSec=5s
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
ReadWritePaths=/opt/ondolith-j

[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now ondolith-j
```

- `ProtectSystem=strict` 를 켜면 `/dev`·`/proc`·`/sys` 를 뺀 파일 시스템이 모두 읽기 전용이 된다. 쓸 수 있는 곳은 `ReadWritePaths` 뿐이다. `PrivateTmp=true` 와 함께 쓰면 `/tmp` 는 쓸 수 있다(systemd 문서). 설정 파일 쓰기(설치)·업로드·관리자 백업 묶음(A-604, `backup.dir`)이 모두 `/opt/ondolith-j` 안에서 일어난다. `upload.dir`·`backup.dir` 을 그 밖으로 옮기면 `ReadWritePaths` 에 그 폴더를 더한다.
- 비밀 값(DB 비밀번호·`origin.secret`)을 `ExecStart` 인자로 주지 않는다. `ps` 에 보인다.
- JVM 힙·스택 옵션은 두지 않는다(U5 — 사용자 확인 전).
  - 측정은 1GB(S5)와 512MB+swap(S6)을 JVM 기본값으로 통과했다. 512MB 는 `-Xss512k -XX:TieredStopAtLevel=1`(S7)로도 통과했다.
  - 다만 측정은 컨테이너 메모리 상한 아래에서 했다. JRE 25 의 기본 최대 힙은 JVM 이 보는 메모리의 25% 다(`MaxRAMPercentage` 기본값, 확인). 실제 서버에서 같은 결과가 나오는지는 미실행이다.

**설치 — 서버 안에서 curl 로 한다(추천안, 사용자 확인 전).**
- 설치 화면은 프런트에 있다. 그런데 프런트를 CloudFront 로 먼저 열면 설치 API 도 밖에서 닿는다(README 「설치할 때 주의」).
- 그래서 설치가 끝날 때까지 Lightsail 방화벽은 SSH(22)만 열고, SSH 로 들어가 루프백으로 설치한다. 아래 순서는 로컬에서 그대로 돌려 202 를 받았다.

```bash
umask 077   # 아래 두 임시 파일에는 비밀번호와 CSRF 토큰이 든다
cat > /tmp/install.json <<'EOF'
{"db_host":"127.0.0.1","db_port":5432,"db_user":"ondolithj","db_password":"<DB 비밀번호>","db_name":"ondolithj","db_sslmode":"disable",
 "site_name":"<사이트 이름>","site_type":"shop","site_url":"https://www.example.com",
 "admin_email":"<관리자 메일>","admin_password":"<10자 이상>","admin_password_confirm":"<같은 값>"}
EOF
curl -s -c /tmp/cj http://127.0.0.1:8080/api/health          # {"state":"install",...} 와 XSRF-TOKEN 쿠키
T=$(awk '$6=="XSRF-TOKEN"{print $7}' /tmp/cj)
curl -s -b /tmp/cj -H "X-XSRF-TOKEN: $T" -H 'Content-Type: application/json' \
  --data @/tmp/install.json -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8080/api/install   # 202
sleep 5; curl -s http://127.0.0.1:8080/api/health             # {"state":"running",...}
rm -f /tmp/install.json /tmp/cj
```

- `site_type` 은 `cms` 또는 `shop`, `db_sslmode` 는 `disable`·`require`·`verify-ca`·`verify-full` 이다. 같은 서버의 DB 라 루프백이면 `disable` 이다.
- **`site_url` 은 방문자가 쓰는 https 주소로 준다.** 그러면 쿠키가 `Secure` 가 되고(`cookies.secure=true`), 메일 링크가 이 주소로 만들어진다.
- 설치가 끝나면 설치 API 는 닫힌다(404). **관리자 화면은 `<site_url>/admin`** 이다. 만든 관리자 계정으로 로그인하면 공개 화면 머리글에도 「관리자」 링크가 보인다. 설치는 `ondolith-j.properties` 를 0600 으로 만든다. 키는 아래와 같다.

| 키 | 뜻 |
|---|---|
| `db.url`·`db.user`·`db.password` | DB 접속. `db.url` 은 `jdbc:postgresql://` 로 시작한다 |
| `site.url` | 공개 주소(http·https 절대 주소) |
| `cookies.secure` | `site.url` 이 https 면 `true` |
| `seal.key` | 봉인 키(base64 32바이트). SMTP 비밀번호와 PG 키를 이것으로 봉인한다 |
| `upload.dir` | 업로드 폴더. 설치는 설정 파일 옆의 `uploads` 를 절대 경로로 적는다. 상대 경로를 쓰면 설정 파일 폴더가 기준이다 |
| `backup.dir` | 관리자 백업(A-604)이 묶음을 만드는 폴더. 설치는 설정 파일 옆의 `backups` 를 절대 경로로 적는다 |
| `installed.at` | 설치 시각(UTC) |
| `origin.secret` | 원본 확인 값. 설치는 쓰지 않는다 — 3절에서 직접 더한다 |

- 파일은 Java properties 꼴이라 `:`·`=` 앞에 `\` 가 붙어 저장된다. 손으로 고칠 때는 `\` 없이 써도 읽힌다.
- 이 파일은 앱이 다시 쓰지 않는다(설치 때 한 번). 고친 값은 `sudo systemctl restart ondolith-j` 뒤에 반영된다. 관리자 화면의 사이트 유형 전환이 하는 재시작은 이 파일을 다시 읽지 않는다.

## 3. 원본 확인 켜기 — `origin.secret` (필수)

이 값이 없으면 앱은 기동 때 `origin.secret 이 없어 원본 확인이 꺼져 있습니다` 를 WARN 으로 찍고, 두 가지가 생긴다.
- CloudFront 를 거치지 않은 요청도 받는다.
- 방문자 IP 를 알 수 없다. CloudFront 뒤에서는 엣지 IP 가 키가 되어, 같은 엣지를 지나는 방문자가 IP 한도를 함께 쓴다(로그인·관리자·재설정·가입·담기·비회원 주문·조회·공개 읽기·글 작성·올리기·사이트 확장의 앱 API). 예를 들어 누군가 분당 10번 로그인에 실패하면, 관리자를 포함한 모든 사람의 로그인이 1분 동안 막힌다.

**4번 확인이 끝나기 전에는 `server.address=127.0.0.1` 을 지우지 않고, 방화벽의 원본 포트도 열지 않는다.**

**켜는 차례** — 이 순서를 지킨다. 1~3 사이에는 사이트가 잠기지 않는다. 앱은 재시작 전까지 헤더를 보지 않는다.
1. 값을 만든다: `openssl rand -base64 32`(44자). 허용 문자는 `A-Z a-z 0-9 + / = _ -` 이고 32자 이상이어야 한다.
2. CloudFront 의 서버 원본 항목 **둘**(`spring-api`·`spring-html`, `docs/aws-config.md` 1절)에 사용자 정의 헤더 `X-Origin-Verify: <값>` 을 더한다. 배포를 아직 만들지 않았다면 만들 때 함께 넣는다.
3. `ondolith-j.properties` 끝에 `origin.secret=<값>` 한 줄을 더한다(`sudo -u ondolithj` 로 연다. 권한 0600 은 그대로 둔다).
4. `sudo systemctl restart ondolith-j` 를 한 뒤 확인한다. 아래는 로컬에서 확인한 결과다.
   - WARN 줄이 없다.
   - 헤더 없는 `GET /api/health` 는 200 이다. 이 경로 하나만 예외다.
   - 헤더 없는 `/api/site` 는 403 「CloudFront 를 거친 요청만 받습니다」다.
   - 헤더는 맞는데 `X-Forwarded-For` 가 없으면 400 이다.

- 값이 규칙에 맞지 않으면 앱은 뜨지 않는다(종료 코드 1). stderr 에 `설정 파일이 잘못됐습니다: <경로>: origin.secret: …` 가 찍히고, 값 자체는 찍히지 않는다(로컬 확인).
- 값을 바꿀 때는 2 → 3 → 4 를 다시 한다(`docs/aws-config.md` 7절). 값이 하나뿐이라 2와 4 사이에는 403 이 난다. 문서 요청도 서버가 받으므로 사이트 전체가 JSON 403 이다(4-D RD-17). 끌 때는 그 줄을 지우고 재시작한다.
- 값이 새는 곳은 설정 파일과 그 백업, AWS 콘솔, 원본 구간이 평문일 때의 네트워크다.
- 방문자 IP 는 `X-Forwarded-For` 의 **마지막** 값이다(CloudFront 가 덧붙인 값). IPv6 은 /64 로 묶어 센다.
  - CloudFront 와 서버 사이에 로드밸런서를 두면 이 판정이 틀린다. 그 구성은 코드를 고쳐야 한다(끝에서 둘째 값).
- `config/application.properties` 에 다음 설정을 넣지 않는다.
  - `server.tomcat.remoteip.remote-ip-header`·`server.tomcat.remoteip.protocol-header`: 넣으면 Tomcat 의 원격 IP 처리가 켜져 IP 를 위조할 수 있게 된다.
  - `server.forward-headers-strategy`: jar 의 값 `none` 을 그대로 둔다.
  - 요청 헤더를 찍는 설정: `spring.mvc.log-request-details`, `org.apache.coyote` DEBUG, 접근 로그의 `%{X-Origin-Verify}i`.

## 4. CloudFront·S3·방화벽

CloudFront·S3·WAF·Lightsail 방화벽·로그의 콘솔 값과 켜는 차례는 **`docs/aws-config.md`** 에 있다(4-F). 모두 **미실행**이다. 이 절에는 서버 안의 설정만 둔다.

- 문서 요청(`/`·`/board/…`·`/admin/…`)은 서버가 받고, 서버가 5xx 를 내거나 닿지 않으면 CloudFront 가 S3 의 SPA 를 낸다(U7 (나) — 사용자 확인 전). `/api/*` 는 서버, `/assets/*`·`/pay.html` 은 S3 다.

**껍데기 주소** — `config/application.properties` 에 한 줄을 둔다. 비밀이 아니다(CloudFront 공개 주소).
```properties
ondolithj.shell-url=https://www.example.com/assets/shell/
```
- 앱은 `<이 주소><jar 판>/index.html` 을 가져와 문서의 제목·메타를 채운다. 그 파일은 프런트 빌드가 `dist/assets/shell/<판>/index.html` 로 만들고(1절), 업그레이드 때 S3 에 올린다(`docs/aws-config.md` 6절).
- https 이고 경로가 `/assets/` 로 시작해 `/` 로 끝나야 한다. 어기면 앱이 뜨지 않는다.
- 비우면 `ondolithj.shell-url 이 없어 공개 HTML 껍데기가 꺼져 있습니다` WARN 이 찍히고, 문서 요청은 모두 503 이라 CloudFront 가 S3 의 SPA(메타 없음)를 낸다.

**원본 TLS(U6 — 추천 (나), 사용자 확인 전)**
- Tomcat 이 직접 TLS 를 한다. 아래 설정은 로컬에서 자체 서명 인증서로 확인했다.
  - https 요청은 200, 같은 포트의 평문 요청은 400 이었다.
  - 인증서 파일을 바꾸자 약 13초 뒤 새 인증서로 응답했다.
- 이때 `server.address` 줄은 지운다(3절 4번을 확인한 뒤). 모든 인터페이스에서 듣는다.
  ```properties
  server.port=8443
  server.ssl.bundle=origin
  spring.ssl.bundle.pem.origin.keystore.certificate=file:/opt/ondolith-j/tls/fullchain.pem
  spring.ssl.bundle.pem.origin.keystore.private-key=file:/opt/ondolith-j/tls/privkey.pem
  spring.ssl.bundle.pem.origin.reload-on-update=true
  ```
- CloudFront 쪽 조건(AWS 문서):
  - 원본 인증서는 공인 CA 가 서명해야 한다. 자체 서명이면 502 다.
  - 인증서가 원본 도메인과 맞아야 하고, 전체 체인이 필요하다. HTTPS 포트는 443 또는 1024–65535 를 쓸 수 있다.
  - 앱 계정은 1024 아래 포트를 열 수 없으므로 8443 을 쓴다.
- 앱 계정은 `/etc/letsencrypt` 의 키를 읽지 못한다(`live`·`archive` 는 root 만 — certbot 문서). 그래서 발급·갱신 때마다 복사한다(certbot 은 **미실행**).
  ```bash
  sudo install -d -o ondolithj -g ondolithj -m 700 /opt/ondolith-j/tls
  sudo tee /etc/letsencrypt/renewal-hooks/deploy/ondolith-j.sh >/dev/null <<'EOF'
  #!/bin/sh
  set -e
  for f in fullchain.pem privkey.pem; do
    install -o ondolithj -g ondolithj -m 600 "$RENEWED_LINEAGE/$f" "/opt/ondolith-j/tls/$f"
  done
  EOF
  sudo chmod 755 /etc/letsencrypt/renewal-hooks/deploy/ondolith-j.sh
  # 처음 발급한 뒤에는 한 번 직접 돌린다
  sudo RENEWED_LINEAGE=/etc/letsencrypt/live/origin.example.com /etc/letsencrypt/renewal-hooks/deploy/ondolith-j.sh
  ```
- 인증서는 DNS-01 로 받거나, HTTP-01 이면 발급·갱신을 위해 80 포트를 열어 둔다(certbot 문서). 갱신에 실패하면 만료 뒤 CloudFront 가 502 를 낸다.
- TLS 로 받은 요청의 응답에는 앱이 `Strict-Transport-Security: max-age=31536000 ; includeSubDomains` 를 붙인다(Spring Security 기본, 로컬 확인).
  - `includeSubDomains` 라서 방문자 도메인의 모든 하위 도메인이 https 여야 한다.
- (가)처럼 원본을 HTTP 로 두면 CloudFront 와 서버 사이에서 세션 쿠키·`X-Origin-Verify` 가 평문으로 다닌다.

**앱의 한도와 앞단**
- 앱의 한도는 요청 하나 단위다: 본문 1 MiB, IP 별 횟수. 레이트 규칙과 웹훅 경로 예외는 WAF 에 둔다(`docs/aws-config.md` 10절).
  - 동시 요청의 합과 1 MiB 안의 큰 JSON 을 해석하는 비용은 WAF 로도 다 묶지 못한다(같은 절 — 사용자 확인 전).
- 앱은 거절한 요청의 남은 본문을 읽지 않는다(`server.tomcat.max-swallow-size=0`, RB-10).
  - 그래서 본문을 보내는 도중에 거절된 손님은 문구 대신 연결 끊김을 볼 수 있다. 해당 상태는 413·429·503·401·403 이고, 첨부 422·409·404 와 사진 415 도 그럴 수 있다(추정).
  - 상품 사진 화면은 올리기 전에 크기를 보지 않는다. 그래서 10 MiB 를 넘는 사진은 「너무 큼」 대신 일반 실패로 보일 수 있다.
  - 실측은 macOS 에서만 했다. Linux·실제 브라우저에서 얼마나 자주 끊기는지는 확인 안 함이다.

**두지 않는 것(R8)**: 메트릭 엔드포인트와 Docker 이미지.

## 5. 메일

- 메일 설정은 관리자 A-205 에 있다(DB). SMTP 비밀번호는 `seal.key` 로 봉인된다.
- Lightsail 은 모든 인스턴스에서 나가는 25번 포트를 막는다(해제 요청은 가능, AWS 문서). 587(`STARTTLS`, 기본) 또는 465(TLS)를 쓴다.
  - 나가는 방향이라 방화벽 규칙은 필요 없다.
- 발신 도메인에 SPF·DKIM·DMARC 를 메일 업체 안내대로 건다.
- `site.url` 은 https 공개 주소여야 한다. 재설정·인증 메일의 링크가 이 값으로 만들어진다. A-205 에 보인다. 틀렸으면 설정 파일을 고치고 재시작한다.
- 설치 직후 기본값은 「이메일 인증 필수」 켜짐, 가입 방식 「메일 링크로 비밀번호 정하기」다(로컬 복원 시험의 `/api/site` 로 확인).
  - 메일을 설정하기 전에는 가입이 닫힌다. 비밀번호 찾기는 안내만 하고, 강제 재설정·관리자 계정 생성은 409 다.
  - 메일을 설정하면 바로 가입이 열린다. 가입이 필요 없는 사이트는 A-201 「회원가입 받지 않음」으로 닫는다.
- 「이메일 인증 필수」를 끈 동안 가입한 계정은 관리자 상세에 「이메일을 확인하지 않은 계정」으로 보인다. 역할을 주기 전에 본인인지 따로 확인한다.
  - 인증 필수를 다시 켜면 그 계정들은 로그아웃된다. 확인 메일(로그인을 시도하면 보낸다)이나 비밀번호 찾기를 거쳐야 다시 로그인한다.
  - 끄는 저장은 비밀번호를 다시 묻는다. 켜는 사람 본인이 확인 전이면 켤 수 없다.
- 메일 큐는 메모리에 있다. **재시작하면 보내지 못한 메일이 사라진다.**

## 6. 한도 바꾸기

IP 로 세는 한도의 기본값이다(`ondolithj.rate-limit.*`). 사무실처럼 여러 사람이 공인 IP 하나로 나가면 그 IP 가 함께 센다. 그런 곳은 `config/application.properties` 에서 올리고 재시작한다. 로컬에서 `public-read-ip=3` 으로 확인했다: 한 IP 는 네 번째에 429, 다른 IP 는 200.

| 키 | 기본 | 센다 |
|---|---|---|
| `login-ip` | 분당 10 | 로그인·인증 확인 |
| `admin-ip` | 분당 60 | `/api/admin/**` 전체(상품 썸네일 GET 제외) |
| `public-read-ip` | 분당 120 | 검색·글 목록·상품 목록 |
| `post-ip` | 분당 10 | 글 작성 |
| `upload-ip-per-hour` | 시간당 300 | 사진·첨부 올리기 |
| `reset-ip-per-hour`·`signup-ip-per-hour` | 시간당 3·5 | 비밀번호 찾기·가입 |
| `cart-guest-ip`·`cart-anon-ip` | 분당 10·60 | 새 세션 첫 담기·익명 담기 |
| `order-guest-ip`·`guest-lookup-ip` | 분당 10·5 | 비회원 주문·비회원 주문 조회 |

- **`admin-ip`(RI-4)**: 창고에서 QR 스캔·재고 작업을 여러 사람이 같은 IP 로 하면 관리자 화면 전체가 분당 60 을 나눠 쓴다. 예: `ondolithj.rate-limit.admin-ip=300`.
- **`public-read-ip`(RB-4)**: 사무실 안의 손님·직원이 목록을 함께 본다면 올린다.
- 계정 단위 한도(`login-account` 등)도 같은 꼴로 바꿀 수 있다. 전체 목록은 `RateLimitProperties.java` 에 있다.
- 한 제한기의 키(대개 1만 개)가 가득 차면 `시간 창 키가 상한에 닿았습니다…` WARN 이 찍히고, 새 키는 창이 끝날 때까지 막힌다.
  - `upload-ip-per-hour` 만은 가득 차면 새 키를 세지 않고 통과시킨다. 이때는 WARN 이 없다.

## 7. 백업

업그레이드 전마다, 그리고 정기적으로 아래를 함께 뜬다.
- DB 만 뜨면 첨부 없는 글이 되살아난다.
- 설정 파일이 없으면 봉인된 SMTP 비밀번호·PG 키를 풀 수 없다. 테마는 DB 에 있다.

통째로 붙여 넣는다. 하나라도 실패하면 거기서 멈추고, 마지막 「백업 끝」 줄이 없으면 그 백업은 쓰지 않는다. 파일 이름의 시각(`<시각>`)이 복원 때의 짝이다.

```bash
(set -eo pipefail
T=$(date +%F-%H%M%S)
sudo install -d -m 700 /backup
sudo -u ondolithj mkdir -p /opt/ondolith-j/uploads
sudo -u postgres pg_dump -Fc ondolithj | sudo tee /backup/ondolithj-$T.dump >/dev/null
sudo pg_restore -l /backup/ondolithj-$T.dump >/dev/null
sudo cp -p /opt/ondolith-j/ondolith-j.properties /backup/ondolith-j-$T.properties
sudo cp -p /opt/ondolith-j/config/application.properties /backup/application-$T.properties
sudo cp -p /opt/ondolith-j/ondolith-j.jar /backup/ondolith-j-$T.jar
sudo tar czf /backup/uploads-$T.tgz -C /opt/ondolith-j uploads
echo "백업 끝: $T")
```

- `sudo` 가 필요한 까닭: 설정 파일은 `ondolithj` 의 0600 이고, `pg_dump` 는 `postgres` 계정의 peer 인증으로 들어간다(원문 ondolith 의 Lightsail 실측).
  - 로컬은 `docker exec <db> pg_dump -U <계정> -Fc` 로 같은 꼴을 떴다.
- `/backup` 은 같은 디스크다. 뜬 파일은 서버 밖으로도 옮긴다.
- `/backup` 은 0700 이다. 덤프에는 비밀번호 해시가, 업로드 묶음에는 비공개 첨부가 있다.
- `pg_dump` 는 앱이 도는 중에 떠도 일관된 스냅숏이고 읽기·쓰기를 막지 않는다(PostgreSQL 문서). 다만 그 뒤의 주문은 담기지 않으므로 **업그레이드 전 백업은 앱을 멈추고 뜬다**(8절).
- 서버 밖으로 옮길 때 **덤프와 설정 파일을 같은 곳에 두지 않는다.** 둘이 함께 새면 봉인한 비밀이 풀린다.
- **파일 저장소가 S3 면**(관리자 화면 「파일 저장소」, A-210) 버킷에 둔 사진·첨부는 위 tar 와 A-604 묶음에 들어가지 않는다 — 업로드 폴더에 남은 파일(바꾸기 전에 올린 것)만 담긴다. 버킷의 버전 관리를 켜 둔다(`aws-config.md` 6절 「업로드 버킷」). 복원은 DB 덤프와 설정 파일(봉인한 버킷 키가 열린다)이면 같은 버킷의 같은 키로 다시 보인다.
- 정기 백업은 Lightsail 자동 스냅숏을 켠다(AWS 문서, 미실행).
  - 매일 뜨고 최근 7개만 남는다.
  - **인스턴스를 지우면 자동 스냅숏도 지워진다.** 남길 것은 수동 스냅숏으로 복사한다.
- **관리자 화면 「백업」(A-604)으로도 받는다.** 「관리자」 역할(superuser)만 쓰고, 만들기·내려받기 때 재인증 창(15분)이 지났으면 비밀번호를 다시 묻는다.
  - 묶음은 zip 하나다: `db.dump`(`pg_dump -Fc`, 로그인 세션 두 표와 앱 문자 로그인 인증번호 표의 데이터는 뺀다) + `uploads/`. **설정 파일·jar 는 넣지 않는다** — 위 명령으로 설정 파일을 따로 뜬다. 설정 파일 없이는 복원해도 봉인 값이 열리지 않는다.
  - 암호화하지 않는다. 덤프에 비밀번호 해시·봉인된 비밀이 있으니 위 `/backup` 과 같게 다룬다.
  - 앱이 `pg_dump` 를 자식 프로세스로 부른다(만들 때만 돈다). 서버에 DB 와 같은 판 이상의 클라이언트가 있어야 한다: `sudo apt-get install -y postgresql-client-18`(PGDG 저장소, 명령은 확인 안 함 — 같은 서버에 PostgreSQL 18 서버를 깔았으면 이미 있을 수 있다). PATH 밖이면 `config/application.properties` 에 `ondolithj.backup.pg-dump=<절대 경로>` 를 둔다.
  - 접속은 설정 파일의 `db.url`·`db.user`·`db.password` 다. `db.url` 의 매개변수는 `sslmode` 만 받는다. 비밀번호는 0600 임시 비밀번호 파일로 넘기고 끝나면 지운다(명령줄·로그에 남지 않는다). DB 비밀번호에 줄바꿈이 있으면 만들지 않는다.
  - 한 번에 하나만 만든다. 60분 안에 끝나야 하고, `backup.dir` 디스크의 남은 공간이 `ondolithj.media.min-free`(1 GiB) 아래면 실패로 보인다.
  - 손으로 만든 묶음은 `backup.dir` 에 `ondolith-j-backup-<시각>.zip` 으로 쌓이고 앱이 지우지 않는다. 내려받은 뒤 서버에서 직접 지운다.
  - 묶음에는 `upload.dir` 아래의 정규 파일이 모두 들어간다. 그래서 `upload.dir` 이 설정 파일을 품거나(설정 파일 폴더 또는 그 위) `backup.dir` 과 같으면 만들기를 거절한다. 기본값(설정 파일 옆 `uploads`·`backups`)은 괜찮다.
  - `backup.dir` 은 앱이 처음 만들 때 0700 이다. 이미 있던 폴더의 권한은 바꾸지 않으니 `sudo chmod 700 <backup.dir>` 로 맞춘다.
  - 실패하면 화면에는 원인 요약만 보인다. `pg_dump` 출력과 서버 경로는 로그(`journalctl -u ondolith-j | grep '백업 실패'`)에 있다.
- **자동 백업(A-604, 6-E).** 같은 화면에서 켜고(기본 꺼짐) 시각(매일 0~23시, 기본 0시)과 보관 개수(1~30, 기본 7)를 정한다. 「관리자」 역할만, 재인증 뒤 저장한다.
  - 앱 안의 스케줄러가 1분마다 보고, 그 시각이면 하루 한 번 같은 묶음을 `ondolith-j-backup-<시각>-auto.zip` 으로 만든다. 시각은 **서버 시계**다 — 서버 시간대가 UTC 면 0시가 한국 오전 9시다(화면이 시간대를 적는다).
  - 그 시각에 앱이 꺼져 있었으면 그날은 건너뛴다. 같은 날 재시작해도, 실패한 날도 다시 만들지 않는다. 수동 백업이 도는 중이면 양보하고 그 시각 안에서 다음 분에 다시 본다.
  - 새 묶음을 다 만든 뒤에만 **자동 묶음(`-auto`)만** 새것부터 보관 개수만큼 남기고 지운다. 방금 만든 묶음은 늘 남긴다 — 이름의 시각이 더 늦은 자동 묶음(시계가 뒤로 감·복사해 넣음)은 그 자리를 차지하니 서버에서 직접 지운다. 손으로 만든 묶음·링크·다른 파일은 세지도 지우지도 않는다. 실패하면 이전 묶음은 그대로다.
  - 결과(성공·실패 원인 요약)는 작업 로그에 주체 「시스템」으로 남고, 화면에 마지막 자동 백업·다음 예정·마지막 실패가 보인다.
  - **자동 백업은 서버와 같은 디스크에 있다.** 디스크나 서버가 고장 나면 함께 잃으니 스냅숏·내려받은 사본을 서버 밖에 둔다. 보관 개수 × (DB + 업로드 폴더)만큼 디스크를 쓴다.
  - **파일 저장소가 S3 면(6-F4) 자동 묶음은 그 버킷의 `backups/ondolith-j-backup-<시각>-auto.zip` 에 올라가고 서버에는 남지 않는다**(손으로 만든 묶음은 그대로 서버에 둔다). 설정 파일은 올리지 않는다.
    - **앱은 버킷의 백업을 지우지 않는다.** 보관 기간은 버킷의 수명 주기 규칙으로 정하고, 규칙은 **`backups/` 접두사에만** 건다 — 버킷 전체에 걸면 사진·첨부도 지워진다(`aws-config.md` 6절 「업로드 버킷」).
    - 버킷이 거부한 날(키·권한·네트워크, 5 GiB 넘는 묶음)은 서버에 남기고 위 보관 개수대로 정리하며 작업 로그에 실패로 적는다. 그날은 다시 하지 않는다. 보관 개수는 서버에 남은 자동 묶음에만 센다.
    - 한 번의 PutObject 라 묶음 하나가 5 GiB 를 넘으면 버킷에 가지 않는다(멀티파트 없음). 올리기 시한은 60분이다. 버킷이 2xx 로 받고 HEAD 의 크기가 묶음과 같을 때만 서버의 묶음을 지운다.
    - **S3 로 바꾸기 전에 서버에 쌓인 자동 묶음은 앱이 더 정리하지 않는다**(정리는 서버에 남기는 날에만 돈다). 필요 없으면 `backup.dir` 에서 직접 지운다.
    - 화면에 마지막 자동 백업의 시각과 간 곳(「이 서버 …」·「버킷 backups/…」)이 보이고, 켜 두었는데 48시간 넘게 성공이 없으면 경고가 보인다.

## 8. 업그레이드 — 3단계(NFR-301)

1. **앱을 멈추고 백업한다**: `sudo systemctl stop ondolith-j` 뒤에 7절. 지금 S3 에 올라가 있는 프런트 묶음(`dist/`)도 따로 보관한다.
2. **프런트 묶음을 S3 에 올린다.**
   - 옛 `assets/` 를 지우지 않는다. 옛 `index.html` 을 받은 브라우저가 옛 자산을 찾는다.
   - 새 판의 껍데기(`assets/shell/<새 판>/index.html`)도 함께 올린다. 올리는 차례와 메타데이터는 `docs/aws-config.md` 6절이다.
3. **jar 를 바꾸고 시작한다.**
   ```bash
   sudo install -o ondolithj -g ondolithj -m 644 ondolith-j-<새 판>.jar /opt/ondolith-j/ondolith-j.jar
   sudo systemctl start ondolith-j
   journalctl -u ondolith-j -n 80 --no-pager | grep -E 'migration|Started Launcher|ERROR'
   ```
   - 마이그레이션은 기동 때 돈다. 로컬 로그는 `Current version of schema "public": 31` → `Successfully applied 1 migration … v32` 였다.
   - 마이그레이션이 실패하면 앱이 뜨지 않는다. 그때는 9절로 되돌린다.

- **바뀌지 않는 것**(NFR-304): 설정 파일·업로드·테마. 로컬에서 업그레이드 앞뒤의 sha256 이 같았고, 고른 테마(`dark`)와 올린 사진이 그대로였다.
- **헬스는 DB 를 보지 않는다.**
  - `GET /api/health` 는 `{"state":"running"}` 만 낸다. 판은 싣지 않는다(4-D1, 4-D 스펙 PD-13 — 사용자 확인 전). jar 판과 가져온 프런트 껍데기의 판은 관리 화면의 시스템 정보(A-602)에 함께 보인다.
  - DB 연결 확인은 아직 없다. 설치한 jar 의 판은 `java -jar /opt/ondolith-j/ondolith-j.jar --version` 으로 본다(서버를 띄우지 않는다).
  - 그래서 기동 성공은 로그의 `Started Launcher` 와 ERROR 없음으로 본다.
  - TLS 원본이면 서버 안에서 이렇게 부른다: `curl -s --resolve origin.example.com:8443:127.0.0.1 https://origin.example.com:8443/api/health`
- 마이그레이션은 앞으로만 간다(NFR-303). 되돌릴 수 없는 것은 `CHANGELOG.md` 에 표시한다.

## 9. 복원과 되돌리기

옛 판으로 돌아가는 길은 **업그레이드 전 백업의 복원뿐이다.** 백업 뒤에 들어온 주문·결제·가입은 사라진다. 결제사에는 승인이 남으므로 A-508 로 대사한다.

```bash
sudo systemctl stop ondolith-j
(set -eo pipefail
T=<시각>   # 7절의 「백업 끝」 값
sudo -u postgres createdb -O ondolithj ondolithj_restored
sudo cat /backup/ondolithj-$T.dump | sudo -u postgres pg_restore --exit-on-error --no-owner --role=ondolithj -d ondolithj_restored
sudo -u postgres psql -v ON_ERROR_STOP=1 -c 'ALTER DATABASE ondolithj RENAME TO ondolithj_before_restore' -c 'ALTER DATABASE ondolithj_restored RENAME TO ondolithj'
sudo -u ondolithj mv /opt/ondolith-j/uploads /opt/ondolith-j/uploads.before-$T
sudo tar xzf /backup/uploads-$T.tgz -C /opt/ondolith-j
sudo chown -R ondolithj:ondolithj /opt/ondolith-j/uploads
sudo install -o ondolithj -g ondolithj -m 644 /backup/ondolith-j-$T.jar /opt/ondolith-j/ondolith-j.jar
echo "복원 끝")
```

1. 「복원 끝」이 보이면 프런트도 S3 에 보관한 옛 묶음으로 되돌린다.
2. `sudo systemctl start ondolith-j` 를 하고 로그·사이트를 본다. DB 이름이 그대로라 `db.url` 은 고치지 않는다.
3. 확인이 끝나면 `ondolithj_before_restore` DB 와 `uploads.before-<시각>` 를 지운다. 그 DB 를 남겨 두면 다음 복원의 이름 바꾸기가 실패한다.

- 설정 파일을 잃었으면 백업의 `ondolith-j-<시각>.properties`·`application-<시각>.properties` 를 되돌려 놓는다. `seal.key` 가 DB 와 맞지 않으면 SMTP 비밀번호(A-205), PG 키와 웹훅 보안 키(A-209)를 다시 넣는다(`저장된 SMTP 비밀번호를 열 수 없습니다…` WARN).
- 다른 서버로 옮길 때는 1·2절의 계정·폴더·DB(`createuser` 포함)와 인증서를 먼저 만들고 위 순서를 밟는다. `upload.dir` 이 옛 절대 경로면 고친다.
- 백업 뒤에 폐기한 앱 키는 복원하면 되살아난다. 복원한 뒤 A-213(커스텀 API) 키 목록을 보고 다시 폐기한다. 관리자 백업 묶음으로 복원할 때도 같다.
- 백업 뒤에 끊은 앱 토큰(앱 로그아웃·사이트의 `AppSessions.endAll`)도 복원하면 되살아난다. 앱 토큰 표(`app_sessions`)는 덤프에 들어간다. 인증번호 표의 데이터는 덤프에 없다.

**관리자 백업 묶음(A-604)으로 복원할 때.** 위 순서에서 덤프와 업로드만 묶음에서 꺼낸다. jar 와 설정 파일은 묶음에 없으니 7절 명령으로 뜬 것을 쓴다.

```bash
sudo systemctl stop ondolith-j
(set -eo pipefail
Z=<묶음 경로>   # ondolith-j-backup-<시각>.zip, 자동 백업은 ondolith-j-backup-<시각>-auto.zip(꼴이 같다)
D=$(sudo mktemp -d)
sudo unzip -q "$Z" -d "$D"   # unzip 이 없으면 sudo apt-get install -y unzip
sudo -u postgres createdb -O ondolithj ondolithj_restored
sudo cat "$D/db.dump" | sudo -u postgres pg_restore --exit-on-error --no-owner --role=ondolithj -d ondolithj_restored
sudo -u postgres psql -v ON_ERROR_STOP=1 -c 'ALTER DATABASE ondolithj RENAME TO ondolithj_before_restore' -c 'ALTER DATABASE ondolithj_restored RENAME TO ondolithj'
sudo -u ondolithj mv /opt/ondolith-j/uploads /opt/ondolith-j/uploads.before-restore
sudo install -d -o ondolithj -g ondolithj -m 700 /opt/ondolith-j/uploads
[ ! -d "$D/uploads" ] || sudo cp -a "$D/uploads/." /opt/ondolith-j/uploads/
sudo chown -R ondolithj:ondolithj /opt/ondolith-j/uploads
echo "복원 끝: $D 는 확인 뒤 지운다")
```

- 로그인 세션은 묶음에 없다. 복원한 사이트에서는 모두 다시 로그인한다.
- 그다음은 위 1~3번과 같다(`uploads.before-<시각>` 대신 `uploads.before-restore`).

## 10. 로그와 점검

`journalctl -u ondolith-j -f` 로 본다. 앱은 표준 출력에만 쓴다.

| 보이는 것 | 뜻·조치 |
|---|---|
| `Started Launcher in N seconds` | 정상 기동 |
| `origin.secret 이 없어 원본 확인이 꺼져 있습니다`(WARN) | 3절을 한다 |
| `설정 파일이 잘못됐습니다: …`(stderr, 종료 1) | 그 키를 고친다 |
| `메일 발송 실패: …`·`메일 큐가 넘쳐 버렸습니다: …` | A-205 시험 발송으로 SMTP 를 확인한다 |
| `저장된 SMTP 비밀번호를 열 수 없습니다…` | `seal.key` 가 바뀌었다. A-205 에서 다시 넣는다 |
| `웹훅 거부: 사유 …`·`웹훅 거부 N건을 줄였습니다` | 형식·서명이 맞지 않는 요청. 대개 스캔이다. 실제 알림이 거부되면 남는 흔적은 이 줄뿐이다 |
| `웹훅 처리 실패: 행 …`·`웹훅 큐가 넘쳤습니다: 행 …` | A-603 에서 그 행을 본다 |
| `결제 결과를 기록하지 못했습니다…`·`조회 금액이 주문과 다름…` | A-508 에서 그 결제를 본다 |
| `작업 로그를 남기지 못했습니다…` | 감사 기록이 빠졌다. DB 쓰기를 확인한다 |
| `사이트 유형을 바꿔 다시 띄우지 못했습니다…` | DB `settings` 의 `site.type` 을 되돌리고 재시작한다 |
| `처리하지 못한 예외` | 버그다. 앞뒤 줄과 함께 알린다 |

**로그의 비밀(로컬 실기동 로그로 확인)**
- 다음 값은 설치·업그레이드·복원·TLS 등 로컬 기동 로그 9개 어디에도 나오지 않았다.
  - DB·관리자 비밀번호, `seal.key`, `origin.secret`(잘못된 값 포함)
  - `X-Origin-Verify`, 관리자 메일
- **JDBC 주소는 나온다.** Flyway(`FlywayExecutor`)와 Hibernate(`org.hibernate.orm.connections.pooling`)의 INFO 두 줄이다.
  - 자격증명 없이 호스트·포트·DB 이름·`sslmode` 만 담긴다.
  - 숨기려면 `config/application.properties` 에 아래 두 줄을 넣는다(로컬에서 0줄 확인).
    ```properties
    logging.level.org.flywaydb.core.FlywayExecutor=WARN
    logging.level.org.hibernate.orm.connections.pooling=WARN
    ```
- 기동 첫 줄 `Starting Launcher … with PID …` 는 jar 경로와 OS 계정을 찍는다. 감추려면 `spring.main.log-startup-info=false` 를 둔다.
- 디스크 남은 공간이 1 GiB(`ondolithj.media.min-free`) 아래면 사진·첨부 올리기를 거부한다. 업로드 폴더가 있는 디스크를 본다.

## 11. 결제를 운영하기 전에(사람이 할 것)

- 웹훅 주소를 토스 상점관리자 개발자센터에 등록한다. 이벤트는 `PAYMENT_STATUS_CHANGED`·`DEPOSIT_CALLBACK` 둘이다.
  - 주소는 방문자 도메인이다: `https://www.example.com/api/webhooks/payment/toss`. 원본 도메인이 아니다.
  - 보안 키는 A-209 에 넣는다.
- 첫 실결제 하나가 A-603 에 `done` 행을 남기는지 본다.
- 운영 첫 주에 개발자센터의 「다시 시도」 한 번과 자연 재전송이 400 이 되지 않는지 본다(재전송 시각 헤더는 미확인).
- 결제창·CSP·웹훅의 수동 실측(CQ2, U16)은 사용자 몫이고 아직 미실행이다.
- A-508 안내
  - PG 키를 바꾼 직후에는 `pg_not_found` 닫기를 누르지 않는다.
  - `refund_mismatch` 는 상점관리자에서 금액을 맞춘 뒤 확인한다.
- 주문이 있는 사이트를 cms 로 바꾼 뒤에는 웹훅 경로가 404 다. 결제 변동은 토스 상점관리자에서 본다.
- 택배사 조회 주소 다섯은 미확인이다. 실제 송장 하나씩으로 열어 본다.

## 12. 릴리즈 만들기(만드는 사람용, 4-H)

`scripts/release.sh <판>` 이 로컬에서 묶음을 만든다. 공개 저장소에는 릴리즈 workflow 와 Secrets 를 두지 않는다(U1 (가)·U3 (가) — 사용자 확인 전). 스크립트는 태그·Release·S3 올리기·CloudFront 무효화를 하지 않는다.

```bash
git switch main && git pull --ff-only && git fetch --tags
mise install --locked                       # java·node·osv-scanner
nice -n 19 mise exec -- scripts/release.sh 1.0.0
```

- `mise exec --` 로 돌려야 mise 가 고정한 java·node·osv-scanner 가 쓰인다. PATH 의 `java` 가 25 가 아니면 `--version` 자기 확인이 엉뚱한 이유로 실패한다.

- **시험은 다시 돌리지 않는다.** 그 커밋이 CI(`pull_request`)와 로컬 `mise run test` 를 통과했다고 본다.
- 만드는 것은 `release/<판>/`(gitignored)에 셋이다.
  - `ondolith-j-<판>.jar`: `./mvnw -Drevision=<판> -DskipTests package`. `target/` 에서 옮겨 온다(e2e 의 jar 찾기가 헷갈리지 않게).
  - `ondolith-j-front-<판>.zip`: `npm ci` 뒤 `ONDOLITHJ_VERSION=<판> npm run build` 의 `dist/` 안(맨 위가 `index.html`). 8절 ②에서 S3 에 올린다.
  - `SHA256SUMS`: 위 둘. 받는 쪽은 `sha256sum -c SHA256SUMS`(맥은 `shasum -a 256 -c SHA256SUMS`).
- 끝에 스스로 확인하고, 어기면 실패한다: jar `--version` 이 `ondolith-j <판>`, zip 에 `assets/shell/<판>/index.html` 이 있음, `.map` 없음, `SHA256SUMS` 검증.
- **막는 것**: 하나라도 걸리면 아무것도 만들지 않고 이유 한 줄과 함께 exit 1 이다. 건너뛰는 스위치는 없다. 막는 검사를 통과한 뒤 만들다 실패하면 `release/<판>/` 은 생기지 않고 `release/.building-<판>/` 이 남는다 — 쓰지 말고 확인한 뒤 지운다.

  | 조건 | 왜 |
  |---|---|
  | 판 글자가 규칙(영문·숫자·`.+-` 1~64자, `.`·`..` 제외) 밖 | 껍데기 경로 규칙(4-D PD-7, 1절)과 같은 글자 |
  | `SNAPSHOT`·`dev` 로 끝나거나 같은 판(대소문자 무시) | 기본 판 묶음이 운영에 가지 않게(1절) |
  | 작업 트리가 깨끗하지 않음(추적 안 하는 파일 포함) | 커밋된 것만 묶는다 |
  | `main` 이 아님 | |
  | `HEAD` 가 `origin/main` 에 올라가 있지 않음 | 스크립트는 시험을 돌리지 않는다 — push·CI 를 거친 커밋에서만. 먼저 `git fetch` |
  | 태그 `v<판>` 또는 `<판>` 이 이미 있음 | 같은 판을 두 번 내지 않는다. 로컬 태그만 보므로 먼저 `git fetch --tags` |
  | `V31__*.sql` 마이그레이션이 없음 | 첫 릴리즈는 3-D·3-E·3-H3(V31)가 든 커밋에서만 |
  | `release/<판>/` 또는 `release/.building-<판>/` 이 이미 있음 | 판 경로는 1년 불변 캐시다. 확인하고 지운 뒤 다시 실행한다 |
  | `osv-scanner` 가 없거나 종료 코드가 0 이 아님 | 취약점 게이트(R10) |

- **취약점 게이트**: `osv-scanner scan source --lockfile=src/back/pom.xml --lockfile=src/front/package-lock.json`
  - 0 만 통과한다. 1 은 발견, 128 은 읽은 패키지 없음, 127 은 오류다(OSV-Scanner 문서 「Output」).
  - pom.xml 은 전이 의존성을 deps.dev 로 풀어서 본다. 네트워크가 필요하고, 시험 범위 의존성은 풀지 않는다(OSV-Scanner 문서 「Supported Languages and Lockfiles」).
  - 설치는 `mise install --locked osv-scanner` 다(2.7.1). `mise.lock` 의 sha256 은 GitHub 릴리즈 자산의 digest 와 같다.
  - mise 를 쓰지 않으면 `brew install osv-scanner` 나 릴리즈 바이너리를 쓴다. 바이너리의 출처는 `slsa-verifier` 로 확인한다(OSV-Scanner 설치 문서). 스크립트는 도구를 설치하지 않는다.
  - 쓴 `osv-scanner` 의 경로와 판을 출력 첫 줄에 찍는다.
- jar 는 `clean package` 로 만든다(옛 `target/` 자원이 묶이지 않게). 빌드가 추적 파일(`package-lock.json` 등)을 바꾸면 실패하고, 끝에 묶음의 커밋 해시를 출력한다. 묶음은 재현 가능하지 않다 — zip 항목 시각과 `build-info.properties` 의 빌드 시각 때문에 같은 커밋을 다시 만들면 체크섬이 다르다.
- 그 밖에 필요한 것: git, zip·unzip, `sha256sum` 또는 `shasum`.
- **아키텍처**: 묶음을 JRE 아키텍처별로 나누지 않는다. jar 하나와 정적 파일 zip 이다.
  - 판 `0.0.0-rc.test` 로 만든 jar 를 확인했다. jar 와 그 안 라이브러리 95개에 네이티브 파일(`.so`·`.dylib`·`.dll`·`.jnilib`)이 0개다.
  - linux/arm64 JRE 에서 같은 시험을 돌리는 것(NFR-306)은 아직 없다(R13 — 사용자 확인 전).
- 환경 변수 `MVNW`·`NPM`·`JAVA`·`OSV` 는 시험(`tests/release.test.sh`)이 가짜를 끼우는 자리다. 릴리즈 때는 비워 둔다. 여기에 다른 명령을 넣으면 게이트가 바뀐다.
- **손으로 할 일**: 스크립트가 마지막에 안내만 찍는다.
  1. 태그: `git tag -a v<판> -m "ondolith-j <판>"`, `git push origin v<판>`. push 는 승인 뒤에 한다.
  2. GitHub Release 는 U2 의 답이 나온 뒤에 만든다. 붙일 것은 jar·zip·`SHA256SUMS` 다.
  3. S3 올리기·CloudFront 무효화는 설치처가 한다(8절, `docs/aws-config.md` 6절).

## 13. 지도(카카오맵)를 쓰려면(사람이 할 것, 6-H)

- 카카오 개발자 콘솔에서 앱을 만들고 JavaScript 키를 받는다. 키를 A-201 「카카오맵 JavaScript 키」에 넣는다. 키는 페이지에 실리는 공개 값이라 봉인하지 않는다 — 막는 것은 아래 도메인 등록이다.
- 콘솔의 [앱 설정] > [앱] > [플랫폼 키] 에서 그 JavaScript 키의 「JavaScript SDK 도메인」에 방문자 도메인(`https://www.example.com`)을 등록한다. 등록하지 않으면 지도가 그려지지 않고 이름과 카카오맵 링크만 남는다.
- 앱 관리의 [카카오맵] > [사용 설정] 을 켠다.
- 실제 키로 지도·장소 검색이 되는지(CSP 포함)는 사용자 몫이고 아직 미실행이다.

## 14. 사이트 저장소(사이트 확장, 만드는 사람용)

사이트 확장 실행 파일은 사이트 저장소가 만든다. 모양은 `examples/site` 다(`mise run site-example` 이 그대로 빌드한다). 배포는 이 문서의 절차 그대로다 — 코어 jar 자리에 사이트 jar 를, 코어 프런트 zip 자리에 사이트 프런트를 놓는다.

- **코어 고정**: 이 저장소를 git submodule `core/` 로 **코어 태그에** 고정한다. 저장소 맨 위의 `CORE_VERSION` 파일에 같은 판을 적고, 빌드 첫 줄에서 대조한다 — 다르면 멈춘다.

  ```bash
  test "$(git -C core describe --tags --exact-match)" = "v$(cat CORE_VERSION)"
  ```

- **백엔드(Maven reactor)**: 집합 pom 이 `core/src/back` 과 자기 `app` 모듈을 함께 묶는다. `app` 은 `dev.ondolithj:ondolith-j:${revision}` 의 분류자 `plain` 에 기대고 자기 `spring-boot-maven-plugin` 으로 실행 jar 를 만든다. install·원격 저장소는 쓰지 않는다.

  ```bash
  (cd core/src/back && ./mvnw -B -f ../../../pom.xml -Drevision="$(cat ../../../CORE_VERSION)" -DskipTests package)   # package 이상 — 실행 jar 가 그 단계에서 생긴다
  java -jar app/target/<사이트>-<판>.jar --version   # ondolith-j <코어 판> · 사이트 <artifactId> <판>
  ```

- **프런트(복사 빌드)**: 사이트의 `front/` 를 코어 프런트의 `src/extension/site/`(gitignore)에 복사한 뒤 `ONDOLITHJ_SITE=1` 로 빌드한다. 판은 jar 와 같은 코어 판을 넣는다(12절 — 껍데기 경로가 판이다).

  ```bash
  mkdir -p core/src/front/src/extension/site && cp -R front/. core/src/front/src/extension/site/
  cd core/src/front && npm ci && ONDOLITHJ_SITE=1 ONDOLITHJ_VERSION="$(cat ../../../CORE_VERSION)" npm run build
  ```

  - `front/index.ts` 는 `SITE`(`src/extension/types.ts` 의 `SiteExtension`)를 내보낸다. 코어 부품은 `@/extension/api`(요청·`useSave`·`ConfirmButton`·`SaveAlert`)와 `@/extension/types` 만 쓴다 — 그 밖은 약속이 아니다.
  - 복사본은 `ONDOLITHJ_SITE` 가 없으면 번들에 들어가지 않는다. 지운 화면 파일은 복사로 사라지지 않으니 복사 전에 그 폴더를 비운다.
- **관리자 화면과 권한**: `SiteExtension.permissions` 에 `site.한마디` 키와 이름(1~60자)을 적는다. 처리기는 `/api/admin/site/` 아래에 `@SiteAdmin("site.…")` 을 단다 — 등록하지 않은 키·다른 경로·표시 없음은 기동이 멈춘다. 쓰기는 `SiteAdminTools.requireReauth` 뒤에 하고 `SiteAdminTools.log(request, "site.…", 대상, 요약)` 으로 작업 로그를 남긴다. 대상은 255자, 요약은 2000자에서 자르고 NUL 은 뺀다. `log` 는 부른 쪽 트랜잭션 안이면 그 트랜잭션에 들어 함께 되돌려진다. 그 안에서 기록이 실패하면(DB 오류) 예외는 나오지 않지만 PostgreSQL 이 그 트랜잭션을 중단해 뒤의 문장이 실패한다(`SiteAdminApiTest` 로 확인). 예: 이 저장소의 `src/back/src/test/java/example/site/ExampleAdminController.java`, `src/front/src/extension/example/NotesPage.tsx`.
- **사이트 jar 에서 코어 jar 로 되돌리면**: 권한 표의 `site.*` 행과 역할의 부여는 남고 권한으로는 효력이 없다. 코어만으로 뜨고, 그 역할의 사용자도 로그인한다. 다만 남은 `site.*` 가 든 역할은 최고 관리자만 사용자에게 주거나 뺄 수 있고(A-405), 그런 역할을 가진 비활성 계정은 최고 관리자만 다시 연다(A-402 활성화). 남은 부여는 최고 관리자가 A-404 에서 뺀다.
- **사이트 권한 키를 코드에서 뺄 때**: 권한 표의 행과 역할의 부여는 지우지 않는다(기동 로그에 WARN 한 줄). 같은 키를 다시 등록하면 남은 부여가 그대로 살아나므로, 뺄 때는 역할의 부여도 A-404 에서 뺀다.
- **앱 문자 로그인(P-909)**: `new SiteExtension(permissions, phone, sms)` 의 `phone`(PhoneLookup)을 주면 `POST /api/app/auth/code|verify|logout` 이 열린다(앱 키 필요).
  - `phone.subject(번호)` 는 정규화한 번호(`01…` 숫자 10~11자)를 받아 그 사람의 대상(1~200자, 사이트가 정한 값 — 회원 ID 등)이나 빈 값을 돌려준다. 문자 발송 스레드에서 한 번, 확인(verify) 때 한 번 더 불린다 — 요청 문맥(SecurityContext)이 없다. 던지면 그 문자는 `sms.failed` 로 남고 확인은 500 이다.
  - `@AppApi(Auth.PERSON)` 처리기는 앱이 `X-Ondolith-Session` 에 토큰을 실어야 열린다. 대상은 `@AuthenticationPrincipal AppCaller` 의 `subject()` 다. `phone` 없이 PERSON 처리기를 두면 기동이 멈춘다.
  - 계정을 정지·탈퇴시키면 사이트가 `AppSessions.endAll(대상)` 을 부른다(그 사람의 앱 토큰을 모두 끊는다). 토큰은 쓰는 동안 180일씩 늘어나고 절대 상한이 없다.
  - `sms`(SmsSender)를 주면 인증번호를 그것으로 보낸다. 없으면 A-215 의 SENS 설정으로 보낸다. 예: 이 저장소의 `src/back/src/test/java/example/site/ExamplePhones.java`(시험용 — 메모리 표와 붙잡는 발송).
- **문자(SMS) 설정(A-215, 운영자)**: 사이트 jar 에만 관리자 「문자(SMS)」가 있다. 네이버 클라우드 SENS 콘솔에서 프로젝트(서비스 ID `ncp:sms:kr:…:…`)와 발신번호를 등록하고, API 인증키(액세스 키·시크릿 키)를 만들어 최고 관리자가 넣는다(재확인). 시크릿 키는 봉인 키로 봉인해 두므로 봉인 키를 바꾸면 다시 넣는다. 서버가 `sens.apigw.ntruss.com` 으로 HTTPS 를 나가야 한다. 저장한 뒤 「시험 문자 보내기」로 확인한다(계정당 시간 5번).
  - 문자 내용은 「[사이트 이름] 인증번호 123456 (5분)」이고 SMS 90바이트(EUC-KR) 안에 들도록 사이트 이름을 줄인다. 사이트 이름에 EUC-KR 에 없는 글자(이모지 등)가 있으면 SENS 가 발송을 거절할 수 있다.
