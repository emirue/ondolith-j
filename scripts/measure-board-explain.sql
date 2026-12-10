-- Phase 2 끝 측정의 EXPLAIN — 하네스가 게시판 프로필(board·board-q·search-wide) 부하 뒤에 돌려 explain.txt 로 남긴다. 판정에 쓰지 않는다.
-- 문장은 코어 c6af9d0 이 보낸 그대로다(DB 를 log_min_duration_statement=0 으로 띄워 기록에서 옮김). 바인드는 익명($1 NULL, $2 false).
-- 코어의 문장이 바뀌면 같은 방법으로 다시 옮긴다. 앞 문장: 게시판 목록 1쪽(건수·쪽), 게시판 안 q(건수·쪽), 통합 검색(건수·쪽).
PREPARE list_count AS WITH actor AS MATERIALIZED (SELECT $1::uuid AS uid, $2::boolean AS su), bd AS MATERIALIZED (SELECT b.id, b.slug, b.name, b.per_page, b.allow_secret, b.allow_comments, b.allow_attachments, (a.su OR EXISTS (
	   SELECT 1 FROM role_permissions rp
	   JOIN roles r ON r.id = rp.role_id
	   JOIN permissions pm ON pm.id = rp.permission_id
	   WHERE pm.key = 'post.read_secret'
	     AND (rp.board_id IS NULL OR rp.board_id = b.id)
	     AND (r.key = 'anonymous'
	          OR (a.uid IS NOT NULL AND (r.key = 'member'
	              OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
	     AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(ARRAY['post.read', 'post.write', 'comment.write']::text[])))) AS read_secret FROM boards b CROSS JOIN actor a WHERE b.slug = $3 AND (a.su OR EXISTS (
	   SELECT 1 FROM role_permissions rp
	   JOIN roles r ON r.id = rp.role_id
	   JOIN permissions pm ON pm.id = rp.permission_id
	   WHERE pm.key = 'post.read'
	     AND (rp.board_id IS NULL OR rp.board_id = b.id)
	     AND (r.key = 'anonymous'
	          OR (a.uid IS NOT NULL AND (r.key = 'member'
	              OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
	     AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(ARRAY['post.read', 'post.write', 'comment.write']::text[]))))) SELECT count(*) FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a WHERE p.status = 'published' AND (NOT p.is_secret OR p.author_id = a.uid OR bd.read_secret);
PREPARE list_page AS WITH actor AS MATERIALIZED (SELECT $1::uuid AS uid, $2::boolean AS su), bd AS MATERIALIZED (SELECT b.id, b.slug, b.name, b.per_page, b.allow_secret, b.allow_comments, b.allow_attachments, (a.su OR EXISTS (
	   SELECT 1 FROM role_permissions rp
	   JOIN roles r ON r.id = rp.role_id
	   JOIN permissions pm ON pm.id = rp.permission_id
	   WHERE pm.key = 'post.read_secret'
	     AND (rp.board_id IS NULL OR rp.board_id = b.id)
	     AND (r.key = 'anonymous'
	          OR (a.uid IS NOT NULL AND (r.key = 'member'
	              OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
	     AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(ARRAY['post.read', 'post.write', 'comment.write']::text[])))) AS read_secret FROM boards b CROSS JOIN actor a WHERE b.slug = $3 AND (a.su OR EXISTS (
	   SELECT 1 FROM role_permissions rp
	   JOIN roles r ON r.id = rp.role_id
	   JOIN permissions pm ON pm.id = rp.permission_id
	   WHERE pm.key = 'post.read'
	     AND (rp.board_id IS NULL OR rp.board_id = b.id)
	     AND (r.key = 'anonymous'
	          OR (a.uid IS NOT NULL AND (r.key = 'member'
	              OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
	     AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(ARRAY['post.read', 'post.write', 'comment.write']::text[]))))) SELECT p.id, p.title, NULLIF(u.display_name, '') AS author_name, p.created_at, p.view_count, p.is_pinned, p.is_secret, COALESCE((SELECT jsonb_object_agg(f.key, p.custom_fields -> f.key) FROM board_fields f WHERE f.board_id = p.board_id AND f.show_in_list AND p.custom_fields -> f.key IS NOT NULL), '{}') AS fields, (SELECT count(*) FROM comments c WHERE c.post_id = p.id AND c.deleted_at IS NULL) AS comment_count, CASE WHEN m.thumb_mime IS NOT NULL THEN m.id END AS cover, EXISTS (SELECT 1 FROM attachments t WHERE t.post_id = p.id) AS has_attachments FROM (SELECT p.id FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a WHERE p.status = 'published' AND (NOT p.is_secret OR p.author_id = a.uid OR bd.read_secret) ORDER BY p.is_pinned DESC, p.created_at DESC, p.id DESC LIMIT $4 OFFSET $5) k JOIN posts p ON p.id = k.id LEFT JOIN users u ON u.id = p.author_id LEFT JOIN media m ON m.id = p.cover_media_id ORDER BY p.is_pinned DESC, p.created_at DESC, p.id DESC;
PREPARE q_count AS WITH actor AS MATERIALIZED (SELECT $1::uuid AS uid, $2::boolean AS su), bd AS MATERIALIZED (SELECT b.id, b.slug, b.name, b.per_page, b.allow_secret, b.allow_comments, b.allow_attachments, (a.su OR EXISTS (
	   SELECT 1 FROM role_permissions rp
	   JOIN roles r ON r.id = rp.role_id
	   JOIN permissions pm ON pm.id = rp.permission_id
	   WHERE pm.key = 'post.read_secret'
	     AND (rp.board_id IS NULL OR rp.board_id = b.id)
	     AND (r.key = 'anonymous'
	          OR (a.uid IS NOT NULL AND (r.key = 'member'
	              OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
	     AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(ARRAY['post.read', 'post.write', 'comment.write']::text[])))) AS read_secret FROM boards b CROSS JOIN actor a WHERE b.slug = $3 AND (a.su OR EXISTS (
	   SELECT 1 FROM role_permissions rp
	   JOIN roles r ON r.id = rp.role_id
	   JOIN permissions pm ON pm.id = rp.permission_id
	   WHERE pm.key = 'post.read'
	     AND (rp.board_id IS NULL OR rp.board_id = b.id)
	     AND (r.key = 'anonymous'
	          OR (a.uid IS NOT NULL AND (r.key = 'member'
	              OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
	     AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(ARRAY['post.read', 'post.write', 'comment.write']::text[]))))) SELECT count(*) FROM (SELECT 1 FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a WHERE p.status = 'published' AND (NOT p.is_secret OR p.author_id = a.uid OR bd.read_secret) AND p.search_vector @@ to_tsquery('simple', $4) LIMIT 10001) k;
PREPARE q_page AS WITH actor AS MATERIALIZED (SELECT $1::uuid AS uid, $2::boolean AS su), bd AS MATERIALIZED (SELECT b.id, b.slug, b.name, b.per_page, b.allow_secret, b.allow_comments, b.allow_attachments, (a.su OR EXISTS (
	   SELECT 1 FROM role_permissions rp
	   JOIN roles r ON r.id = rp.role_id
	   JOIN permissions pm ON pm.id = rp.permission_id
	   WHERE pm.key = 'post.read_secret'
	     AND (rp.board_id IS NULL OR rp.board_id = b.id)
	     AND (r.key = 'anonymous'
	          OR (a.uid IS NOT NULL AND (r.key = 'member'
	              OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
	     AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(ARRAY['post.read', 'post.write', 'comment.write']::text[])))) AS read_secret FROM boards b CROSS JOIN actor a WHERE b.slug = $3 AND (a.su OR EXISTS (
	   SELECT 1 FROM role_permissions rp
	   JOIN roles r ON r.id = rp.role_id
	   JOIN permissions pm ON pm.id = rp.permission_id
	   WHERE pm.key = 'post.read'
	     AND (rp.board_id IS NULL OR rp.board_id = b.id)
	     AND (r.key = 'anonymous'
	          OR (a.uid IS NOT NULL AND (r.key = 'member'
	              OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
	     AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(ARRAY['post.read', 'post.write', 'comment.write']::text[]))))) SELECT p.id, p.title, NULLIF(u.display_name, '') AS author_name, p.created_at, p.view_count, p.is_pinned, p.is_secret, COALESCE((SELECT jsonb_object_agg(f.key, p.custom_fields -> f.key) FROM board_fields f WHERE f.board_id = p.board_id AND f.show_in_list AND p.custom_fields -> f.key IS NOT NULL), '{}') AS fields, (SELECT count(*) FROM comments c WHERE c.post_id = p.id AND c.deleted_at IS NULL) AS comment_count, CASE WHEN m.thumb_mime IS NOT NULL THEN m.id END AS cover, EXISTS (SELECT 1 FROM attachments t WHERE t.post_id = p.id) AS has_attachments FROM (SELECT p.id FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a WHERE p.status = 'published' AND (NOT p.is_secret OR p.author_id = a.uid OR bd.read_secret) AND p.search_vector @@ to_tsquery('simple', $4) ORDER BY p.is_pinned DESC, p.created_at DESC, p.id DESC LIMIT $5 OFFSET $6) k JOIN posts p ON p.id = k.id LEFT JOIN users u ON u.id = p.author_id LEFT JOIN media m ON m.id = p.cover_media_id ORDER BY p.is_pinned DESC, p.created_at DESC, p.id DESC;
PREPARE search_count AS WITH actor AS MATERIALIZED (SELECT $1::uuid AS uid, $2::boolean AS su), bd AS MATERIALIZED (SELECT b.id, b.slug, b.name, b.per_page, b.allow_secret, b.allow_comments, b.allow_attachments, (a.su OR EXISTS (
	   SELECT 1 FROM role_permissions rp
	   JOIN roles r ON r.id = rp.role_id
	   JOIN permissions pm ON pm.id = rp.permission_id
	   WHERE pm.key = 'post.read_secret'
	     AND (rp.board_id IS NULL OR rp.board_id = b.id)
	     AND (r.key = 'anonymous'
	          OR (a.uid IS NOT NULL AND (r.key = 'member'
	              OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
	     AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(ARRAY['post.read', 'post.write', 'comment.write']::text[])))) AS read_secret FROM boards b CROSS JOIN actor a WHERE TRUE AND (a.su OR EXISTS (
	   SELECT 1 FROM role_permissions rp
	   JOIN roles r ON r.id = rp.role_id
	   JOIN permissions pm ON pm.id = rp.permission_id
	   WHERE pm.key = 'post.read'
	     AND (rp.board_id IS NULL OR rp.board_id = b.id)
	     AND (r.key = 'anonymous'
	          OR (a.uid IS NOT NULL AND (r.key = 'member'
	              OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
	     AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(ARRAY['post.read', 'post.write', 'comment.write']::text[]))))) SELECT count(*) FROM (SELECT 1 FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a WHERE p.status = 'published' AND (NOT p.is_secret OR p.author_id = a.uid OR bd.read_secret) AND p.search_vector @@ to_tsquery('simple', $3) LIMIT 10001) k;
PREPARE search_page AS WITH actor AS MATERIALIZED (SELECT $1::uuid AS uid, $2::boolean AS su), bd AS MATERIALIZED (SELECT b.id, b.slug, b.name, b.per_page, b.allow_secret, b.allow_comments, b.allow_attachments, (a.su OR EXISTS (
	   SELECT 1 FROM role_permissions rp
	   JOIN roles r ON r.id = rp.role_id
	   JOIN permissions pm ON pm.id = rp.permission_id
	   WHERE pm.key = 'post.read_secret'
	     AND (rp.board_id IS NULL OR rp.board_id = b.id)
	     AND (r.key = 'anonymous'
	          OR (a.uid IS NOT NULL AND (r.key = 'member'
	              OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
	     AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(ARRAY['post.read', 'post.write', 'comment.write']::text[])))) AS read_secret FROM boards b CROSS JOIN actor a WHERE TRUE AND (a.su OR EXISTS (
	   SELECT 1 FROM role_permissions rp
	   JOIN roles r ON r.id = rp.role_id
	   JOIN permissions pm ON pm.id = rp.permission_id
	   WHERE pm.key = 'post.read'
	     AND (rp.board_id IS NULL OR rp.board_id = b.id)
	     AND (r.key = 'anonymous'
	          OR (a.uid IS NOT NULL AND (r.key = 'member'
	              OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
	     AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(ARRAY['post.read', 'post.write', 'comment.write']::text[]))))) SELECT bd.slug, bd.name, p.id, p.title, left(p.body, 150) AS snippet, NULLIF(u.display_name, '') AS author_name, p.created_at FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a LEFT JOIN users u ON u.id = p.author_id WHERE p.status = 'published' AND (NOT p.is_secret OR p.author_id = a.uid OR bd.read_secret) AND p.search_vector @@ to_tsquery('simple', $3) ORDER BY p.created_at DESC, p.id DESC LIMIT $4 OFFSET $5;
\echo == 목록 1쪽: 건수, 쪽
EXPLAIN (ANALYZE, BUFFERS) EXECUTE list_count(NULL, false, 'measure-board');
EXPLAIN (ANALYZE, BUFFERS) EXECUTE list_page(NULL, false, 'measure-board', 20, 0);
\echo == 게시판 안 q=게시: 건수, 쪽
EXPLAIN (ANALYZE, BUFFERS) EXECUTE q_count(NULL, false, 'measure-board', '''게시'':*');
EXPLAIN (ANALYZE, BUFFERS) EXECUTE q_page(NULL, false, 'measure-board', '''게시'':*', 20, 0);
\echo == 통합 검색 q=a: 건수, 쪽
EXPLAIN (ANALYZE, BUFFERS) EXECUTE search_count(NULL, false, '''a'':*');
EXPLAIN (ANALYZE, BUFFERS) EXECUTE search_page(NULL, false, '''a'':*', 20, 0);
\echo == 통합 검색 q=a b c d e f g h i j: 건수, 쪽
EXPLAIN (ANALYZE, BUFFERS) EXECUTE search_count(NULL, false, '''a'':* & ''b'':* & ''c'':* & ''d'':* & ''e'':* & ''f'':* & ''g'':* & ''h'':* & ''i'':* & ''j'':*');
EXPLAIN (ANALYZE, BUFFERS) EXECUTE search_page(NULL, false, '''a'':* & ''b'':* & ''c'':* & ''d'':* & ''e'':* & ''f'':* & ''g'':* & ''h'':* & ''i'':* & ''j'':*', 20, 0);
\echo == 통합 검색 q=2026-1(구절 '2026' <-> '-1':*): 건수, 쪽
EXPLAIN (ANALYZE, BUFFERS) EXECUTE search_count(NULL, false, '''2026-1'':*');
EXPLAIN (ANALYZE, BUFFERS) EXECUTE search_page(NULL, false, '''2026-1'':*', 20, 0);
