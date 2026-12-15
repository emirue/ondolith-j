-- Phase 3 끝 측정의 쇼핑몰 시드(가짜 값뿐). 하네스가 LOAD_PROFILE=shop·shop-q 일 때 넣는다(site.type=shop 은 하네스가 넣고 앱을 다시 띄운다).
-- 공개 상품 목록·상세·검색이 읽는 표만 채운다: 상품 2,000(숨김 40 — 익명에게 보이는 상품 1,960), 상품마다 옵션 두 그룹(색상 넷 × 크기 셋),
-- 조합 12(하나는 판매 중지, 재고 0 섞임), 사진 행 셋. 사진은 행뿐이다 — 목록·상세는 id·폭·높이만 읽고 사진 경로는 부하에 없다.
-- 설명은 게시판 시드(measure-board-seed.sql)와 같은 낱말·같은 md5 고르기다 — 검색어(q=a b … j·q=2026-1)가 거의 같은 꼴로 맞는다.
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
-- 상품 i(1~2000): id 꼬리가 i, i 가 클수록 새 상품. 50 으로 나눈 나머지 25 는 숨김
INSERT INTO products (id, slug, name, description, base_price, is_visible, created_at, updated_at)
SELECT ('00000000-0000-4000-8000-' || lpad(b.i::text, 12, '0'))::uuid, 'measure-p-' || b.i,
       '측정 상품 ' || b.i || ' ' || split_part(b.body, ' ', 2), b.body, 10000 + b.i % 50 * 1000, b.i % 50 <> 25,
       timestamptz '2026-12-01 00:00:00+00' - (2000 - b.i) * interval '1 hour',
       timestamptz '2026-12-01 00:00:00+00' - (2000 - b.i) * interval '1 hour'
FROM b;

INSERT INTO product_options (product_id, name, values, sort_order)
SELECT p.id, o.name, o.vals::jsonb, o.n
FROM products p
CROSS JOIN (VALUES ('색상', '["빨강", "파랑", "검정", "흰색"]', 0), ('크기', '["S", "M", "L"]', 1)) AS o(name, vals, n);

-- 조합 k = (색상 차례 - 1) × 3 + 크기 차례(1~12). 차액은 크기마다 0·1,000·2,000, 재고 (i + k) % 7(0 이면 품절), k = 12 는 판매 중지
INSERT INTO product_variants (product_id, option_values, sku, price_delta, stock, is_visible, created_at, updated_at)
SELECT p.id, jsonb_build_object('색상', c.v, '크기', s.v), 'MP-' || g.i || '-' || ((c.n - 1) * 3 + s.n),
       (s.n - 1) * 1000, (g.i + (c.n - 1) * 3 + s.n) % 7, (c.n - 1) * 3 + s.n <> 12,
       p.created_at + ((c.n - 1) * 3 + s.n) * interval '1 second', p.created_at + ((c.n - 1) * 3 + s.n) * interval '1 second'
FROM generate_series(1, 2000) AS g(i)
JOIN products p ON p.id = ('00000000-0000-4000-8000-' || lpad(g.i::text, 12, '0'))::uuid
CROSS JOIN unnest(ARRAY['빨강', '파랑', '검정', '흰색']) WITH ORDINALITY AS c(v, n)
CROSS JOIN unnest(ARRAY['S', 'M', 'L']) WITH ORDINALITY AS s(v, n);

-- 사진 행 셋(올린 차례 = k, 첫 장이 대표). 파일 실물은 없다
INSERT INTO product_images (id, product_id, stored_path, mime_type, width, height, byte_size, created_at)
SELECT x.id, p.id, 'products/2026/12/' || x.id, 'image/jpeg', 1920, 1440, 300000, p.created_at + k * interval '1 second'
FROM generate_series(1, 2000) AS g(i)
JOIN products p ON p.id = ('00000000-0000-4000-8000-' || lpad(g.i::text, 12, '0'))::uuid
CROSS JOIN generate_series(1, 3) AS k
CROSS JOIN LATERAL (SELECT ('00000000-0000-4000-9000-' || lpad((g.i * 10 + k)::text, 12, '0'))::uuid AS id) x;

ANALYZE products;
ANALYZE product_options;
ANALYZE product_variants;
ANALYZE product_images;

-- 하네스가 읽는 줄: shop|상품|숨김|조합|판매 중지 조합|사진|설명 바이트 최소-최대|쪽 하한|상세 하한
-- 쪽 하한 = 쪽 크기(StorefrontController.PAGE_SIZE 20) × uuid 글자 수(빈 쪽·0건을 거른다 — 게시판 시드와 같은 꼴).
-- 상세 하한 = 상세 대상(measure-p-1000)의 설명 바이트의 90%(내림)
SELECT 'shop|' || count(*) || '|' || count(*) FILTER (WHERE NOT is_visible) || '|'
       || (SELECT count(*) FROM product_variants) || '|' || (SELECT count(*) FROM product_variants WHERE NOT is_visible) || '|'
       || (SELECT count(*) FROM product_images) || '|' || min(octet_length(description)) || '-' || max(octet_length(description)) || '|'
       || (20 * 36) || '|' || (SELECT octet_length(description) * 9 / 10 FROM products WHERE slug = 'measure-p-1000')
FROM products;
-- 기록만 하는 줄: search|q=a~j 열 낱말|q=2026-1 구절 — 익명에게 보이는 상품 가운데 맞는 수
SELECT 'search|'
       || count(*) FILTER (WHERE search_vector @@ to_tsquery('simple', '''a'':* & ''b'':* & ''c'':* & ''d'':* & ''e'':* & ''f'':* & ''g'':* & ''h'':* & ''i'':* & ''j'':*')) || '|'
       || count(*) FILTER (WHERE search_vector @@ to_tsquery('simple', '''2026-1'':*'))
FROM products WHERE is_visible;
