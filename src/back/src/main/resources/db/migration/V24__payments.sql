-- Phase 3-D: 결제(원문 30 payments). 금액은 integer 정수 원(CQ6). 카드번호·유효기간·CVC 칸이 없다(DEC-3.7).
-- 칸은 3-D 가 쓰는 것만 — refunded_amount(3-G)·return_id(3-H)는 그 단계가 더한다(PD-17)
CREATE TABLE payments (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id     uuid        NOT NULL CONSTRAINT payments_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    -- 교환차액(3-H)의 짝 CHECK·부분 유니크는 그 단계가 더한다. 값은 지금 둘 다 둔다(3-C C-6 과 같은 이유)
    kind         text        NOT NULL DEFAULT 'order' CONSTRAINT payments_kind_check CHECK (kind IN ('order', 'exchange_diff')),
    -- pending = 선점·결과 불명·입금 대기. 끝난 결제(approved·failed)는 고치지 않는다(아래 트리거)
    status       text        NOT NULL DEFAULT 'pending' CONSTRAINT payments_status_check CHECK (status IN ('pending', 'approved', 'failed')),
    pg           text        NOT NULL CONSTRAINT payments_pg_check CHECK (pg ~ '^[a-z][a-z0-9_]{0,31}$'),
    -- PG 가 정한 값(토스 200자 이하). 비밀은 아니지만 로그에는 앞 네 글자만 쓴다
    payment_key  text        NOT NULL CONSTRAINT payments_payment_key_check CHECK (length(payment_key) BETWEEN 1 AND 200),
    -- 선점하는 INSERT 가 orders.total_amount 를 옮긴다(앱 값이 아니다). 0원 결제는 뜻이 없다(R-4)
    amount       integer     NOT NULL CONSTRAINT payments_amount_check CHECK (amount BETWEEN 1 AND 2000000000),
    -- 웹훅 대조용(원문 30). 공식은 50자 이하 — 길다고 기록이 실패하지 않게 넉넉히 둔다
    secret       text        CONSTRAINT payments_secret_check CHECK (length(secret) <= 200),
    -- PG 응답 원문. 카드 칸·secret 을 가린 뒤 넣는다(PD-20)
    raw_response jsonb,
    approved_at  timestamptz,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT payments_approved_at_check CHECK ((status = 'approved') = (approved_at IS NOT NULL))
);
-- 주문당 살아 있는 주문결제 하나(FR-608). 실패를 빼야 재결제가 열린다(원문 30). 선점의 ON CONFLICT 가 이 술어를 그대로 쓴다
CREATE UNIQUE INDEX payments_order_live_key ON payments (order_id) WHERE kind = 'order' AND status <> 'failed';
-- 같은 승인이 두 행이 되지 않는다. 실패 행도 센다 — 실패한 키로 다시 승인하지 않는다(원문 86 5.14)
CREATE UNIQUE INDEX payments_pg_key_key ON payments (pg, payment_key);
CREATE INDEX payments_order_idx ON payments (order_id);
-- 결제 준비의 상품 이름·만료의 재고 복원이 읽는다(3-C 독립 최종 검토 M-4)
CREATE INDEX order_items_order_idx ON order_items (order_id);
-- 결제대기 만료가 고른다(3-C C-17)
CREATE INDEX orders_status_created_idx ON orders (status, created_at);
-- 3-F 내 주문이 읽는다 — 3-C 독립 최종 검토 M-4 가 3-D 로 넘겼다(R-17)
CREATE INDEX orders_user_idx ON orders (user_id);

-- 돈 기록은 지우지 않는다(원문 30 00023). 함수는 V23 의 것이다. TRUNCATE 는 막지 않는다(3-C C-5 — 시험 정리)
CREATE TRIGGER payments_no_delete BEFORE DELETE ON payments FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER payments_no_update_cols
    BEFORE UPDATE OF id, order_id, kind, pg, payment_key, amount, created_at ON payments
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
-- 끝난 결제는 그대로다 — approved → failed 는 부분 유니크를 다시 열어 두 번째 결제를 받는다(이중 청구)
CREATE TRIGGER payments_final
    BEFORE UPDATE OF status, raw_response, secret, approved_at ON payments
    FOR EACH ROW WHEN (OLD.status <> 'pending') EXECUTE FUNCTION commerce_refuse_change();
