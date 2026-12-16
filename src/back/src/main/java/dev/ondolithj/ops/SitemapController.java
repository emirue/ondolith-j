package dev.ondolithj.ops;

import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.mail.MailLinks;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.SiteMode;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * sitemap.xml·robots.txt(4-D 스펙 PD-16·17). 껍데기 체인(ShellSecurity)을 타서 쿠키·세션이 없고 Cache-Control 은 no-store 다. 껍데기(ShellSource)를
 * 쓰지 않아 shell-url 이 꺼져도 낸다. 주소 기준은 site-url 의 origin 이고 경로는 DB 의 slug·UUID 다(PD-12) — 요청의 Host·X-Forwarded-* 를 읽지 않는다.
 * sitemap 은 익명 판정(PD-3 과 같은 조각)으로 홈·발행 페이지·익명이 읽는 게시판과 그 글(게시판마다 최근 500)·shop 이면 /shop·카테고리·노출 상품(5,000)을
 * 담고 50,000 주소에서 멈춘다. 같은 대상의 익명 API 와 대조하는 시험은 ShellApiTest P4D_13 이다.
 */
@RestController
@Hidden
class SitemapController {

	private static final Logger log = LoggerFactory.getLogger(SitemapController.class);

	private static final String NS = "http://www.sitemaps.org/schemas/sitemap/0.9";

	// /me·/search 는 접두가 아니라 그 경로와 하위만 막는다 — /menu·/members 같은 발행 페이지가 sitemap 에 실린 채 막히지 않게(4-D2a 검토 I-1). $ 는 RFC 9309
	private static final String ROBOTS = "Disallow: /admin/\nDisallow: /me$\nDisallow: /me/\nDisallow: /search$\nDisallow: /search?\n";

	// A-211 설정(6-B). ShellController 의 설정 질의와 따로 둔다 — 문서 하나에 질의 하나
	private static final String SEO = "SELECT key, value FROM settings WHERE key IN ('seo.noindex', 'seo.robots_extra')";

	// A-211 추가 규칙의 User-agent 줄(SeoController 가 저장 때 검사했다)
	private static final Pattern AGENT = Pattern.compile("(?i)user-agent\\s*:.*");

	// PageController·ShellController PAGE 와 같은 술어
	private static final String PAGES = "SELECT slug FROM pages WHERE status = 'published' ORDER BY slug LIMIT ?";

	// 익명이 읽는 게시판 모두(통합 검색과 같은 bd)와 그 공개 모드 글, 게시판마다 최근 perBoard. 바인드는 binds(null, perBoard, total)
	private static final String POSTS = BoardAccess.ACTOR + BoardAccess.readable("TRUE")
			+ " SELECT bd.slug, p.id FROM bd CROSS JOIN actor a LEFT JOIN LATERAL (SELECT p.id, p.created_at FROM posts p "
			+ "WHERE p.board_id = bd.id AND " + BoardAccess.postVisible("p") + " ORDER BY p.created_at DESC, p.id DESC LIMIT ?) p ON TRUE "
			+ "ORDER BY bd.slug, p.created_at DESC, p.id DESC LIMIT ?";

	// ShellController CATEGORY 와 같다 — 카테고리에는 공개 판정이 없다
	private static final String CATEGORIES = "SELECT slug FROM categories ORDER BY slug LIMIT ?";

	// StorefrontController detail 과 같은 술어. 판매 중지 조합만 있는 상품도 상세가 200 이라 담는다
	private static final String PRODUCTS = "SELECT slug FROM products WHERE is_visible ORDER BY created_at DESC, id DESC LIMIT ?";

	private final JdbcClient jdbc;

	private final MailLinks links;

	private final SiteMode mode;

	private final int perBoard;

	private final int products;

	private final int total;

	// 상한이 없는 분당 제한기(@Primary) — 검색·글 목록·상품 목록과 한 read-ip 키다(4-B 스펙 PB-3·7)
	private final RateLimiter limiter;

	private final RateLimitProperties limits;

	private final long ttl;

	/** at 은 만든 때의 System.nanoTime 이다. noindex(「검색 노출 끄기」)도 같이 캐시한다 — 처리기가 따로 읽으면 DB 가 죽었을 때 옛 바이트 대신 503 이 된다. */
	private record Built(byte[] bytes, boolean noindex, long at) {
	}

	private volatile Built cached;

	private final ReentrantLock building = new ReentrantLock();

	@Autowired
	SitemapController(JdbcClient jdbc, MailLinks links, SiteMode mode, RateLimiter limiter, RateLimitProperties limits) {
		this(jdbc, links, mode, limiter, limits, 500, 5_000, 50_000, Duration.ofSeconds(60));
	}

	SitemapController(JdbcClient jdbc, MailLinks links, SiteMode mode, RateLimiter limiter, RateLimitProperties limits, int perBoard,
			int products, int total, Duration ttl) {
		this.jdbc = jdbc;
		this.links = links;
		this.mode = mode;
		this.limiter = limiter;
		this.limits = limits;
		this.perBoard = perBoard;
		this.products = products;
		this.total = total;
		this.ttl = ttl.toNanos();
	}

	// READABLE 이 canOn 으로 묻는 키 둘(BoardScope 규칙). 요청자는 늘 익명이다 — 요청은 한도 키(IP)에만 쓴다
	@PublicApi
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@GetMapping("/sitemap.xml")
	ResponseEntity<byte[]> sitemap(HttpServletRequest request) {
		// 캐시보다 앞이다 — 적중도 센다
		ApiErrors.within(limiter.hit("read-ip:" + ClientIp.key(request), limits.publicReadIp()));
		Built b = built();
		return noindex(ResponseEntity.ok(), b.noindex()).contentType(MediaType.APPLICATION_XML).body(b.bytes());
	}

	/** 설정을 못 읽으면 기본 규칙만 낸다 — robots.txt 가 5xx 면 크롤러는 사이트 전체를 읽지 않는다(원문 handler_seo.go robots). */
	@PublicApi
	@GetMapping("/robots.txt")
	ResponseEntity<String> robots() {
		Map<String, String> seo = Map.of();
		try {
			seo = seo();
		}
		catch (DataAccessException e) {
			log.error("robots.txt 의 설정을 읽지 못했습니다 — 기본 규칙만 냅니다", e);
		}
		return noindex(ResponseEntity.ok(), ShellController.noindex(seo))
			.contentType(new MediaType("text", "plain", StandardCharsets.UTF_8))
			.body(robots(seo.getOrDefault("seo.robots_extra", "")));
	}

	/**
	 * 기본 규칙 뒤·Sitemap 앞에 A-211 추가 규칙(원문 P-902). 이름 붙은 그룹이 있으면 그 크롤러는 * 그룹을 읽지 않으므로, 추가 규칙의 User-agent 줄 묶음(사이의
	 * 주석은 묶음을 끊지 않는다) 바로 뒤마다 기본 Disallow 를 되풀이한다 — 그룹을 합치는 파서(RFC 9309 2.2.1)에는 같은 규칙이 겹칠 뿐이고, 합치지 않는 파서
	 * (파이썬 robotparser 등)도 그 그룹에서 기본 규칙을 읽는다(6-B 검토 M-1). Allow 는 저장 때 거부했다.
	 */
	private String robots(String extra) {
		StringBuilder b = new StringBuilder("User-agent: *\n").append(ROBOTS);
		boolean agents = false;
		for (String line : extra.lines().toList()) {
			boolean agent = AGENT.matcher(line).matches();
			if (agents && !agent && !line.startsWith("#")) {
				b.append(ROBOTS);
				agents = false;
			}
			b.append(line).append('\n');
			agents |= agent;
		}
		if (agents) {
			b.append(ROBOTS);
		}
		return b.append("Sitemap: ").append(links.link("/sitemap.xml", null)).append('\n').toString();
	}

	private static ResponseEntity.BodyBuilder noindex(ResponseEntity.BodyBuilder b, boolean on) {
		return on ? b.header(ShellController.ROBOTS_TAG, "noindex") : b;
	}

	private Map<String, String> seo() {
		Map<String, String> values = new HashMap<>();
		jdbc.sql(SEO).query(rs -> {
			values.put(rs.getString(1), rs.getString(2));
		});
		return values;
	}

	byte[] bytes() {
		return built().bytes();
	}

	/**
	 * 만든 바이트를 ttl 동안 쓴다(PD-16, RD-11 (가)). 만들기는 한 번에 하나다: 옛 바이트가 있으면 다른 요청은 기다리지 않고 옛 바이트를 쓰고, 처음이면
	 * 진행 중인 만들기를 기다린다. 만들기가 실패(DB 오류)하면 캐시하지 않는다.
	 */
	private Built built() {
		Built c = cached;
		if (c != null && System.nanoTime() - c.at() < ttl) {
			return c;
		}
		if (c != null && !building.tryLock()) {
			return c;
		}
		if (c == null) {
			building.lock();
		}
		try {
			c = cached;
			if (c == null || System.nanoTime() - c.at() >= ttl) {
				try {
					c = new Built(build(), ShellController.noindex(seo()), System.nanoTime());
					cached = c;
				}
				catch (DataAccessException e) {
					// 옛 바이트가 있으면 그것을 낸다 — 캐시는 그대로라 다음 요청이 다시 시도한다. 처음이면 아래 처리기가 503
					if (c == null) {
						throw e;
					}
					log.error("sitemap 다시 만들기가 실패했습니다 — 옛 바이트를 냅니다", e);
				}
			}
			return c;
		}
		finally {
			building.unlock();
		}
	}

	/** DB 오류는 껍데기와 같은 503 고정 문구다(→ failover). */
	@ExceptionHandler(DataAccessException.class)
	ResponseEntity<byte[]> dbFailed(DataAccessException e) {
		log.error("sitemap 질의가 실패했습니다", e);
		return ShellController.unavailable();
	}

	private byte[] build() {
		record Row(String board, UUID post) {
		}
		List<String> paths = new ArrayList<>(List.of("/"));
		paths.addAll(jdbc.sql(PAGES).param(total).query((rs, n) -> "/" + rs.getString(1)).list());
		String last = null;
		for (Row r : jdbc.sql(POSTS).params(BoardAccess.binds(null, perBoard, total))
			.query((rs, n) -> new Row(rs.getString(1), rs.getObject(2, UUID.class)))
			.list()) {
			if (!r.board().equals(last)) {
				paths.add("/board/" + r.board());
				last = r.board();
			}
			if (r.post() != null) {
				paths.add("/board/" + r.board() + "/" + r.post());
			}
		}
		if (mode == SiteMode.SHOP) {
			paths.add("/shop");
			paths.addAll(jdbc.sql(CATEGORIES).param(total).query((rs, n) -> "/shop/c/" + rs.getString(1)).list());
			paths.addAll(jdbc.sql(PRODUCTS).param(Math.min(products, total)).query((rs, n) -> "/shop/p/" + rs.getString(1)).list());
		}
		return xml(paths.subList(0, Math.min(paths.size(), total)));
	}

	/** JDK XMLStreamWriter 가 글자를 이스케이프한다. */
	private byte[] xml(List<String> paths) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try {
			XMLStreamWriter w = XMLOutputFactory.newDefaultFactory().createXMLStreamWriter(out, "UTF-8");
			w.writeStartDocument("UTF-8", "1.0");
			w.writeStartElement("urlset");
			w.writeDefaultNamespace(NS);
			for (String p : paths) {
				w.writeStartElement("url");
				w.writeStartElement("loc");
				w.writeCharacters(links.link(p, null).toString());
				w.writeEndElement();
				w.writeEndElement();
			}
			w.writeEndElement();
			w.writeEndDocument();
			w.close();
		}
		catch (XMLStreamException e) {
			throw new IllegalStateException(e);
		}
		return out.toByteArray();
	}
}
