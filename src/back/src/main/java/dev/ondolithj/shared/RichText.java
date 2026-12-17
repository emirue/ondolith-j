package dev.ondolithj.shared;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;

/** 리치 텍스트 정화(1-C1 스펙 3절). 저장 때 forSave, 내보낼 때 clean. 프런트 DOMPurify 와 같은 벡터 표를 쓴다. */
public final class RichText {

	public static final int MAX = 200_000;

	// 스펙 3.2. addProtocols·preserveRelativeLinks 를 쓰지 않는다 — 값은 아래 값 검사가 본다.
	// div 는 6-H 지도 블록 하나뿐이다(FR-716). 지도사·좌표·확대·이름만 남고 키·스크립트는 없다 — 그 밖의 div 는 껍데기만 벗긴다
	private static final Safelist SAFELIST = new Safelist()
		.addTags("p", "br", "strong", "em", "h2", "h3", "ul", "ol", "li", "blockquote", "a", "img", "div")
		.addAttributes("a", "href")
		.addAttributes("img", "src", "alt")
		.addAttributes("ol", "start")
		.addAttributes("div", "data-map", "data-lat", "data-lng", "data-zoom", "data-label");

	// 모두 matches()(전체 일치)로 본다. find() 의 $ 는 끝 개행 앞에서도 맞는다
	private static final Pattern MEDIA = Pattern
		.compile("/api/media/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

	private static final Pattern START = Pattern.compile("[0-9]{1,6}");

	// 지도 블록 값(원문 60-security 의 꼴 + 범위). 확대는 카카오 일반 지도 수준 1~14(Kakao 지도 Web API Docs setLevel)
	private static final Pattern LAT = Pattern.compile("-?[0-9]{1,2}(\\.[0-9]{1,12})?");

	private static final Pattern LNG = Pattern.compile("-?[0-9]{1,3}(\\.[0-9]{1,12})?");

	private static final Pattern ZOOM = Pattern.compile("[1-9]|1[0-4]");

	// 이름은 글자로만 그리지만 DOMPurify 가 값으로 태그를 끊을 꼴이면 속성째 지우므로(m-2) 꺾쇠·따옴표를 받지 않는다. 제어 문자는 개행·탭까지
	private static final Pattern LABEL_BAD = Pattern.compile("[<>\"\\p{Cc}]");

	private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}&&[^\\n\\r\\t]]");

	// SiteName 과 같다. NBSP·U+200B 도 보이지 않는 문자다
	private static final Pattern INVISIBLE = Pattern.compile("[\\p{Z}\\p{C}]*");

	private RichText() {
	}

	public sealed interface Result permits Ok, Bad {
	}

	public record Ok(String html) implements Result {
	}

	public record Bad(String message) implements Result {
	}

	/** 예외를 던지지 않는다(DB 에 직접 들어간 옛 행에도). */
	public static String clean(String html) {
		// 허용 밖 껍데기가 빠지면 <p>a<p>b</p></p> 처럼 파서가 만들 수 없는 꼴이 남아 다시 파싱하면 모양이 바뀐다.
		// 바뀌지 않을 때까지(고정점) 다시 건다 — 두 번으로 모자란 입력이 있다(1-C1 최종 검토 I-1, 무작위 50만 개 중 203개가 세 번).
		// 모든 통과 결과는 이미 정화된 값이라, 상한에 닿아도 안전은 그대로이고 멱등만 깨진다.
		// ponytail: 상한 8 — 그보다 오래 바뀌는 입력이 나오면 상한을 올리거나 그 꼴을 시험에 더한다
		if (html == null) {
			return "";
		}
		String out = once(html);
		for (int i = 1; i < 8; i++) {
			String next = once(out);
			if (next.equals(out)) {
				return out;
			}
			out = next;
		}
		return out;
	}

	private static String once(String html) {
		Document doc = new Cleaner(SAFELIST).clean(Jsoup.parseBodyFragment(html));
		// select 는 반복으로 걷는다 — 깊은 중첩에도 재귀가 없다
		for (Element img : doc.select("img")) {
			if (!MEDIA.matcher(img.attr("src")).matches()) {
				img.remove();
			}
		}
		// 검사기는 jsoup 이 엔티티를 푼 값을 본다(&#x6A;avascript: 는 javascript: 로). 못 지나면 href 만 지우고 글자는 남긴다
		for (Element a : doc.select("a[href]")) {
			if (!LinkCheck.ok(a.attr("href"))) {
				a.removeAttr("href");
			}
		}
		// m-2(1-C3 스펙 7절): DOMPurify 는 값이 태그를 끊을 꼴(ATTR_VALUE_BREAKOUT)이면 속성째 지운다. 그 갈래는 모두 < 나 > 를
		// 품으니 그 위집합으로 alt 만 지우고 사진은 남긴다. 값은 엔티티를 푼 것이다(&lt; 는 <)
		for (Element img : doc.select("img[alt]")) {
			String alt = img.attr("alt");
			if (alt.indexOf('<') >= 0 || alt.indexOf('>') >= 0) {
				img.removeAttr("alt");
			}
		}
		for (Element ol : doc.select("ol[start]")) {
			if (!START.matcher(ol.attr("start")).matches()) {
				ol.removeAttr("start");
			}
		}
		// 지도 블록: data-map 이 없으면 보통 div 라 껍데기만 벗기고, 있으면 값이 하나라도 틀리면 블록째, 이름만 틀리면 이름만 지운다. 블록은 빈 요소다
		for (Element div : doc.select("div")) {
			// 바깥 지도 블록이 이미 비우거나 지운 안쪽 div 다(목록은 처음 고른 그대로)
			if (div.parentNode() == null) continue;
			if (!div.hasAttr("data-map")) {
				div.unwrap();
			}
			else if (!mapBlock(div)) {
				div.remove();
			}
			else {
				div.empty();
				String label = div.attr("data-label");
				if (div.hasAttr("data-label") && (label.isEmpty() || label.length() > 100 || LABEL_BAD.matcher(label).find()
						|| ThemeSpec.BIDI.matcher(label).find())) {
					div.removeAttr("data-label");
				}
			}
		}
		doc.outputSettings().prettyPrint(false).charset(StandardCharsets.UTF_8);
		return doc.body().html();
	}

	private static boolean mapBlock(Element div) {
		String lat = div.attr("data-lat");
		String lng = div.attr("data-lng");
		return div.attr("data-map").equals("kakao") && LAT.matcher(lat).matches() && Math.abs(Double.parseDouble(lat)) <= 90
				&& LNG.matcher(lng).matches() && Math.abs(Double.parseDouble(lng)) <= 180
				&& ZOOM.matcher(div.attr("data-zoom")).matches();
	}

	public static Result forSave(String raw) {
		if (raw == null) {
			return new Bad("필수입니다");
		}
		if (raw.length() > MAX) {
			return new Bad("200,000자 이하");
		}
		if (CONTROL.matcher(raw).find()) {
			return new Bad("쓸 수 없는 문자가 있습니다");
		}
		String out = clean(raw);
		if (out.length() > MAX) {
			return new Bad("200,000자 이하");
		}
		// jsoup 은 &#8; 을 &#x8; 로 다시 써서 출력 문자열에는 제어 문자가 보이지 않는다 — 엔티티를 푼 값으로 본다
		if (CONTROL.matcher(Parser.unescapeEntities(out, false)).find()) {
			return new Bad("쓸 수 없는 문자가 있습니다");
		}
		Element body = Jsoup.parseBodyFragment(out).body();
		// 지도 블록(정화를 지난 div 는 블록뿐)만 있는 본문도 받는다 — 사진만 있는 본문과 같다
		if (INVISIBLE.matcher(body.text()).matches() && body.select("img, div").isEmpty()) {
			return new Bad("본문을 입력하세요");
		}
		return new Ok(out);
	}
}
