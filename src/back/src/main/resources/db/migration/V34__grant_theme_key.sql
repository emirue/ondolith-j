-- Phase 6-J3: 화면 범위 부여에 테마 키를 단다(6-J1 검토 I-1, 사용자 확정). 값이 (테마 키, 화면 키)로 나뉘므로 부여도 같은 단위다 —
-- ocean 의 hero 만 받은 역할이 같은 키 hero 를 선언한 dusk 를 열지 않는다. 테마를 바꾸면 부여는 남고 효력만 없다(되돌리면 다시 효력).

-- 꼴은 themes·theme_screen_values 의 테마 키와 같다
ALTER TABLE role_permissions ADD COLUMN theme_key text CHECK (theme_key ~ '^[a-z][a-z0-9-]{0,31}$');

-- V33 의 화면 범위 행(테마 키 없음)은 지운다. 어느 테마에서 준 부여였는지 행에도 작업 로그에도 없다 — 지금 켜진 테마로 채우면
-- 다른 테마에서 준 부여를 지금 테마의 것으로 굳힐 수 있다(I-1 을 그대로 남긴다). 지우면 권한이 줄기만 한다(fail-closed). 다시 주면 된다.
-- 짝 CHECK 보다 먼저다 — 반대면 그런 행이 있는 설치에서 마이그레이션이 실패한다
DELETE FROM role_permissions WHERE theme_screen IS NOT NULL;

ALTER TABLE role_permissions ADD CONSTRAINT role_permissions_theme_pair CHECK ((theme_key IS NULL) = (theme_screen IS NULL));

-- 같은 화면 키라도 테마가 다르면 다른 부여다(NULLS NOT DISTINCT 라 전역 중복은 여전히 막힌다)
ALTER TABLE role_permissions DROP CONSTRAINT role_permissions_uniq;
ALTER TABLE role_permissions ADD CONSTRAINT role_permissions_uniq
    UNIQUE NULLS NOT DISTINCT (role_id, permission_id, board_id, theme_key, theme_screen);
