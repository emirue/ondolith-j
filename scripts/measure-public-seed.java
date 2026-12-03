import dev.ondolithj.shared.RichText;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import org.jsoup.Jsoup;

/**
 * 1-C 끝 측정의 공개 시드 생성기(스펙 3.1·3.2). 편집기 출력 꼴의 본문을 만들어 제품의 RichText.forSave 에 통과시키고,
 * 결과가 clean 의 고정점인지 단언한 뒤 SQL 을 stdout 에 쓴다. 씨앗이 고정이라 같은 빌드에서 같은 바이트다.
 * 실행: java -cp <src/back/target/classes>:<jsoup jar> scripts/measure-public-seed.java > scripts/measure-public-seed.sql
 */
class MeasurePublicSeed {

	static Random r;

	// 임의 한글 단어(가짜 글). 한 단어 1~4자
	static String words(int min, int max) {
		StringBuilder b = new StringBuilder();
		for (int i = min + r.nextInt(max - min + 1); i > 0; i--) {
			if (b.length() > 0) b.append(' ');
			for (int j = 1 + r.nextInt(4); j > 0; j--) b.append((char) (0xAC00 + r.nextInt(11172)));
		}
		return b.toString();
	}

	static String inline() {
		String t = words(3, 12);
		return switch (r.nextInt(10)) {
			case 0 -> words(1, 4) + " <strong>" + t + "</strong>";
			case 1 -> words(1, 4) + " <em>" + t + "</em>";
			case 2 -> "<a href=\"/measure-s\">" + t + "</a>";
			case 3 -> "<a href=\"https://example.test/measure/" + r.nextInt(100) + "\"><strong>" + t + "</strong></a>";
			case 4 -> t + "<br>" + words(2, 8);
			default -> t;
		};
	}

	// 블록 비율(임의 기본값): 문단 55 · 목록 20 · 제목 12 · 인용 8 · 사진 5. li 안에 p, img 는 최상위(editor.json 의 꼴)
	static String block() {
		int k = r.nextInt(100);
		if (k < 55) return "<p>" + inline() + "</p>";
		if (k < 75) {
			String t = r.nextBoolean() ? "ul" : "ol";
			StringBuilder b = new StringBuilder("<" + t + ">");
			for (int i = 2 + r.nextInt(4); i > 0; i--) b.append("<li><p>").append(words(1, 5)).append("</p></li>");
			return b.append("</").append(t).append(">").toString();
		}
		if (k < 87) {
			String h = r.nextBoolean() ? "h2" : "h3";
			return "<" + h + ">" + words(1, 4) + "</" + h + ">";
		}
		if (k < 95) return "<blockquote><p>" + words(4, 12) + "</p></blockquote>";
		return "<img src=\"/api/media/00000000-0000-4000-8000-" + String.format("%012d", r.nextInt(100)) + "\" alt=\"" + words(1, 4) + "\">";
	}

	static String page(int target) {
		r = new Random(20261203L); // 같은 씨앗 → s·m 은 l 의 앞부분
		StringBuilder raw = new StringBuilder();
		for (String b = block(); raw.length() + b.length() <= target; b = block()) raw.append(b);
		if (!(RichText.forSave(raw.toString()) instanceof RichText.Ok ok)) throw new IllegalStateException("forSave 가 받지 않았다");
		String out = ok.html();
		if (!RichText.clean(out).equals(out)) throw new IllegalStateException("clean 의 고정점이 아니다");
		if (out.contains("$body$")) throw new IllegalStateException("달러 인용 표지가 본문에 있다");
		return out;
	}

	static final String MENUS = """
		-- 메뉴: 상한 100개 = 뿌리 10 × 하위 9(1-C4 스펙 4절)
		WITH roots AS (
		    INSERT INTO menus (title, url, sort_order)
		    SELECT '메뉴 ' || g.n, '/measure-s', g.n FROM generate_series(1, 10) AS g(n)
		    RETURNING id, sort_order
		)
		INSERT INTO menus (title, url, parent_id, sort_order)
		SELECT '하위 ' || r.sort_order || '-' || c.n,
		       CASE WHEN c.n % 2 = 0 THEN '/measure-m' ELSE 'https://example.test/measure/' || c.n END,
		       r.id, c.n
		FROM roots r, generate_series(1, 9) AS c(n);

		-- 하네스가 읽는 줄: slug|글자 수|본문 바이트, menus|전체|뿌리|제목 바이트 합
		SELECT slug || '|' || length(body_html) || '|' || octet_length(body_html) FROM pages WHERE slug LIKE 'measure-%' ORDER BY slug;
		SELECT 'menus|' || count(*) || '|' || count(*) FILTER (WHERE parent_id IS NULL) || '|' || sum(octet_length(title)) FROM menus;
		""";

	public static void main(String[] args) throws Exception {
		StringBuilder head = new StringBuilder("-- 생성물 — 직접 고치지 않는다. scripts/measure-public-seed.java 로 다시 만든다(1-C 끝 측정 스펙 3.2).\n");
		StringBuilder rows = new StringBuilder();
		for (String[] z : new String[][] {{"s", "2000"}, {"m", "20000"}, {"l", "190000"}}) {
			String body = page(Integer.parseInt(z[1]));
			int elements = Jsoup.parseBodyFragment(body).body().getAllElements().size() - 1; // body 자신을 뺀다
			if ((long) elements * 30 < body.length()) throw new IllegalStateException(z[0] + " 요소 밀도가 1/30 보다 성기다");
			head.append("-- measure-").append(z[0]).append(": ").append(body.length()).append("자, 요소 ").append(elements).append("개\n");
			if (rows.length() > 0) rows.append(",\n");
			rows.append("('measure-").append(z[0]).append("', '측정 페이지 ").append(z[0]).append("', $body$").append(body).append("$body$, 'published')");
		}
		String sql = head + "INSERT INTO pages (slug, title, body_html, status) VALUES\n" + rows + ";\n\n" + MENUS;
		System.out.write(sql.getBytes(StandardCharsets.UTF_8));
		System.out.flush();
		System.err.print(head);
	}
}
