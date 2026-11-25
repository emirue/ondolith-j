-- Phase 1-C4: 메뉴(1-C4 스펙 3절). V6 은 1-C3(media) 몫이다.
-- url CHECK 는 마지막 둑이다. 점 마디·포트 범위는 앱(LinkCheck)만 막는다(스펙 6.2).
-- 깊은 순환·깊이 10 은 CHECK 로 막지 못한다 — 앱이 잠금 아래에서 막는다(스펙 4절).
CREATE TABLE menus (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    title      text        NOT NULL CHECK (length(title) BETWEEN 1 AND 50),
    url        text        NOT NULL CHECK (length(url) BETWEEN 1 AND 500
                               AND url ~ '^[A-Za-z0-9._~!$&()*+,;=:@/?#%-]+$'
                               AND url ~ '^(/([^/].*)?|https?://[A-Za-z0-9.-]+(:[0-9]{1,5})?([/?#].*)?)$'),
    parent_id  uuid        REFERENCES menus(id) ON DELETE CASCADE,
    sort_order integer     NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (parent_id IS NULL OR parent_id <> id)
);
CREATE INDEX menus_parent_sort_idx ON menus (parent_id, sort_order);

-- operator 에게만 준다(ondolith D15:240). admin 은 is_superuser 라 행이 없다.
INSERT INTO permissions (key, description) VALUES ('menu.manage', '메뉴를 고친다');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key = 'menu.manage';
