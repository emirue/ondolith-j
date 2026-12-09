-- Phase 2-E1: 갤러리 목록 모양, 썸네일 형식, 글의 표지(스펙 docs/superpowers/specs/2026-12-07-phase2-boards-design.md 6.2, 원문 30 「media」·「posts」).
-- thumb_mime 이 NULL 이면 썸네일 없는 옛 사진이다(V17 전에 올린 사진 — 채우지 않는다). 썸네일 파일은 stored_path 옆의 stored_path + "-thumb" 이다(원문 30).
-- cover_media_id 는 글 저장 때 정화된 본문의 첫 사진으로 정한다. 그 사진 행이 지워지면 NULL 이 되고 글은 남는다.
ALTER TABLE boards ADD COLUMN list_style text NOT NULL DEFAULT 'list' CHECK (list_style IN ('list', 'gallery'));
ALTER TABLE media  ADD COLUMN thumb_mime text CHECK (thumb_mime IN ('image/jpeg', 'image/png'));
ALTER TABLE posts  ADD COLUMN cover_media_id uuid REFERENCES media(id) ON DELETE SET NULL;
CREATE INDEX posts_cover_media_id_idx ON posts (cover_media_id) WHERE cover_media_id IS NOT NULL;
