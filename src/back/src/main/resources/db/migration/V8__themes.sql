-- Phase 1-D1: 테마(1-D 스펙 4절). V9(pages.template)·V10(theme.upload)은 1-D2·1-D3 몫이다.
-- definition 은 서버가 정규화한 선언이다. CHECK 는 객체·크기뿐이다 — 선언의 의미는 ThemeSpec 이 검사한다(스펙 8.2).
-- 내장 테마(default·dark)는 행이 없다(코드 상수). 활성 테마는 settings 의 theme.active 에 둔다.
CREATE TABLE themes (
    key        text        PRIMARY KEY CHECK (key ~ '^[a-z][a-z0-9-]{0,31}$'),
    definition jsonb       NOT NULL CHECK (jsonb_typeof(definition) = 'object' AND pg_column_size(definition) <= 4096),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- operator 에게만 준다(원문 D15 2.5). editor 에게는 없다.
INSERT INTO permissions (key, description) VALUES
    ('theme.view', '테마 목록을 본다'),
    ('theme.activate', '활성 테마를 바꾼다');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key IN ('theme.view', 'theme.activate');
