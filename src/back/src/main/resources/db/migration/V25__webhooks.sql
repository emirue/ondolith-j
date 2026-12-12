-- Phase 3-E: 웹훅 수신 이력(원문 30 webhook_events). 서명이 맞고 우리 결제와 맞은 알림만 들어온다(PE-6·8)
CREATE TABLE webhook_events (
    id          uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    pg          text        NOT NULL CONSTRAINT webhook_events_pg_check CHECK (pg ~ '^[a-z][a-z0-9_]{0,31}$'),
    -- 중복 판정 키. 토스 결제·입금 알림에는 eventId 가 없어 어댑터가 본문에서 만든다(PE-7)
    event_id    text        NOT NULL CONSTRAINT webhook_events_event_id_check CHECK (length(event_id) BETWEEN 1 AND 300),
    event_type  text        NOT NULL CONSTRAINT webhook_events_event_type_check CHECK (length(event_type) BETWEEN 1 AND 64),
    order_id    uuid        NOT NULL CONSTRAINT webhook_events_order_fkey REFERENCES orders(id) ON DELETE RESTRICT,
    payment_id  uuid        NOT NULL CONSTRAINT webhook_events_payment_fkey REFERENCES payments(id) ON DELETE RESTRICT,
    -- received = 기록됨·처리 전(재시도 중 포함). 프로세스가 죽거나 큐가 넘치면 남는다 — A-603 맨 위, 다음 기동이 다시 넣는다(R-19)
    status      text        NOT NULL DEFAULT 'received'
                            CONSTRAINT webhook_events_status_check CHECK (status IN ('received', 'done', 'failed')),
    -- 처리 결과 낱말. 예외 메시지를 싣지 않는다(결제 키가 섞일 수 있다)
    outcome     text        CONSTRAINT webhook_events_outcome_check CHECK (outcome ~ '^[a-z_]{1,32}$'),
    -- 가린 본문(PD-20). 크기는 요청 필터가 64 KiB 로 묶는다
    payload     jsonb       NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT webhook_events_outcome_status_check CHECK ((status = 'received') = (outcome IS NULL))
);
-- 재전송 멱등(FR-610). 복합인 이유: 두 PG 가 같은 ID 를 쓰면 단일 칼럼은 정상 이벤트를 버린다(원문 00013)
CREATE UNIQUE INDEX webhook_events_pg_event_key ON webhook_events (pg, event_id);
-- A-603 맨 위
CREATE INDEX webhook_events_received_idx ON webhook_events (created_at) WHERE status = 'received';
CREATE INDEX webhook_events_created_idx ON webhook_events (created_at);
-- A-508 행의 「재시도까지 실패한 웹훅이 있다」 표지(R-19)
CREATE INDEX webhook_events_failed_idx ON webhook_events (payment_id) WHERE status = 'failed';
-- A-508 이 결과 불명을 기간과 무관하게 맨 앞에 두고, 입금 기한이 고른다
CREATE INDEX payments_pending_idx ON payments (status, created_at) WHERE status = 'pending';

-- 수신 이력은 지우지도 고치지도 않는다. 상태는 received 에서 한 번만 바뀐다. 함수는 V23 의 것이다. TRUNCATE 는 막지 않는다(시험 정리)
CREATE TRIGGER webhook_events_no_delete BEFORE DELETE ON webhook_events FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER webhook_events_no_update_cols
    BEFORE UPDATE OF id, pg, event_id, event_type, order_id, payment_id, payload, created_at ON webhook_events
    FOR EACH ROW EXECUTE FUNCTION commerce_refuse_change();
CREATE TRIGGER webhook_events_final
    BEFORE UPDATE OF status, outcome ON webhook_events
    FOR EACH ROW WHEN (OLD.status <> 'received') EXECUTE FUNCTION commerce_refuse_change();

-- 원문 D15 2.5: operator 전역. CQ15 (가) — 처음 쓰는 단계가 심는다(order.update 의 A-506 쪽 뜻은 3-F)
INSERT INTO permissions (key, description) VALUES
    ('payment.view', '결제 목록·웹훅 이력을 본다'),
    ('order.update', '주문 상태를 바꾼다(3-E 는 결제 목록의 PG 결과로 반영)');
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r, permissions p WHERE r.key = 'operator' AND p.key IN ('payment.view', 'order.update');
