-- Phase 3-H1: 반품(원문 30 returns·return_items, refunds.return_id). 교환 칸·payments·shipments 의 return_id 는 3-H2(V29)
CREATE TABLE returns (
    id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id      uuid        NOT NULL CONSTRAINT returns_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    -- 값은 둘 다 지금 둔다(V24 payments.kind 선례). 교환 상태·칸·짝 CHECK 는 3-H2
    kind          text        NOT NULL DEFAULT 'return' CONSTRAINT returns_kind_check CHECK (kind IN ('return', 'exchange')),
    -- settled = 환불 행을 만들었다. 돈의 결과는 그 환불 행이다(PH-5)
    status        text        NOT NULL DEFAULT 'requested'
                              CONSTRAINT returns_status_check CHECK (status IN ('requested', 'collected', 'settled', 'rejected')),
    reason        text        NOT NULL CONSTRAINT returns_reason_check CHECK (length(reason) BETWEEN 1 AND 500),
    reject_reason text        CONSTRAINT returns_reject_reason_check CHECK (length(reject_reason) BETWEEN 1 AND 500),
    -- 수거 확인이 정하고 A-512 를 옮겨 적는다. 정산은 이 셋만 읽는다(PH-6)
    fault         text        CONSTRAINT returns_fault_check CHECK (fault IN ('buyer', 'seller')),
    fee_policy    text        CONSTRAINT returns_fee_policy_check CHECK (fee_policy IN ('deduct', 'separate')),
    fee_amount    integer     CONSTRAINT returns_fee_amount_check CHECK (fee_amount BETWEEN 0 AND 2000000000),
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT returns_snapshot_check CHECK ((status IN ('collected', 'settled'))
        = (fault IS NOT NULL AND fee_policy IS NOT NULL AND fee_amount IS NOT NULL)),
    CONSTRAINT returns_seller_fee_check CHECK (fault IS DISTINCT FROM 'seller' OR fee_amount = 0),
    CONSTRAINT returns_rejected_check CHECK ((status = 'rejected') = (reject_reason IS NOT NULL))
);
-- 주문당 열린 반품 하나(PH-2). 주문 잠금이 먼저 막고 이것은 둑이다
CREATE UNIQUE INDEX returns_order_open_key ON returns (order_id) WHERE status IN ('requested', 'collected');
CREATE INDEX returns_order_idx ON returns (order_id);

CREATE TABLE return_items (
    return_id     uuid    NOT NULL CONSTRAINT return_items_return_fkey REFERENCES returns(id) ON DELETE RESTRICT,
    order_item_id uuid    NOT NULL CONSTRAINT return_items_item_fkey REFERENCES order_items(id) ON DELETE RESTRICT,
    quantity      integer NOT NULL CONSTRAINT return_items_quantity_check CHECK (quantity BETWEEN 1 AND 999),
    PRIMARY KEY (return_id, order_item_id)
);

-- 반품 환불(PH-8·9). 0원은 cancel 만 막는다 — 반품 0원은 zero 로 닫혀 종료 판정을 지난다
ALTER TABLE refunds ADD COLUMN return_id uuid CONSTRAINT refunds_return_fkey REFERENCES returns(id) ON DELETE RESTRICT;
ALTER TABLE refunds DROP CONSTRAINT refunds_kind_check;
ALTER TABLE refunds ADD CONSTRAINT refunds_kind_check CHECK (kind IN ('cancel', 'partial', 'return'));
ALTER TABLE refunds DROP CONSTRAINT refunds_cancel_amount_check;
ALTER TABLE refunds ADD CONSTRAINT refunds_cancel_amount_check CHECK (amount > 0 OR kind <> 'cancel');
ALTER TABLE refunds ADD CONSTRAINT refunds_return_pair_check CHECK ((kind = 'return') = (return_id IS NOT NULL));
-- 반품 하나에 환불 하나. 정산의 비교-교환이 먼저 막는다
CREATE UNIQUE INDEX refunds_return_key ON refunds (return_id) WHERE return_id IS NOT NULL;
DROP TRIGGER refunds_no_update_cols ON refunds;
CREATE TRIGGER refunds_no_update_cols
    BEFORE UPDATE OF id, order_id, payment_id, kind, requester, amount, reason, request_key, created_at, return_id ON refunds
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();

-- 지우지 않는다. 끝난 건은 그대로, 스냅샷은 수거 확인에서 한 번만 적는다. 함수는 V23 의 것이다. TRUNCATE 는 막지 않는다(시험 정리)
CREATE TRIGGER returns_no_delete BEFORE DELETE ON returns FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER returns_no_update_cols BEFORE UPDATE OF id, order_id, kind, reason, created_at ON returns
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER returns_snapshot BEFORE UPDATE OF fault, fee_policy, fee_amount ON returns
    FOR EACH ROW WHEN (OLD.status <> 'requested') EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER returns_final BEFORE UPDATE ON returns
    FOR EACH ROW WHEN (OLD.status IN ('settled', 'rejected')) EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER return_items_no_change BEFORE UPDATE OR DELETE ON return_items
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();

-- 원문 D15 2.5: operator 전역. CQ15 (가)
INSERT INTO permissions (key, description) VALUES ('order.return', '반품을 수거 확인·거부·정산한다');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key = 'order.return';
