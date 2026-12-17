package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import dev.ondolithj.shared.RichText.Bad;
import dev.ondolithj.shared.RichText.Ok;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 서버 정화기(1-C1 스펙 3절). 벡터 표 13.2 는 프런트 시험도 같은 파일을 읽는다. */
class RichTextTest {

	record Vector(String id, String input, String server) {
	}

	record EditorRow(String id, String input, String editor) {
	}

	static final List<Vector> VECTORS = load("/richtext/vectors.json", new TypeReference<>() {
	});

	// 1-C2 스펙 5.1. 프런트 RichEditor.test 가 같은 파일로 편집기 출력을 본다
	static final List<EditorRow> EDITOR_ROWS = load("/richtext/editor.json", new TypeReference<>() {
	});

	// 스펙 3.2 표. 구현의 SAFELIST 를 읽지 않고 표에서 따로 적는다
	static final Map<String, Set<String>> ALLOWED = Map.ofEntries(Map.entry("p", Set.of()), Map.entry("br", Set.of()),
			Map.entry("strong", Set.of()), Map.entry("em", Set.of()), Map.entry("h2", Set.of()),
			Map.entry("h3", Set.of()), Map.entry("ul", Set.of()), Map.entry("ol", Set.of("start")),
			Map.entry("li", Set.of()), Map.entry("blockquote", Set.of()), Map.entry("a", Set.of("href")),
			Map.entry("img", Set.of("src", "alt")),
			// 6-H 지도 블록(FR-716): 지도사·좌표·확대·이름만
			Map.entry("div", Set.of("data-map", "data-lat", "data-lng", "data-zoom", "data-label")));

	// 6-H 지도 블록 값 꼴. 구현의 정규식을 읽지 않고 따로 적는다
	static final Pattern LAT = Pattern.compile("-?\\d{1,2}(\\.\\d{1,12})?");

	static final Pattern LNG = Pattern.compile("-?\\d{1,3}(\\.\\d{1,12})?");

	static final Pattern ZOOM = Pattern.compile("[1-9]|1[0-4]");

	static final String BLOCK = "<div data-map=\"kakao\" data-lat=\"37.5665000\" data-lng=\"126.9780000\" data-zoom=\"3\"";

	static final Pattern MEDIA = Pattern
		.compile("/api/media/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

	static final Pattern HREF = Pattern.compile("^(https?://|/(?![/\\\\]))");

	static final String U = "00000000-0000-4000-8000-000000000001";

	static <T> List<T> load(String file, TypeReference<List<T>> type) {
		try (InputStream in = RichTextTest.class.getResourceAsStream(file)) {
			return JsonMapper.builder().build().readValue(in, type);
		}
		catch (java.io.IOException e) {
			throw new IllegalStateException(e);
		}
	}

	@Test
	void 벡터_표의_모든_줄이_server_와_바이트까지_같다() {
		assertThat(VECTORS).hasSize(118);
		for (Vector v : VECTORS) {
			assertThat(RichText.clean(v.input())).as(v.id()).isEqualTo(v.server());
		}
	}

	@Test
	void alt_에_꺾쇠가_하나만_있어도_alt_를_지운다() {
		// 벡터 I13·I14 는 > 만, I12·I15 는 둘 다라 > 만 보는 변이를 표가 못 잡는다. </style 은 스펙 7절의 DOMPurify 갈래다
		String img = "<img src=\"/api/media/" + U + "\"";
		assertThat(RichText.clean(img + " alt=\"</style\">")).isEqualTo(img + ">");
	}

	@Test
	void 편집기_고정_파일의_editor_는_clean_해도_같다() {
		assertThat(EDITOR_ROWS).hasSize(23);
		for (EditorRow r : EDITOR_ROWS) {
			assertThat(RichText.clean(r.editor())).as(r.id()).isEqualTo(r.editor());
		}
	}

	@Test
	void 모든_출력은_허용_목록만_남는다() {
		for (Vector v : VECTORS) {
			String out = RichText.clean(v.input());
			assertThat(violations(out)).as(v.id() + " → " + out).isEmpty();
		}
	}

	static List<String> violations(String out) {
		List<String> bad = new ArrayList<>();
		for (Element e : Jsoup.parseBodyFragment(out).body().select("*")) {
			if (e.tagName().equals("body")) {
				continue;
			}
			Set<String> attrs = ALLOWED.get(e.tagName());
			if (attrs == null) {
				bad.add("요소 " + e.tagName());
				continue;
			}
			for (Attribute a : e.attributes()) {
				if (!attrs.contains(a.getKey()) || a.getKey().startsWith("on")) {
					bad.add(e.tagName() + "[" + a.getKey() + "]");
				}
			}
			if (e.tagName().equals("img") && !MEDIA.matcher(e.attr("src")).matches()) {
				bad.add("img src " + e.attr("src"));
			}
			// 스펙 13.2 프런트 불변식의 href 꼴. 구현의 LinkCheck 를 부르지 않고 따로 적는다
			if (e.hasAttr("href") && !HREF.matcher(e.attr("href")).find()) {
				bad.add("a href " + e.attr("href"));
			}
			// 지도 블록은 빈 요소이고 지도사는 kakao, 좌표·확대는 꼴과 범위 안이다
			if (e.tagName().equals("div")) {
				String lat = e.attr("data-lat");
				String lng = e.attr("data-lng");
				if (!e.attr("data-map").equals("kakao") || !LAT.matcher(lat).matches() || Math.abs(Double.parseDouble(lat)) > 90
						|| !LNG.matcher(lng).matches() || Math.abs(Double.parseDouble(lng)) > 180
						|| !ZOOM.matcher(e.attr("data-zoom")).matches() || e.childNodeSize() > 0) {
					bad.add("지도 블록 " + e.attributes());
				}
				String label = e.attr("data-label");
				if (e.hasAttr("data-label") && (label.isEmpty() || label.length() > 100 || label.matches("(?s).*[<>\"\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069].*"))) {
					bad.add("지도 이름 " + label);
				}
			}
		}
		String lower = out.toLowerCase(java.util.Locale.ROOT);
		for (String s : new String[] { "javascript:", "<script", "<style" }) {
			if (lower.contains(s)) {
				bad.add(s);
			}
		}
		return bad;
	}

	@Test
	void 멱등이다() {
		for (Vector v : VECTORS) {
			String once = RichText.clean(v.input());
			assertThat(RichText.clean(once)).as(v.id()).isEqualTo(once);
			assertThat(RichText.clean(v.server())).as(v.id()).isEqualTo(v.server());
		}
		Vector a1 = VECTORS.stream().filter(v -> v.id().equals("A1")).findFirst().orElseThrow();
		assertThat(RichText.clean(a1.input())).isEqualTo(a1.input());
	}

	@Test
	void 빠진_껍데기가_자동_닫힘을_막던_꼴도_멱등이다() {
		// 한 번만 걸면 <p>a<p>b</p></p> 처럼 파서가 만들 수 없는 꼴이 나와, 다시 파싱하면 모양이 바뀐다(구현 때 관찰)
		for (String in : new String[] { "<p>a<object><p>b</p></object></p>",
				"<ul><li>a<section><li>b</li></section></li></ul>",
				"<a href=\"/a\">x<object><a href=\"/b\">y</a></object></a>", "<h2>a<div><h2>b</h2></div></h2>" }) {
			String once = RichText.clean(in);
			assertThat(RichText.clean(once)).as(in).isEqualTo(once);
			assertThat(violations(once)).as(in).isEmpty();
		}
	}

	@Test
	void 세_번째_통과에서야_안정하는_꼴도_멱등이다() {
		// 1-C1 최종 검토 I-1: 두 번 걸면 아직 모양이 바뀌는 입력(무작위 50만 개 중 203개, 모두 세 번이면 안정)
		for (String in : new String[] { "<h3><a><h2><noscript><a>x<br>" }) {
			String out = RichText.clean(in);
			assertThat(RichText.clean(out)).as(in).isEqualTo(out);
			assertThat(violations(out)).as(in).isEmpty();
		}
	}

	/** 지도 블록에서 속성 하나를 바꾼 꼴. value 가 null 이면 그 속성을 뺀다. */
	static String block(String attr, String value) {
		String b = BLOCK + " data-label=\"시청\"></div>";
		String cut = b.replaceFirst(" " + attr + "=\"[^\"]*\"", "");
		return value == null ? cut : cut.replace("></div>", " " + attr + "=\"" + value + "\"></div>");
	}

	@Test
	void 지도_블록의_범위_끝은_받고_꼴이나_범위가_틀리면_블록째_지운다() {
		for (String[] ok : new String[][] { { "data-lat", "90" }, { "data-lat", "-90.000000000000" }, { "data-lat", "0" },
				{ "data-lng", "180" }, { "data-lng", "-180" }, { "data-lng", "-0.5" }, { "data-zoom", "1" }, { "data-zoom", "14" } }) {
			String in = block(ok[0], ok[1]);
			assertThat(RichText.clean(in)).as(ok[0] + "=" + ok[1]).isEqualTo(in);
		}
		for (String[] bad : new String[][] { { "data-map", "naver" }, { "data-map", "KAKAO" }, { "data-map", "kakao " },
				{ "data-map", null }, { "data-lat", "90.0000001" }, { "data-lat", "-91" }, { "data-lat", "+37" }, { "data-lat", " 37" },
				{ "data-lat", "37." }, { "data-lat", ".5" }, { "data-lat", "NaN" }, { "data-lat", "" }, { "data-lat", "37.1234567890123" },
				{ "data-lat", "３7" }, { "data-lng", "180.0000001" }, { "data-lng", "1000" }, { "data-lng", "1e2" },
				{ "data-lng", "Infinity" }, { "data-lng", null }, { "data-zoom", "0" }, { "data-zoom", "15" }, { "data-zoom", "3.0" },
				{ "data-zoom", "03" }, { "data-zoom", "-1" }, { "data-zoom", null } }) {
			assertThat(RichText.clean("<p>a</p>" + block(bad[0], bad[1]))).as(bad[0] + "=" + bad[1]).isEqualTo("<p>a</p>");
		}
	}

	@Test
	void 지도_이름은_100자까지이고_꺾쇠_따옴표_제어_방향_문자가_있으면_이름만_지운다() {
		String noLabel = BLOCK + "></div>";
		String hundred = block("data-label", "가".repeat(100));
		assertThat(RichText.clean(hundred)).isEqualTo(hundred);
		for (String bad : new String[] { "가".repeat(101), "", "a&quot;b", "a&lt;b", "a&gt;b", "a\tb", "a&#10;b", "a\u0085b",
				"a\u202ab", "a\u202eb", "a\u2066b", "a\u2069b" }) {
			assertThat(RichText.clean(block("data-label", bad))).as(bad).isEqualTo(noLabel);
		}
		// &amp; 는 글자 & 이다 — 이름에 남는다
		String amp = block("data-label", "A&amp;B");
		assertThat(RichText.clean(amp)).isEqualTo(amp);
	}

	@Test
	void forSave_지도_블록만_있는_본문은_Ok() {
		String only = BLOCK + "></div>";
		assertThat(RichText.forSave(only)).isEqualTo(new Ok(only));
		assertThat(RichText.forSave("<div data-map=\"naver\" data-lat=\"1\" data-lng=\"2\" data-zoom=\"3\"></div>"))
			.isEqualTo(new Bad("본문을 입력하세요"));
	}

	@Test
	void 지도_블록_안의_div_는_블록과_함께_비워지거나_지워지고_던지지_않는다() {
		// 바깥 블록을 비우거나 지운 뒤에도 안쪽 div 가 순회 목록에 남는다(떨어져 나간 노드)
		String inner = "<div>x</div><div data-map=\"naver\"></div>" + BLOCK + "></div>";
		String ok = BLOCK + ">" + inner + "</div>";
		assertThat(RichText.clean(ok)).isEqualTo(BLOCK + "></div>");
		assertThat(RichText.forSave(ok)).isEqualTo(new Ok(BLOCK + "></div>"));
		assertThat(RichText.clean("<p>a</p><div data-map=\"naver\">" + inner + "</div>")).isEqualTo("<p>a</p>");
	}

	@Test
	void null_과_빈_값은_빈_문자열이고_던지지_않는다() {
		assertThat(RichText.clean(null)).isEmpty();
		assertThat(RichText.clean("")).isEmpty();
	}

	@Test
	void 깊은_중첩_200000자도_던지지_않는다() {
		String deep = "<em>".repeat(40_000);
		long t = System.nanoTime();
		assertThatCode(() -> RichText.clean(deep)).doesNotThrowAnyException();
		System.out.println("깊은 중첩 <em>×40000 clean: " + (System.nanoTime() - t) / 1_000_000 + " ms");
	}

	@Test
	void 길이_검사를_지나는_가장_깊은_본문도_작은_스택에서_Ok() throws InterruptedException {
		// 199,999자 — 정화 뒤 닫는 태그가 붙어도 상한 안이라 forSave 의 text()·select 까지 간다
		String deep = "<em>".repeat(22_222) + "a";
		Object[] got = new Object[1];
		Thread th = new Thread(null, () -> {
			try {
				got[0] = RichText.forSave(deep);
			}
			catch (Throwable e) {
				got[0] = e;
			}
		}, "small-stack", 512 * 1024);
		th.start();
		th.join(30_000);
		assertThat(th.isAlive()).isFalse();
		assertThat(got[0]).isInstanceOf(Ok.class);
	}

	@Test
	void forSave_길이와_제어_문자() {
		assertThat(RichText.forSave(null)).isEqualTo(new Bad("필수입니다"));
		assertThat(RichText.forSave("a".repeat(200_001))).isEqualTo(new Bad("200,000자 이하"));
		assertThat(RichText.forSave("a".repeat(200_000))).isEqualTo(new Ok("a".repeat(200_000)));
		assertThat(RichText.forSave("<p>a\u0000</p>")).isEqualTo(new Bad("쓸 수 없는 문자가 있습니다"));
		assertThat(RichText.forSave("<p>a\u0008</p>")).isEqualTo(new Bad("쓸 수 없는 문자가 있습니다"));
		assertThat(RichText.forSave("<p>a\u0085</p>")).isEqualTo(new Bad("쓸 수 없는 문자가 있습니다"));
		assertThat(RichText.forSave("<p>a\n\r\tb</p>")).isInstanceOf(Ok.class);
		// 정화 뒤 &lt; 로 네 배가 된다 — 검사하지 않으면 DB CHECK 위반이 500 이다
		assertThat(RichText.forSave("<".repeat(200_000))).isEqualTo(new Bad("200,000자 이하"));
	}

	@Test
	void forSave_엔티티로_쓴_제어_문자는_푼_값으로_본다() {
		// jsoup 은 &#0; 을 U+FFFD 로 바꾸고(DB 에 NUL 이 가지 않는다), &#8; 은 &#x8; 로 다시 써서
		// 출력 문자열에 제어 문자가 보이지 않는다 — 엔티티를 푼 값으로 막는다
		assertThat(RichText.forSave("<p>a&#8;</p>")).isEqualTo(new Bad("쓸 수 없는 문자가 있습니다"));
		assertThat(RichText.forSave("<p>&#8;</p>")).isEqualTo(new Bad("쓸 수 없는 문자가 있습니다"));
		assertThat(RichText.forSave("<p>a&#127;</p>")).isEqualTo(new Bad("쓸 수 없는 문자가 있습니다"));
		assertThat(RichText.forSave("<p>a&#129;</p>")).isEqualTo(new Bad("쓸 수 없는 문자가 있습니다"));
		assertThat(RichText.forSave("<img src=\"/api/media/" + U + "\" alt=\"&#8;\">"))
			.isEqualTo(new Bad("쓸 수 없는 문자가 있습니다"));
		assertThat(RichText.forSave("<p>&#0;</p>")).isEqualTo(new Ok("<p>�</p>"));
		assertThat(RichText.forSave("<img src=\"/api/media/" + U + "\" alt=\"&#0;\">"))
			.isEqualTo(new Ok("<img src=\"/api/media/" + U + "\" alt=\"�\">"));
		// 글자로 쓴 엔티티 이름은 제어 문자가 아니다
		assertThat(RichText.forSave("<p>&amp;#8;</p>")).isEqualTo(new Ok("<p>&amp;#8;</p>"));
		// 개행·탭 엔티티는 받는다
		assertThat(RichText.forSave("<p>a&#10;&#9;b</p>")).isInstanceOf(Ok.class);
	}

	@Test
	void forSave_보이지_않는_본문은_본문을_입력하세요() {
		for (String in : new String[] { "", "<p> </p>", "<p>&nbsp;</p>", "<p>​</p>", "<script>x</script>",
				"<img src=\"https://evil.example/x.png\">" }) {
			assertThat(RichText.forSave(in)).as(in).isEqualTo(new Bad("본문을 입력하세요"));
		}
		String img = "<img src=\"/api/media/" + U + "\">";
		assertThat(RichText.forSave(img)).isEqualTo(new Ok(img));
		assertThat(RichText.forSave("<p>a</p><script>x</script>")).isEqualTo(new Ok("<p>a</p>"));
	}

}
