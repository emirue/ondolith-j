-- 교환 보완 2(RX-3): 반품·환불 품목 가운데 교환 옵션 단위 수. 행 사이 조건(교환 수량·남은 수)은 앱이 품목 잠금 아래에서 본다(SP-5)
ALTER TABLE return_items ADD COLUMN exchanged_quantity integer NOT NULL DEFAULT 0;
ALTER TABLE return_items ADD CONSTRAINT return_items_exchanged_check CHECK (exchanged_quantity BETWEEN 0 AND quantity);
ALTER TABLE refund_items ADD COLUMN exchanged_quantity integer NOT NULL DEFAULT 0;
ALTER TABLE refund_items ADD CONSTRAINT refund_items_exchanged_check CHECK (exchanged_quantity BETWEEN 0 AND quantity);
