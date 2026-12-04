-- Phase 1-D2: 페이지 모양(1-D 스펙 4절, FR-404). CHECK 는 칸 형식뿐이다 — 허용 목록(default·wide·centered)은 코드가 정한다
-- (모양이 늘 때마다 마이그레이션이 필요하지 않게). 기존 행은 default 가 된다.
ALTER TABLE pages ADD COLUMN template text NOT NULL DEFAULT 'default' CHECK (template ~ '^[a-z][a-z0-9_]{0,31}$');
