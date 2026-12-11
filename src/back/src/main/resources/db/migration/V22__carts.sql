-- Phase 3-B: 장바구니(원문 30 「carts · cart_items」). 가격 칼럼이 없다 — 보기가 늘 현재 단가로 셈한다(P-402).
-- 비회원 키는 세션 속성에만 있는 별도 난수다 — 세션 ID 의 사본이 아니다(원문 30).
-- 보통 UNIQUE 는 NULL 여럿을 받는다(3-A2 P3A2-1 실측) — 원문의 부분 색인과 뜻이 같다.
CREATE TABLE carts (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    uuid        CONSTRAINT carts_user_id_key UNIQUE REFERENCES users(id) ON DELETE CASCADE,
    guest_key  text        CONSTRAINT carts_guest_key_key UNIQUE CHECK (length(guest_key) BETWEEN 16 AND 128),
    created_at timestamptz NOT NULL DEFAULT now(),
    -- 담기·병합이 올린다. 비회원 장바구니 정리(7일)의 기준이다
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT carts_owner_check CHECK ((user_id IS NULL) <> (guest_key IS NULL))
);

-- 장바구니는 이력이 아니다 — 조합이 지워지면 줄도 간다(원문 30 FK 표). RESTRICT 면 담기만으로 관리자의 상품 지우기를 막는다.
CREATE TABLE cart_items (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    cart_id    uuid        NOT NULL REFERENCES carts(id) ON DELETE CASCADE,
    variant_id uuid        NOT NULL CONSTRAINT cart_items_variant_fkey REFERENCES product_variants(id) ON DELETE CASCADE,
    -- 1~999(원문 86 5.1). 합산이 넘으면 이 CHECK 가 마지막 둑이다
    quantity   integer     NOT NULL CONSTRAINT cart_items_quantity_check CHECK (quantity BETWEEN 1 AND 999),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    -- 같은 조합은 한 행 — 별도 행이면 두 행이 각각 재고 검사를 통과한다(원문 30)
    CONSTRAINT cart_items_variant_key UNIQUE (cart_id, variant_id)
);
-- 조합 지우기의 CASCADE 가 쓴다. UNIQUE 의 앞 칸은 cart_id 라 이 길에 쓰이지 않는다
CREATE INDEX cart_items_variant_idx ON cart_items (variant_id);
