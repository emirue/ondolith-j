-- Phase 3-F: 배송완료 시각·송장(원문 30 orders.delivered_at·shipments). 상태 CHECK 는 V23 의 16개 그대로다(PF-25).
-- A-506 의 in_transit → delivered 만 적는다(PF-14). 자동 구매확정과 3-H 반품 기간의 기준 시각이다
ALTER TABLE orders ADD COLUMN delivered_at timestamptz;
-- 자동 구매확정이 고른다(원문 30 — GAP-20 이 「아직 없는 잡의 것」이라 한 색인)
CREATE INDEX orders_delivered_idx ON orders (delivered_at) WHERE status = 'delivered';
-- A-504 의 상태 없는 목록·기간(원문 00023 orders_created_idx)
CREATE INDEX orders_created_idx ON orders (created_at, id);

CREATE TABLE shipments (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    -- UNIQUE 를 걸지 않는다 — 교환 재발송(3-H)이 같은 주문에 둘째 행을 만든다(원문 30)
    order_id    uuid        NOT NULL CONSTRAINT shipments_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    -- 값은 둘 다 지금 둔다(V24 payments.kind 와 같은 이유). return_id·짝 CHECK·교환 부분 UNIQUE 는 3-H 가 returns 와 함께 더한다
    kind        text        NOT NULL DEFAULT 'initial' CONSTRAINT shipments_kind_check CHECK (kind IN ('initial', 'exchange')),
    -- 목록은 코드(Carrier)가 정한다. DB 는 꼴만 — 택배사를 늘려도 마이그레이션이 없다
    carrier     text        NOT NULL CONSTRAINT shipments_carrier_check CHECK (carrier ~ '^[a-z][a-z0-9_]{0,31}$'),
    -- 서버가 조회 주소를 만들므로 글자를 좁힌다(PF-11). 상한 64 는 원문 30
    tracking_no text        NOT NULL CONSTRAINT shipments_tracking_no_check CHECK (tracking_no ~ '^[0-9A-Za-z-]{1,64}$'),
    -- 첫 입력의 서버 시각. 받지 않고 고치지 않는다(PF-11)
    shipped_at  timestamptz NOT NULL DEFAULT now(),
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now()
);
-- 최초 발송은 주문당 하나(원문 30). A-510 은 주문 행 잠금 뒤라 이 둑에 닿지 않는다
CREATE UNIQUE INDEX shipments_order_initial_key ON shipments (order_id) WHERE kind = 'initial';
-- P-502·A-505 가 주문의 송장을 읽는다(부분 색인은 kind 술어 없는 질의에 쓰이지 않는다)
CREATE INDEX shipments_order_idx ON shipments (order_id);

-- 송장은 지우지 않는다. 고칠 수 있는 것은 택배사·송장번호·updated_at 뿐이다. 함수는 V23 의 것이다. TRUNCATE 는 막지 않는다(시험 정리)
CREATE TRIGGER shipments_no_delete BEFORE DELETE ON shipments FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER shipments_no_update_cols
    BEFORE UPDATE OF id, order_id, kind, shipped_at, created_at ON shipments
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();

-- 원문 D15 2.5: operator 전역. CQ15 (가) — order.update 는 V25 가 이미 심었다(설명만 고친다)
INSERT INTO permissions (key, description) VALUES ('order.view', '주문 목록·상세를 본다');
UPDATE permissions SET description = '주문 상태를 바꾸고 송장을 입력한다(결제 목록의 PG 결과로 반영 포함)' WHERE key = 'order.update';
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key = 'order.view';
