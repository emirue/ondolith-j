-- Phase 6-J1: 테마가 선언한 관리 화면(A-212, U12 (가)+(다) 설정형만)의 값과 화면 범위 권한.
-- 개요 docs/superpowers/specs/2026-12-16-phase6-overview.md 6-J, 원문 D41 3·4절.

-- screens 가 든 선언은 4096 B 를 넘는다. ThemeSpec 상한(화면 10·칸 20·제목·라벨 50자)의 가장 큰 선언이 들어가게 올린다.
-- 의미는 여전히 ThemeSpec 이 검사한다(V8 과 같다)
ALTER TABLE themes DROP CONSTRAINT themes_definition_check;
ALTER TABLE themes ADD CONSTRAINT themes_definition_check
    CHECK (jsonb_typeof(definition) = 'object' AND pg_column_size(definition) <= 131072);

-- 값은 화면마다 표를 만들지 않고 JSONB 한 표에 둔다(게시판별 CREATE TABLE 금지와 같은 길). 테마 키로 나눈다 — 테마를 바꿨다 되돌려도 남는다.
-- themes 에 외래 키를 걸지 않는다: 테마를 지워도 값이 남고, 같은 키로 다시 올리면 돌아온다(원문 D41 지배 원칙 2). 칸의 의미는 앱이 선언으로 검사한다
CREATE TABLE theme_screen_values (
    theme_key  text        NOT NULL CHECK (theme_key ~ '^[a-z][a-z0-9-]{0,31}$'),
    screen_key text        NOT NULL CHECK (screen_key ~ '^[a-z][a-z0-9_]{0,31}$'),
    data       jsonb       NOT NULL CHECK (jsonb_typeof(data) = 'object'),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (theme_key, screen_key)
);

-- 권한은 하나(theme.edit_content)이고 화면 범위를 단다 — 화면 키를 권한 키에 넣지 않는다(권한 목록은 코드가 정한다, 원문 D41 지배 원칙 3).
-- theme_screen NULL = 모든 테마 화면, X = 화면 X 한정. 게시판 범위와 함께 쓰지 않는다. theme.edit_content 에만 쓰는 것은 앱 불변식이다
-- (다른 표를 보는 CHECK 를 쓸 수 없다 — 부여 처리기가 지킨다). operator 에게 전역으로 준다. editor 에게는 주지 않는다(원문 D41 4절)
INSERT INTO permissions (key, description) VALUES ('theme.edit_content', '테마가 선언한 화면의 값을 고친다');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key = 'theme.edit_content';

ALTER TABLE role_permissions ADD COLUMN theme_screen text CHECK (theme_screen ~ '^[a-z][a-z0-9_]{0,31}$');
ALTER TABLE role_permissions ADD CONSTRAINT role_permissions_one_scope CHECK (board_id IS NULL OR theme_screen IS NULL);
-- V13 의 유일성에 화면을 더한다 — 같은 역할에 화면 둘을 줄 수 있게(NULLS NOT DISTINCT 라 전역 중복은 여전히 막힌다)
ALTER TABLE role_permissions DROP CONSTRAINT role_permissions_uniq;
ALTER TABLE role_permissions ADD CONSTRAINT role_permissions_uniq
    UNIQUE NULLS NOT DISTINCT (role_id, permission_id, board_id, theme_screen);
