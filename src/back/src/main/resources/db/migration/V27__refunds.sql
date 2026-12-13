-- Phase 3-G: 취소·부분 환불(원문 30 refunds·refund_items·payments.refunded_amount·order_items.settled_quantity).
-- 새 두 칸은 V24 payments_no_update_cols·payments_final, V23 order_items_no_update_cols 목록 밖이다(PG-29).
-- 선점액(requested·sent·done 의 합) — 「나간 돈」이 아니다. 더하고 빼기만 한다(PG-8)
ALTER TABLE payments ADD COLUMN refunded_amount integer NOT NULL DEFAULT 0
    CONSTRAINT payments_refunded_check CHECK (refunded_amount BETWEEN 0 AND amount);
-- 선점은 승인된 주문결제에만(교환차액 환불은 3-H). payments_final 이 approved 를 고정하므로 깨지지 않는다
ALTER TABLE payments ADD CONSTRAINT payments_refund_approved_check
    CHECK (refunded_amount = 0 OR (status = 'approved' AND kind = 'order'));
ALTER TABLE order_items ADD COLUMN settled_quantity integer NOT NULL DEFAULT 0
    CONSTRAINT order_items_settled_check CHECK (settled_quantity BETWEEN 0 AND quantity);

CREATE TABLE refunds (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id      uuid        NOT NULL CONSTRAINT refunds_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    payment_id    uuid        NOT NULL CONSTRAINT refunds_payment_fkey REFERENCES payments(id) ON DELETE RESTRICT,
    -- cancel = 전체 취소(남은 전부 — 품목 행 없음), partial = 품목 환불. 3-H 가 return 을 더한다
    kind          text        NOT NULL CONSTRAINT refunds_kind_check CHECK (kind IN ('cancel', 'partial')),
    status        text        NOT NULL DEFAULT 'requested'
                              CONSTRAINT refunds_status_check CHECK (status IN ('requested', 'sent', 'done', 'rejected')),
    requester     text        NOT NULL CONSTRAINT refunds_requester_check CHECK (requester IN ('customer', 'admin')),
    -- 서버가 셈한 값(PG-7). 0원은 품목 환불에만(수량 정산 — PG-30)
    amount        integer     NOT NULL CONSTRAINT refunds_amount_check CHECK (amount BETWEEN 0 AND 2000000000),
    reason        text        NOT NULL DEFAULT '' CONSTRAINT refunds_reason_check CHECK (length(reason) <= 500),
    -- 요청 때의 사유를 덮어쓰지 않는다(원문은 덮어썼다 — R-8)
    reject_reason text        CONSTRAINT refunds_reject_reason_check CHECK (length(reject_reason) BETWEEN 1 AND 500),
    -- 화면이 만든 UUID v4. 주문·종류마다 하나(PG-3)
    request_key   text        NOT NULL CONSTRAINT refunds_request_key_check
                              CHECK (request_key ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    -- PG Idempotency-Key = refund-<id>-<attempt>. 새 키 조건(PG-5)에서만 오른다. 상한은 두지 않는다(넘침 500 을 만들지 않게)
    attempt       integer     NOT NULL DEFAULT 1 CONSTRAINT refunds_attempt_check CHECK (attempt >= 1),
    -- 이 시도의 선점 커밋 시각 — 14일 창·냉각 시간의 기준(PG-4·5)
    sent_at       timestamptz,
    -- 마지막 PG 코드(관리 화면만). NO_TRACE·NOT_APPLIED 는 우리가 붙인다. 원문 글자는 싣지 않는다
    pg_code       text        CONSTRAINT refunds_pg_code_check CHECK (length(pg_code) BETWEEN 1 AND 100),
    -- 취소 응답 원문(카드 칸·secret 을 가린 뒤 — PaymentController.mask)
    pg_response   jsonb,
    -- 어떻게 닫혔나(PG-2). direct 는 PG 를 지나지 않은 돈이라 대조 합 d 에서 뺀다
    done_via      text        CONSTRAINT refunds_done_via_check CHECK (done_via IN ('pg', 'lookup', 'manual', 'direct', 'zero')),
    done_at       timestamptz,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT refunds_order_kind_request_key UNIQUE (order_id, kind, request_key),
    CONSTRAINT refunds_cancel_amount_check CHECK (amount > 0 OR kind = 'partial'),
    CONSTRAINT refunds_sent_at_check CHECK (status <> 'sent' OR sent_at IS NOT NULL),
    CONSTRAINT refunds_done_at_check CHECK ((status = 'done') = (done_at IS NOT NULL)),
    CONSTRAINT refunds_done_via_pair_check CHECK ((status = 'done') = (done_via IS NOT NULL)),
    CONSTRAINT refunds_zero_check CHECK (done_via IS DISTINCT FROM 'zero' OR amount = 0),
    CONSTRAINT refunds_rejected_check CHECK ((status = 'rejected') = (reject_reason IS NOT NULL))
);
-- 결제당 보내는 중 하나 — PG 취소액과 우리 행의 대조가 하나로 정해진다(PG-6)
CREATE UNIQUE INDEX refunds_payment_sent_key ON refunds (payment_id) WHERE status = 'sent';
CREATE INDEX refunds_order_idx ON refunds (order_id);
CREATE INDEX refunds_payment_idx ON refunds (payment_id);

CREATE TABLE refund_items (
    refund_id     uuid        NOT NULL CONSTRAINT refund_items_refund_fkey REFERENCES refunds(id) ON DELETE RESTRICT,
    order_item_id uuid        NOT NULL CONSTRAINT refund_items_item_fkey REFERENCES order_items(id) ON DELETE RESTRICT,
    quantity      integer     NOT NULL CONSTRAINT refund_items_quantity_check CHECK (quantity BETWEEN 1 AND 999),
    -- 이 품목 몫의 금액(PG-7). 다음 건의 식이 살아 있는 합을 뺀다
    amount        integer     NOT NULL CONSTRAINT refund_items_amount_check CHECK (amount BETWEEN 0 AND 2000000000),
    created_at    timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (refund_id, order_item_id)
);

-- 돈 기록은 지우지 않는다. 고칠 수 있는 것은 상태·시도·시각·PG 칸뿐이고 끝난 건은 그대로다. 함수는 V23 의 것이다. TRUNCATE 는 막지 않는다(시험 정리)
CREATE TRIGGER refunds_no_delete BEFORE DELETE ON refunds FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER refunds_no_update_cols
    BEFORE UPDATE OF id, order_id, payment_id, kind, requester, amount, reason, request_key, created_at ON refunds
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER refunds_final BEFORE UPDATE ON refunds
    FOR EACH ROW WHEN (OLD.status IN ('done', 'rejected')) EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER refund_items_no_change BEFORE UPDATE OR DELETE ON refund_items
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();

-- 원문 D15 2.5: operator 전역. CQ15 (가)
INSERT INTO permissions (key, description) VALUES
    ('order.cancel', '배송 전 주문을 전체 취소하고 취소 경로의 환불을 다룬다'),
    ('order.refund', '환불을 접수·실행·거부한다');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key IN ('order.cancel', 'order.refund');
