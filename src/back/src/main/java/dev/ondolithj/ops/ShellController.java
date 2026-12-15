package dev.ondolithj.ops;

import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.ops.ShellSource.Shell;
import io.swagger.v3.oas.annotations.Hidden;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

/**
 * 공개 HTML 껍데기(4-D 스펙 PD-3·4·10~12). 요청자를 보지 않는다 — 처리기에 Actor·세션·요청 매개변수가 없고 모든 판정이 익명이다. 경로표는 셋이다:
 * 내용 경로, 앱 경로(App.tsx 의 나머지 — 200 + noindex), 나머지(404 껍데기 — 여러 마디는 ApiErrors 가 넘겨받는다). 껍데기가 없거나 DB 가
 * 실패하면 503 이다(CloudFront failover). 응답은 Content-Type 을 정해 둔다 — 크롤러의 Accept 와 협상하지 않는다.
 */
@RestController
@Hidden
public class ShellController {

	private static final Logger log = LoggerFactory.getLogger(ShellController.class);

	private static final MediaType HTML = new MediaType("text", "html", StandardCharsets.UTF_8);

	private static final String NOINDEX = "<meta name=\"robots\" content=\"noindex\">";

	// 질의 하나로 제목·설명·JSON-LD 의 공개 값을 읽는다(/api/site 와 같은 공개 값)
	private static final String SETTINGS = "SELECT key, value FROM settings WHERE key IN ('site.name', 'site.description', 'business.name')";

	private final ShellSource shells;

	private final JdbcClient jdbc;

	ShellController(ShellSource shells, JdbcClient jdbc) {
		this.shells = shells;
		this.jdbc = jdbc;
	}

	/** 앱 경로(PD-4 ②): 제목은 사이트 이름, noindex. 설명·canonical·내용 OG 는 싣지 않는다. */
	@PublicApi
	@GetMapping({ "/login", "/password/reset", "/password/new", "/signup", "/verify", "/me", "/me/password", "/me/delete",
			"/board/{slug}/write", "/board/{slug}/{id}/edit", "/search", "/cart", "/checkout", "/checkout/success",
			"/checkout/fail", "/exchange/success", "/exchange/fail", "/shop/terms/{id}", "/orders", "/orders/guest",
			"/orders/{orderNo}", "/orders/{orderNo}/receipt", "/admin/**" })
	ResponseEntity<byte[]> app() {
		Optional<Shell> shell = shells.current();
		if (shell.isEmpty()) {
			return unavailable();
		}
		String name = settings().getOrDefault("site.name", "");
		return page(HttpStatus.OK, shell.get(), name, NOINDEX + site(name));
	}

	/** 404 껍데기(PD-4). 질의 없이 만든다 — 없음과 비공개가 바이트까지 같다. 요청 경로를 싣지 않는다. 껍데기가 없으면 503. */
	public ResponseEntity<byte[]> notFound() {
		return shells.current().map(s -> page(HttpStatus.NOT_FOUND, s, "찾을 수 없습니다", NOINDEX))
			.orElseGet(ShellController::unavailable);
	}

	/** DB 오류는 503(→ failover). 몸은 고정 문구다. */
	@ExceptionHandler(DataAccessException.class)
	ResponseEntity<byte[]> dbFailed(DataAccessException e) {
		log.error("공개 HTML 껍데기의 질의가 실패했습니다", e);
		return unavailable();
	}

	private Map<String, String> settings() {
		Map<String, String> values = new HashMap<>();
		jdbc.sql(SETTINGS).query(rs -> {
			values.put(rs.getString(1), rs.getString(2));
		});
		return values;
	}

	private static ResponseEntity<byte[]> page(HttpStatus status, Shell shell, String title, String meta) {
		return ResponseEntity.status(status).contentType(HTML).body(shell.render(text(title), meta));
	}

	private static ResponseEntity<byte[]> unavailable() {
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(new MediaType("text", "plain", StandardCharsets.UTF_8))
			.body("잠시 뒤 다시 시도하세요".getBytes(StandardCharsets.UTF_8));
	}

	/** 모든 껍데기(404 밖)의 사이트 메타. */
	private static String site(String name) {
		return meta("property", "og:site_name", name) + meta("name", "twitter:card", "summary");
	}

	/** 속성 값은 늘 큰따옴표 안이다. key 는 코드의 상수만 온다. */
	private static String meta(String attr, String key, String value) {
		return "<meta " + attr + "=\"" + key + "\" content=\"" + text(value) + "\">";
	}

	/** <title> 내용·속성 값(PD-11 ①②): 제어 문자를 공백으로 바꾼 뒤 HtmlUtils 로 이스케이프한다. */
	static String text(String value) {
		return HtmlUtils.htmlEscape(value.replaceAll("[\\x00-\\x1F\\x7F]", " "), "UTF-8");
	}
}
