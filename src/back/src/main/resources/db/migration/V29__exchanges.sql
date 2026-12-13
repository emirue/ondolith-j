-- Phase 3-H2: 교환·차액 결제(원문 30 returns 교환 칸, payments·shipments 의 return_id). 상태 CHECK·열린 색인은 V28 그대로(PX-6)
ALTER TABLE returns ADD COLUMN new_variant_id uuid CONSTRAINT returns_new_variant_fkey REFERENCES product_variants(id) ON DELETE RESTRICT;
-- 표시 스냅샷(FR-612). 조합의 옵션 글자를 나중에 고쳐도 이 건은 그대로
ALTER TABLE returns ADD COLUMN new_option_label text CONSTRAINT returns_new_option_label_check CHECK (length(new_option_label) <= 200);
-- P-512 가 셈해 한 번 적는다(PX-2·3). 양수 = 손님이 더 낸다
ALTER TABLE returns ADD COLUMN price_difference integer
    CONSTRAINT returns_price_difference_check CHECK (price_difference BETWEEN -2000000000 AND 2000000000);
ALTER TABLE returns ADD CONSTRAINT returns_exchange_check CHECK ((kind = 'exchange') = (new_variant_id IS NOT NULL)
    AND (kind = 'exchange') = (new_option_label IS NOT NULL) AND (kind = 'exchange') = (price_difference IS NOT NULL));
-- 교환에는 귀책·배송비 스냅샷이 없다(PX-7)
ALTER TABLE returns DROP CONSTRAINT returns_snapshot_check;
ALTER TABLE returns ADD CONSTRAINT returns_snapshot_check CHECK (CASE WHEN kind = 'return'
    THEN (status IN ('collected', 'settled')) = (fault IS NOT NULL AND fee_policy IS NOT NULL AND fee_amount IS NOT NULL)
    ELSE fault IS NULL AND fee_policy IS NULL AND fee_amount IS NULL END);
DROP TRIGGER returns_no_update_cols ON returns;
CREATE TRIGGER returns_no_update_cols
    BEFORE UPDATE OF id, order_id, kind, reason, created_at, new_variant_id, new_option_label, price_difference ON returns
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();

-- 교환 차액 환불(PX-9·10). 0원이면 만들지 않는다. 품목 행은 수량 0 — 3-G 불변식 settled = Σ quantity 가 그대로 선다
ALTER TABLE refunds DROP CONSTRAINT refunds_kind_check;
ALTER TABLE refunds ADD CONSTRAINT refunds_kind_check CHECK (kind IN ('cancel', 'partial', 'return', 'exchange'));
ALTER TABLE refunds DROP CONSTRAINT refunds_return_pair_check;
ALTER TABLE refunds ADD CONSTRAINT refunds_return_pair_check CHECK ((kind IN ('return', 'exchange')) = (return_id IS NOT NULL));
ALTER TABLE refunds DROP CONSTRAINT refunds_cancel_amount_check;
ALTER TABLE refunds ADD CONSTRAINT refunds_cancel_amount_check CHECK (amount > 0 OR kind IN ('partial', 'return'));
ALTER TABLE refund_items DROP CONSTRAINT refund_items_quantity_check;
ALTER TABLE refund_items ADD CONSTRAINT refund_items_quantity_check CHECK (quantity BETWEEN 0 AND 999);

-- 교환 재발송 송장(PX-14). 교환 건당 하나(원문 30)
ALTER TABLE shipments ADD COLUMN return_id uuid CONSTRAINT shipments_return_fkey REFERENCES returns(id) ON DELETE RESTRICT;
ALTER TABLE shipments ADD CONSTRAINT shipments_return_pair_check CHECK ((kind = 'exchange') = (return_id IS NOT NULL));
CREATE UNIQUE INDEX shipments_return_key ON shipments (return_id) WHERE return_id IS NOT NULL;
DROP TRIGGER shipments_no_update_cols ON shipments;
CREATE TRIGGER shipments_no_update_cols
    BEFORE UPDATE OF id, order_id, kind, shipped_at, created_at, return_id ON shipments
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
