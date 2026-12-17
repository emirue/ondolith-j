package fixture.turnstile;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/**
 * 127.0.0.1:0 의 가짜 siteverify(6-G). 응답은 토큰이 정한다 — Cloudflare 문서(server-side-validation, 2026-12-17 확인)의 꼴이다:
 * {@code pass…} 통과, {@code reject} invalid-input-response, {@code dup} timeout-or-duplicate, {@code badsecret} invalid-input-secret,
 * {@code newcode} 모르는 코드, {@code http500} 상태 500, {@code junk} JSON 이 아닌 몸, {@code slow} 2초 뒤 통과. {@link #down} 이면 주소가 닫힌 포트다.
 */
public final class FakeTurnstile {

	/** 받은 요청의 폼(디코딩). */
	public static final List<Map<String, String>> REQUESTS = new CopyOnWriteArrayList<>();

	public static volatile boolean down;

	private static HttpServer server;

	private FakeTurnstile() {
	}

	public static synchronized String base() {
		if (server == null) {
			try {
				server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			}
			catch (IOException e) {
				throw new IllegalStateException(e);
			}
			server.setExecutor(Executors.newCachedThreadPool(r -> {
				Thread t = new Thread(r, "fake-turnstile");
				t.setDaemon(true);
				return t;
			}));
			server.createContext("/siteverify", FakeTurnstile::handle);
			server.start();
		}
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	private static void handle(HttpExchange x) throws IOException {
		try (x) {
			Map<String, String> form = form(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			REQUESTS.add(form);
			String token = form.getOrDefault("response", "");
			if (token.equals("slow")) {
				Thread.sleep(2000);
			}
			switch (token) {
				case "reject" -> send(x, 200, failure("invalid-input-response"));
				case "dup" -> send(x, 200, failure("timeout-or-duplicate"));
				case "badsecret" -> send(x, 200, failure("invalid-input-secret"));
				case "newcode" -> send(x, 200, failure("something-new"));
				case "http500" -> send(x, 500, "{}");
				case "junk" -> send(x, 200, "<html>not json</html>");
				default -> send(x, 200, token.startsWith("pass") || token.equals("slow")
						? "{\"success\":true,\"challenge_ts\":\"2026-12-17T00:00:00.000Z\",\"hostname\":\"site.ondolith.test\",\"error-codes\":[]}"
						: failure("invalid-input-response"));
			}
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private static String failure(String code) {
		return "{\"success\":false,\"error-codes\":[\"" + code + "\"]}";
	}

	private static Map<String, String> form(String body) {
		Map<String, String> out = new HashMap<>();
		for (String pair : body.split("&")) {
			int i = pair.indexOf('=');
			if (i > 0) {
				out.put(URLDecoder.decode(pair.substring(0, i), StandardCharsets.UTF_8),
						URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
			}
		}
		return out;
	}

	private static void send(HttpExchange x, int status, String body) throws IOException {
		byte[] b = body.getBytes(StandardCharsets.UTF_8);
		x.getResponseHeaders().set("Content-Type", "application/json");
		x.sendResponseHeaders(status, b.length);
		x.getResponseBody().write(b);
	}
}
