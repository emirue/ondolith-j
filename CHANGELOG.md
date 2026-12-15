# CHANGELOG

판은 릴리즈 때 jar(`-Drevision`)와 프런트(`ONDOLITHJ_VERSION`)에 같게 넣는다(Phase 4-G, `docs/deploy.md` 1절). 기본 판은 `0.0.1-SNAPSHOT` 이다. 릴리즈가 생기면 판마다 절을 만든다.

## 표시 규칙(NFR-307·308)

- 마이그레이션은 앞으로만 간다(NFR-303). 업그레이드한 뒤 옛 판으로 돌아가는 길은 업그레이드 전 백업의 복원뿐이다(`docs/deploy.md` 9절).
- **[되돌릴 수 없음]** 실행하면 원래 데이터가 사라져 반대 SQL 로 되살릴 수 없는 마이그레이션.
- **[트랜잭션 밖]** Flyway 가 트랜잭션 없이 돌리는 문장(`CREATE INDEX CONCURRENTLY`, 트랜잭션을 끈 스크립트 설정 등)이 든 마이그레이션. 중간에 실패하면 일부만 적용된 채로 남는다.

## 미출시

마이그레이션 V1~V32(`src/back/src/main/resources/db/migration`).

### [되돌릴 수 없음]

- **V12 `signup`**: `UPDATE users SET email_verified_at = now() WHERE email_verified_at IS NULL`. 이메일 인증 이전의 계정(설치 관리자 포함)이 잠기지 않게 인증 시각을 채운다. 어느 계정이 원래 비어 있었는지는 남지 않는다.

### [트랜잭션 밖]

- 없다. 모든 마이그레이션이 Flyway 기본값대로 마이그레이션마다 트랜잭션 하나로 돈다.
- 근거(2026-12-15 grep):
  - `CONCURRENTLY`·`ADD VALUE`·`VACUUM`·`executeInTransaction` 이 든 파일이 0개다.
  - 마이그레이션 폴더에 `.sql` 말고 다른 파일(스크립트 설정 `*.sql.conf`)이 없다.
  - `application.properties` 와 Java 코드에 `spring.flyway.*` 설정이 없다. 설치는 `Flyway.configure()` 에 데이터 소스와 위치만 주어 돌린다(`InstallService`).

### 참고 — 데이터 손실이 아닌 것

- V13·V28·V29·V30 의 `DROP CONSTRAINT`·`DROP TRIGGER` 는 같은 파일에서 바뀐 제약·트리거를 다시 만든다. 스키마만 바뀐다.
- V26 은 권한 `order.update` 의 설명 문구만 바꾼다.
- V10 의 `themes_not_builtin` 제약은 `NOT VALID` 다. 이미 있던 행은 검사하지 않는다.
- **V31 은 기존 교환 행을 옮기지 않는다.**
  - V30 까지의 판에서 「교환한 품목에 환불」을 이미 만든 DB 가 V31 로 올라가면, 그 품목의 남은 수량 반품 요청이 영구히 422 다(`docs/decisions.md` M-1).
  - 그래서 첫 릴리즈는 V31 까지 함께 낸다. 3-H3 이 3-H2 보다 늦게 나가면 안 된다.
