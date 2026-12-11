-- Phase 3-A1: 상품 카테고리(원문 30 「categories」). 순환·깊이 10 은 CHECK 로 막지 못한다 — 앱이 advisory 잠금 아래에서 막는다.
-- 메뉴(V7)와 달리 부모 삭제를 막는다(RESTRICT) — 하위·상품이 있는 카테고리는 지우지 않는다(원문 19 A-509).
CREATE TABLE categories (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    parent_id  uuid        REFERENCES categories(id) ON DELETE RESTRICT,
    name       text        NOT NULL CHECK (length(name) BETWEEN 1 AND 100),
    slug       text        NOT NULL UNIQUE CHECK (length(slug) <= 100 AND slug ~ '^[a-z0-9][a-z0-9-]*$'),
    sort_order integer     NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK (parent_id IS NULL OR parent_id <> id)
);
CREATE INDEX categories_parent_sort_idx ON categories (parent_id, sort_order);

-- 원문 D15 2.5: operator 전역 ●. admin 은 is_superuser 라 행이 없다. 나머지 커머스 키는 쓰는 단계가 심는다(CQ15).
INSERT INTO permissions (key, description) VALUES ('product.manage', '상품·옵션·재고·카테고리를 고친다');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key = 'product.manage';
