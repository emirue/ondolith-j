-- Phase 3-C: 주문·품목·약관·동의(원문 30 「Phase 3 — 커머스」). 금액은 integer 정수 원이고 상한은 Money.MAX_AMOUNT 다(CQ6).
-- 칸은 이 단계가 쓰는 것만 둔다 — delivered_at(3-F)·settled_quantity(3-G)는 쓰는 단계가 더한다(C-3).
CREATE TABLE orders (
    id              uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    -- 서버가 만든 무작위 번호(C-14). 토스 orderId 규칙 안이고, 사람이 치므로 32자 이하(원문 30 3-2)
    order_no        text        NOT NULL CONSTRAINT orders_order_no_key UNIQUE
                                CONSTRAINT orders_order_no_check CHECK (order_no ~ '^[A-Za-z0-9_-]{6,32}$'),
    -- NULL = 비회원. 주문 이력이 있는 계정은 지울 수 없다(원문 30 3-1, FR-212)
    user_id         uuid        CONSTRAINT orders_user_fkey REFERENCES users(id) ON DELETE RESTRICT,
    -- 원문 14 5절의 16개 전부(C-6). 전이 표는 Java OrderStatus 하나이고 이 목록과 같다(P3C-2)
    status          text        NOT NULL CONSTRAINT orders_status_check CHECK (status IN (
                                    'payment_pending', 'awaiting_deposit', 'paid', 'payment_failed',
                                    'preparing', 'in_transit', 'delivered', 'confirmed', 'cancelled', 'refunded',
                                    'return_requested', 'return_collected',
                                    'exchange_requested', 'exchange_collected', 'exchange_payment_pending', 'exchange_shipped')),
    subtotal_amount integer     NOT NULL CONSTRAINT orders_subtotal_check CHECK (subtotal_amount BETWEEN 0 AND 2000000000),
    discount_amount integer     NOT NULL CONSTRAINT orders_discount_check CHECK (discount_amount BETWEEN 0 AND subtotal_amount),
    shipping_fee    integer     NOT NULL CONSTRAINT orders_shipping_fee_check CHECK (shipping_fee BETWEEN 0 AND 2000000000),
    -- P-408 금액 대조의 단일 출처(원문 30). integer 끼리 더하면 넘쳐 22003 이 되므로 bigint 로 견준다(CQ19)
    total_amount    integer     NOT NULL CONSTRAINT orders_total_check CHECK (total_amount BETWEEN 0 AND 2000000000
                                    AND total_amount::bigint = subtotal_amount::bigint - discount_amount + shipping_fee),
    -- 회원도 받는다 — 계정과 무관하게 남아야 주문이 열린다(원문 30)
    orderer_email   text        NOT NULL CHECK (length(orderer_email) BETWEEN 3 AND 254),
    -- 전화는 숫자만 저장한다(C-10 — 하이픈을 뗀다). 3-F 비회원 조회가 그대로 견준다
    orderer_phone   text        NOT NULL CHECK (orderer_phone ~ '^[0-9]{8,15}$'),
    receiver_name   text        NOT NULL CHECK (length(receiver_name) BETWEEN 1 AND 100),
    receiver_phone  text        NOT NULL CHECK (receiver_phone ~ '^[0-9]{8,15}$'),
    postcode        text        NOT NULL CHECK (length(postcode) BETWEEN 1 AND 10),
    address1        text        NOT NULL CHECK (length(address1) BETWEEN 1 AND 200),
    address2        text        NOT NULL DEFAULT '' CHECK (length(address2) <= 200),
    delivery_memo   text        NOT NULL DEFAULT '' CHECK (length(delivery_memo) <= 200),
    created_at      timestamptz NOT NULL DEFAULT now(),
    -- 전이(move)만 올린다
    updated_at      timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE order_items (
    id              uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id        uuid        NOT NULL CONSTRAINT order_items_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    -- 링크·재고 복원용이다. 표시는 스냅샷 칸만 쓴다(FR-612). 주문된 상품·조합은 물리 삭제할 수 없다(원문 30 3-1)
    product_id      uuid        NOT NULL CONSTRAINT order_items_product_fkey REFERENCES products(id) ON DELETE RESTRICT,
    variant_id      uuid        NOT NULL CONSTRAINT order_items_variant_fkey REFERENCES product_variants(id) ON DELETE RESTRICT,
    -- 스냅샷. products.name·product_variants.sku 와 상한이 같다(원문 30 3-2)
    product_name    text        NOT NULL CHECK (length(product_name) BETWEEN 1 AND 200),
    option_label    text        NOT NULL CHECK (length(option_label) <= 200),
    sku             text        CHECK (length(sku) BETWEEN 1 AND 64),
    unit_price      integer     NOT NULL CONSTRAINT order_items_unit_price_check CHECK (unit_price BETWEEN 0 AND 2000000000),
    quantity        integer     NOT NULL CONSTRAINT order_items_quantity_check CHECK (quantity BETWEEN 1 AND 999),
    -- 단가와 수량의 어긋남을 구조로 없앤다. 21.4억을 넘으면 22003 으로 저장되지 않는다(fail closed). 앱이 그 전에 422 다(C-2)
    line_amount     integer     GENERATED ALWAYS AS (unit_price * quantity) STORED,
    -- 배분된 할인 스냅샷(FR-626, C-18). 생성 열을 참조하지 않고 같은 식을 bigint 로 쓴다
    discount_amount integer     NOT NULL CONSTRAINT order_items_discount_check
                                CHECK (discount_amount >= 0 AND discount_amount::bigint <= unit_price::bigint * quantity),
    created_at      timestamptz NOT NULL DEFAULT now()
);
-- 상품 지우기의 RESTRICT 검사가 쓴다(상품 하나에 조합 최대 2,000 — 색인이 없으면 조합마다 표를 훑는다)
CREATE INDEX order_items_product_idx ON order_items (product_id);
CREATE INDEX order_items_variant_idx ON order_items (variant_id);

CREATE TABLE terms (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    -- 고객이 그대로 읽는 이름(예: 이용약관). 허용 목록이 없다 — 코드가 종류로 분기하지 않는다(원문 19 A-207)
    kind         text        NOT NULL CHECK (length(kind) BETWEEN 1 AND 50),
    version      text        NOT NULL CHECK (length(version) BETWEEN 1 AND 20),
    -- 평문(원문 50). 화면은 글자로만 그린다
    body         text        NOT NULL CHECK (length(body) BETWEEN 1 AND 20000),
    effective_at timestamptz NOT NULL,
    is_required  boolean     NOT NULL,
    -- 폐기 시각(NULL = 살아 있음). 잘못 넣은 버전·종류를 시행 중에서 빼는 유일한 길이다 — SQL 로만, 관리 화면은 후속(R-11)
    retired_at   timestamptz,
    -- updated_at 이 없다 — 개정은 새 행이다(아래 트리거)
    created_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT terms_kind_version_key UNIQUE (kind, version),
    -- 시행 시각이 같은 버전이 둘이면 「시행 중」이 정해지지 않는다(원문 00023). 시행 중 질의도 이 색인을 쓴다
    CONSTRAINT terms_kind_effective_key UNIQUE (kind, effective_at),
    -- 소급 시행 금지(원문 50)
    CONSTRAINT terms_no_backdate CHECK (effective_at >= created_at)
);

CREATE TABLE order_agreements (
    order_id  uuid        NOT NULL CONSTRAINT order_agreements_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    -- 본문을 복사하지 않는다 — terms 행은 고칠 수 없고 RESTRICT 가 지우기를 막는다(원문 30)
    terms_id  uuid        NOT NULL CONSTRAINT order_agreements_terms_fkey REFERENCES terms(id) ON DELETE RESTRICT,
    agreed_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (order_id, terms_id)
);

-- 돈·동의 기록은 지우지 않는다(원문 30 「돈·재고 불변식」 — RESTRICT 만으로는 자식이 없는 행을 막지 못했다, 원문 00023).
-- 한계(V3 와 같다): 표 소유자는 DROP TRIGGER 할 수 있다 — 우리 코드의 사고를 막는다. TRUNCATE 는 막지 않는다(C-5).
-- 이 표들의 FK 는 모두 RESTRICT 라 FK 동작이 내부 UPDATE 를 내지 않는다 — V3__admin_shell 의 WHEN(SET NULL 통과)이 여기에는 필요 없다.
CREATE FUNCTION commerce_refuse_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION '% 행은 % 할 수 없습니다', TG_TABLE_NAME, TG_OP;
END;
$$;
CREATE TRIGGER orders_no_delete BEFORE DELETE ON orders FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
-- id·번호·주인·금액은 한 번 정해지면 그대로다(id 는 이후 단계의 FK 가 가리킨다). 목록 칸이 SET 에 있으면 값이 같아도 거부한다.
-- 상태·updated_at 과 이후 단계가 더하는 칸(delivered_at 등)은 목록 밖이다(원문 operation_logs_no_update_cols 꼴)
CREATE TRIGGER orders_no_update_cols
    BEFORE UPDATE OF id, order_no, user_id, subtotal_amount, discount_amount, shipping_fee, total_amount, created_at ON orders
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER order_items_no_delete BEFORE DELETE ON order_items FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
-- id·스냅샷·created_at 은 주문 때 값이다(FR-612). 이후 단계의 정산 칸(settled_quantity, 3-G)은 목록 밖이다
CREATE TRIGGER order_items_no_update_cols
    BEFORE UPDATE OF id, order_id, product_id, variant_id, product_name, option_label, sku, unit_price, quantity, discount_amount,
    created_at ON order_items FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
-- 동의는 어느 칸도 바뀌지 않는다 — terms_id 가 바뀌면 동의 이력이 거짓이 된다
CREATE TRIGGER order_agreements_no_change BEFORE UPDATE OR DELETE ON order_agreements
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
-- 배포된 약관은 고치지 않고 지우지 않는다 — 동의 이력이 가리키는 본문이 바뀌면 이력이 거짓이 된다(원문 50).
-- 바뀌는 것은 retired_at 의 NULL → 값 한 번뿐이다(C-20)
CREATE TRIGGER terms_no_delete BEFORE DELETE ON terms FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER terms_no_update_cols
    BEFORE UPDATE OF id, kind, version, body, effective_at, is_required, created_at ON terms
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER terms_retire_once BEFORE UPDATE ON terms
    FOR EACH ROW WHEN (OLD.retired_at IS NOT NULL OR NEW.retired_at IS NULL) EXECUTE FUNCTION commerce_refuse_change();
