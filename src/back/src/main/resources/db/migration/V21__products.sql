-- Phase 3-A2: 상품·옵션·조합·카테고리 연결·상품 사진(원문 30 「Phase 3 — 커머스」). 금액은 integer 정수 원(CQ6),
-- 상한 2,000,000,000 은 원문 MaxAmount 다. 단가(base_price + price_delta)는 표 둘에 걸쳐 CHECK 로 막지 못한다 — 앱 불변식(A2-1).
-- 주문이 상품·조합을 가리키는 RESTRICT FK 는 order_items 를 만드는 3-C 가 건다.
CREATE TABLE products (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    slug          text        NOT NULL CONSTRAINT products_slug_key UNIQUE
                              CHECK (length(slug) <= 100 AND slug ~ '^[a-z0-9][a-z0-9-]*$'),
    name          text        NOT NULL CHECK (length(name) BETWEEN 1 AND 200),
    description   text        NOT NULL DEFAULT '' CHECK (length(description) <= 20000),
    base_price    integer     NOT NULL CHECK (base_price BETWEEN 0 AND 2000000000),
    -- fail-closed: 옵션·재고를 넣기 전에 팔리지 않게(원문 30)
    is_visible    boolean     NOT NULL DEFAULT false,
    -- 3-B 가 쓴다. 생성 열은 표를 만들 때 함께(BQ28 — 나중에 더하면 표를 다시 쓴다). V14 와 같은 식
    search_vector tsvector    GENERATED ALWAYS AS (to_tsvector('simple'::regconfig, name || ' ' || description)) STORED,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX products_search_idx ON products USING GIN (search_vector);

CREATE TABLE product_options (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    product_id uuid        NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    name       text        NOT NULL CHECK (length(name) BETWEEN 1 AND 50),
    values     jsonb       NOT NULL,
    sort_order integer     NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT product_options_name_key UNIQUE (product_id, name),
    -- 배열이 아니면 jsonb_array_length 가 CHECK 위반이 아니라 오류를 내므로 CASE 로 먼저 가른다
    CONSTRAINT product_options_values_shape CHECK (
        CASE WHEN jsonb_typeof(values) = 'array' THEN jsonb_array_length(values) BETWEEN 1 AND 50 ELSE false END)
);

CREATE TABLE product_variants (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    product_id    uuid        NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    -- 키는 그룹명 문자열(원문 30). FK 가 아니다. {} 는 옵션 없는 상품의 조합
    option_values jsonb       NOT NULL CONSTRAINT product_variants_option_values_shape
                              CHECK (jsonb_typeof(option_values) = 'object' AND octet_length(option_values::text) <= 4096),
    sku           text        CONSTRAINT product_variants_sku_key UNIQUE CHECK (length(sku) BETWEEN 1 AND 64),
    barcode       text        CONSTRAINT product_variants_barcode_key UNIQUE CHECK (length(barcode) BETWEEN 1 AND 64),
    price_delta   integer     NOT NULL DEFAULT 0 CHECK (price_delta BETWEEN -2000000000 AND 2000000000),
    -- 백오더 없음(원문 50). 재고는 증감 문장으로만 바꾼다(A2-3)
    stock         integer     NOT NULL DEFAULT 0 CONSTRAINT product_variants_stock_check CHECK (stock >= 0),
    is_visible    boolean     NOT NULL DEFAULT true,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT product_variants_option_values_key UNIQUE (product_id, option_values)
);

CREATE TABLE product_categories (
    product_id  uuid        NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    category_id uuid        NOT NULL CONSTRAINT product_categories_category_fkey REFERENCES categories(id) ON DELETE RESTRICT,
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (product_id, category_id)
);
CREATE INDEX product_categories_category_idx ON product_categories (category_id);

-- 상품 사진(CQ11). 1-C3 처리를 지난 jpg·png 만. 썸네일은 stored_path 옆 -thumb, 형식은 본 사진과 같다.
-- 폴더는 media/ 와 다른 products/ 다 — /api/media 는 media 표로만 찾으므로 여기 사진을 내주지 않는다.
-- 상품당 10장은 상품 행 잠금 아래의 count 다(첨부와 같은 꼴, 원문 GAP-41).
CREATE TABLE product_images (
    id          uuid        PRIMARY KEY,
    product_id  uuid        NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    stored_path text        NOT NULL UNIQUE CHECK (stored_path ~ '^products/[0-9]{4}/[0-9]{2}/[0-9a-f-]{36}$'),
    mime_type   text        NOT NULL CHECK (mime_type IN ('image/jpeg', 'image/png')),
    width       integer     NOT NULL CHECK (width > 0),
    height      integer     NOT NULL CHECK (height > 0),
    byte_size   bigint      NOT NULL CHECK (byte_size > 0),
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX product_images_product_idx ON product_images (product_id, created_at, id);

-- 원문 D15 2.5: operator 전역 ●. 쓰기 키 product.manage 는 V20 이 심었다(CQ15).
INSERT INTO permissions (key, description) VALUES ('product.view', '상품 목록과 상품을 본다');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key = 'product.view';
