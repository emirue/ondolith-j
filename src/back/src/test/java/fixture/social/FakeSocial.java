package fixture.social;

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
 * 127.0.0.1:0 의 가짜 인가 서버(소셜 로그인 스펙 「시험은 127.0.0.1 의 가짜 인가 서버로만」). 경로는 /{provider}/token·/{provider}/userinfo 다.
 * 코드가 곧 식별자다: 코드 {@code uid-7} 의 토큰은 {@code tok-uid-7}, 그 사용자 정보의 식별자는 {@code 7}. 응답 모양은 프로바이더마다 공식 문서의 꼴이다
 * (구글 sub, 카카오 숫자 id, 네이버 response.id·문자열 expires_in). 코드 {@code bad} 는 토큰 400, {@code slow} 는 2초 늦게 답한다.
 * 인가 화면(/authorize)은 없다 — 시험이 브라우저 대신 콜백을 부른다. 값은 모두 누가 봐도 가짜다.
 */
public final class FakeSocial {

	/** 토큰 400 응답의 설명 — 로그·화면에 나오면 안 되는 글. */
	public static final String LEAK = "provider-says-LEAK-9f3a";

	/** 받은 토큰 요청 하나(본문은 디코딩한 폼). */
	public record Seen(String provider, Map<String, String> form) {
	}

	public static final List<Seen> TOKEN_REQUESTS = new CopyOnWriteArrayList<>();

	private static HttpServer server;

	private FakeSocial() {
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
				Thread t = new Thread(r, "fake-social");
				t.setDaemon(true);
				return t;
			}));
			server.createContext("/", FakeSocial::handle);
			server.start();
		}
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	private static void handle(HttpExchange x) throws IOException {
		String[] parts = x.getRequestURI().getPath().split("/");
		String provider = parts.length > 1 ? parts[1] : "";
		String what = parts.length > 2 ? parts[2] : "";
		try (x) {
			if (what.equals("token") && x.getRequestMethod().equals("POST")) {
				Map<String, String> form = form(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
				TOKEN_REQUESTS.add(new Seen(provider, form));
				String code = form.getOrDefault("code", "");
				if (code.equals("slow")) {
					Thread.sleep(2000);
				}
				if (!code.startsWith("uid-")) {
					send(x, 400, "{\"error\":\"invalid_grant\",\"error_description\":\"" + LEAK + "\"}");
					return;
				}
				String expires = provider.equals("naver") ? "\"3600\"" : "3600";
				send(x, 200, "{\"access_token\":\"tok-" + code + "\",\"token_type\":\"" + (provider.equals("naver") ? "bearer" : "Bearer")
						+ "\",\"expires_in\":" + expires + "}");
				return;
			}
			if (what.equals("userinfo") && x.getRequestMethod().equals("GET")) {
				String auth = x.getRequestHeaders().getFirst("Authorization");
				if (auth == null || !auth.startsWith("Bearer tok-uid-")) {
					send(x, 401, "{\"error\":\"invalid_token\"}");
					return;
				}
				String uid = auth.substring("Bearer tok-uid-".length());
				String body = switch (provider) {
					case "google" -> "{\"sub\":\"" + uid + "\"}";
					case "kakao" -> "{\"id\":" + uid + ",\"connected_at\":\"2026-12-17T00:00:00Z\"}";
					default -> "{\"resultcode\":\"00\",\"message\":\"success\",\"response\":{\"id\":\"" + uid + "\"}}";
				};
				send(x, 200, body);
				return;
			}
			send(x, 404, "{}");
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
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
		x.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
		x.sendResponseHeaders(status, b.length);
		x.getResponseBody().write(b);
	}
}
