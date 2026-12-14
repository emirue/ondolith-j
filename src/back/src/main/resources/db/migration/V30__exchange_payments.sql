-- 교환 차액 결제(PX-12). 교환 건당 살아 있는 차액 결제 하나(FR-608, 원문 30). 선점의 ON CONFLICT 가 이 술어를 그대로 쓴다
ALTER TABLE payments ADD COLUMN return_id uuid CONSTRAINT payments_return_fkey REFERENCES returns(id) ON DELETE RESTRICT;
ALTER TABLE payments ADD CONSTRAINT payments_return_pair_check CHECK ((kind = 'exchange_diff') = (return_id IS NOT NULL));
CREATE UNIQUE INDEX payments_exchange_live_key ON payments (return_id) WHERE kind = 'exchange_diff' AND status <> 'failed';
DROP TRIGGER payments_no_update_cols ON payments;
CREATE TRIGGER payments_no_update_cols
    BEFORE UPDATE OF id, order_id, kind, pg, payment_key, amount, created_at, return_id ON payments
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
