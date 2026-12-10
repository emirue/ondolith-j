-- Phase 2 끝 측정의 게시판 시드(가짜 값뿐). 하네스가 LOAD_PROFILE=board·board-q·search-wide 일 때 넣는다.
-- 공개 게시판 하나(익명 읽기 — public 프리셋의 행), 글 2,000(공지 5·비밀 40, 본문 약 1~2 KiB 한글·영문 낱말과 날짜 하나), 댓글 6,000.
-- 낱말은 md5 로 고른다 — random() 과 달리 판·실행마다 같은 바이트다. 영문 낱말은 a~j 로 시작하는 것이 둘씩이라
-- q=a b c d e f g h i j(한 글자 접두 열 개)가 거의 모든 글에 맞는다(2-F 최종 검토 I-2 의 최악 꼴).
INSERT INTO users (id, email, password_hash, display_name, email_verified_at)
VALUES ('00000000-0000-4000-8000-0000000000b1', 'measure-writer@ondolith.test', 'not-a-hash', '측정 글쓴이', now());

INSERT INTO boards (id, slug, name, allow_secret)
VALUES ('00000000-0000-4000-8000-0000000000b0', 'measure-board', '측정 게시판', true);

INSERT INTO role_permissions (role_id, permission_id, board_id)
SELECT r.id, p.id, '00000000-0000-4000-8000-0000000000b0'
FROM roles r, permissions p
WHERE (r.key, p.key) IN (('anonymous', 'post.read'), ('member', 'post.read'), ('member', 'post.write'), ('member', 'comment.write'));

-- 글 i(1~2000): id 꼬리가 i, i 가 클수록 새 글. 400 의 배수는 공지, 50 으로 나눈 나머지 25 는 비밀글
WITH w(a) AS (SELECT ARRAY[
        '게시판', '검색', '공지', '글쓰기', '댓글', '사진', '첨부', '메모리', '서버', '측정', '회원', '가입', '목록', '보기', '정렬',
        '한글', '낱말', '데이터', '주소', '날짜', '설정', '관리', '운영', '화면', '요청', '응답', '기록', '시험', '배포', '저장',
        'apple', 'agent', 'board', 'batch', 'cloud', 'cache', 'data', 'delta', 'event', 'empty', 'field', 'fetch', 'graph', 'group',
        'health', 'hello', 'index', 'image', 'java', 'json', 'kernel', 'linux', 'memory', 'network', 'open', 'post', 'query',
        'server', 'table', 'user', 'value', 'write']),
     b AS (
        SELECT g.i,
               '2026-' || lpad((1 + g.i % 12)::text, 2, '0') || '-' || lpad((1 + g.i % 28)::text, 2, '0') || ' '
                   || (SELECT string_agg(w.a[1 + (get_byte(h, 0) * 256 + get_byte(h, 1)) % array_length(w.a, 1)], ' ' ORDER BY j)
                       FROM generate_series(1, 160 + get_byte(decode(md5('n' || g.i), 'hex'), 0) % 130) AS j,
                            LATERAL (SELECT decode(md5(g.i || '.' || j), 'hex') AS h) x) AS body
        FROM generate_series(1, 2000) AS g(i), w)
INSERT INTO posts (id, board_id, author_id, title, body, body_html, is_pinned, is_secret, created_at, updated_at)
SELECT ('00000000-0000-4000-8000-' || lpad(b.i::text, 12, '0'))::uuid, '00000000-0000-4000-8000-0000000000b0',
       '00000000-0000-4000-8000-0000000000b1', '측정 글 ' || b.i || ' ' || split_part(b.body, ' ', 2), b.body,
       '<p>' || b.body || '</p>', b.i % 400 = 0, b.i % 50 = 25,
       timestamptz '2026-12-01 00:00:00+00' - (2000 - b.i) * interval '1 hour',
       timestamptz '2026-12-01 00:00:00+00' - (2000 - b.i) * interval '1 hour'
FROM b;

-- 댓글: 글 i 에 i % 7 개(합 6,000)
INSERT INTO comments (post_id, author_id, body, created_at, updated_at)
SELECT p.id, '00000000-0000-4000-8000-0000000000b1', '측정 댓글 ' || g.i || '-' || k, p.created_at + k * interval '1 minute',
       p.created_at + k * interval '1 minute'
FROM generate_series(1, 2000) AS g(i)
JOIN posts p ON p.id = ('00000000-0000-4000-8000-' || lpad(g.i::text, 12, '0'))::uuid
CROSS JOIN LATERAL generate_series(1, g.i % 7) AS k;

ANALYZE posts;
ANALYZE comments;

-- 하네스가 읽는 줄: board|글|비밀|공지|댓글|본문 최소 바이트|본문 최대 바이트|쪽 하한|보기 하한
-- 쪽 하한 = 쪽 크기 × uuid 글자 수(빈 쪽·0건을 거른다). 보기 하한 = 보기 대상(글 1000)의 body_html 바이트의 90%(내림)
SELECT 'board|' || count(*) || '|' || count(*) FILTER (WHERE is_secret) || '|' || count(*) FILTER (WHERE is_pinned) || '|'
       || (SELECT count(*) FROM comments) || '|' || min(octet_length(body)) || '|' || max(octet_length(body)) || '|'
       || (SELECT per_page * 36 FROM boards WHERE slug = 'measure-board') || '|'
       || (SELECT octet_length(body_html) * 9 / 10 FROM posts WHERE id = '00000000-0000-4000-8000-000000001000')
FROM posts;
-- 기록만 하는 줄: search|q=게시|q=a|q=a~j 열 낱말|q=2026-1 구절 — 익명에게 보이는 글(발행 ∧ 비밀 아님) 가운데 맞는 수
SELECT 'search|' || count(*) FILTER (WHERE search_vector @@ to_tsquery('simple', '''게시'':*')) || '|'
       || count(*) FILTER (WHERE search_vector @@ to_tsquery('simple', '''a'':*')) || '|'
       || count(*) FILTER (WHERE search_vector @@ to_tsquery('simple', '''a'':* & ''b'':* & ''c'':* & ''d'':* & ''e'':* & ''f'':* & ''g'':* & ''h'':* & ''i'':* & ''j'':*')) || '|'
       || count(*) FILTER (WHERE search_vector @@ to_tsquery('simple', '''2026-1'':*'))
FROM posts WHERE status = 'published' AND NOT is_secret;
