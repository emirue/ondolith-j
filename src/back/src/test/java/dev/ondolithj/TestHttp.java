package dev.ondolithj;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.SubmissionPublisher;
import java.util.function.Supplier;
import org.springframework.context.ConfigurableApplicationContext;

/** 시험용 HTTP 도우미. 쿠키를 기억하고, 요청하면 XSRF-TOKEN 쿠키를 X-XSRF-TOKEN 헤더로 붙인다(프런트와 같은 방식). */
public final class TestHttp {

	private final String base;
	private final CookieManager cookies = new CookieManager();
	private final HttpClient client;

	public TestHttp(String base) {
		this.base = base;
		this.client = HttpClient.newBuilder().cookieHandler(cookies).build();
	}

	public static TestHttp of(ConfigurableApplicationContext ctx) {
		// localhost 는 ::1 로 풀릴 수 있어 다른 프로세스로 갈 수 있다. 루프백 IPv4 로 고정한다
		return new TestHttp("http://127.0.0.1:" + ctx.getEnvironment().getProperty("local.server.port"));
	}

	public HttpResponse<String> get(String path) throws IOException, InterruptedException {
		return client.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.ofString());
	}

	public HttpResponse<String> get(String path, String accept) throws IOException, InterruptedException {
		return client.send(HttpRequest.newBuilder(URI.create(base + path)).header("Accept", accept).build(),
				HttpResponse.BodyHandlers.ofString());
	}

	/** 머리를 붙여 GET. Host 는 시험 JVM 의 jdk.httpclient.allowRestrictedHeaders=host(surefire argLine)로 보낸다. */
	public HttpResponse<String> get(String path, Map<String, String> headers) throws IOException, InterruptedException {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
		headers.forEach(b::header);
		return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
	}

	/** 본문 없이 보내고 본문을 바이트로 받는다(사진 서빙 — GET·HEAD 등). CSRF 헤더를 붙이지 않는다. */
	public HttpResponse<byte[]> bytes(String method, String path) throws IOException, InterruptedException {
		return client.send(HttpRequest.newBuilder(URI.create(base + path)).method(method, HttpRequest.BodyPublishers.noBody())
			.build(), HttpResponse.BodyHandlers.ofByteArray());
	}

	/** CSRF 없이 보낸다. */
	public HttpResponse<String> postRaw(String path, String json) throws IOException, InterruptedException {
		return client.send(json(path, json).build(), HttpResponse.BodyHandlers.ofString());
	}

	/** 먼저 GET /api/health 로 토큰 쿠키를 받고, 그 값을 헤더로 붙여 보낸다. */
	public HttpResponse<String> post(String path, String json) throws IOException, InterruptedException {
		return client.send(withToken(path, json).build(), HttpResponse.BodyHandlers.ofString());
	}

	/** post 와 같고 머리를 더한다. Host 는 시험 JVM 의 jdk.httpclient.allowRestrictedHeaders=host(surefire argLine)로 보낸다. */
	public HttpResponse<String> post(String path, String json, Map<String, String> headers)
			throws IOException, InterruptedException {
		HttpRequest.Builder b = withToken(path, json);
		headers.forEach(b::header);
		return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
	}

	/** post 와 같다. 토큰은 보내기 전에 받아 두고, 요청마다 시한을 건다(동시 요청 시험이 멈추지 않게). */
	public CompletableFuture<HttpResponse<String>> postAsync(String path, String json, Duration timeout)
			throws IOException, InterruptedException {
		return client.sendAsync(withToken(path, json).timeout(timeout).build(), HttpResponse.BodyHandlers.ofString());
	}

	private HttpRequest.Builder withToken(String path, String json) throws IOException, InterruptedException {
		String token = xsrf();
		if (token == null) {
			get("/api/health");
			token = xsrf();
		}
		HttpRequest.Builder b = json(path, json);
		if (token != null) {
			b.header("X-XSRF-TOKEN", token);
		}
		return b;
	}

	/**
	 * 본문 바이트를 그대로 보낸다. chunked 면 길이를 모르는 게시자라 Transfer-Encoding: chunked 가 된다(HTTP/1.1 고정).
	 * csrf 면 post 와 같은 토큰 헤더를 붙인다. headers 는 「이름: 값」 줄이다(headersOnly 와 같다).
	 */
	public HttpResponse<String> send(String method, String path, String contentType, byte[] body, boolean chunked,
			boolean csrf, String... headers) throws IOException, InterruptedException {
		HttpRequest.BodyPublisher p = chunked
				? HttpRequest.BodyPublishers.ofInputStream(() -> new java.io.ByteArrayInputStream(body))
				: HttpRequest.BodyPublishers.ofByteArray(body);
		return client.send(raw(method, path, contentType, p, csrf, headers).build(), HttpResponse.BodyHandlers.ofString());
	}

	/**
	 * send 의 chunked 꼴을 비동기로 — 시험이 내주는 스트림이 멈추면 요청도 그 자리에서 멈춘다(바쁨 시험). ofInputStream 은 다음 조각을
	 * 미리 읽느라 막히면 앞 조각도 내보내지 않아서(서버가 요청을 받지 못했다), 따로 스레드가 읽은 조각마다 바로 내준다.
	 */
	public CompletableFuture<HttpResponse<String>> sendStream(String method, String path, String contentType,
			Supplier<InputStream> body, boolean csrf, String... headers) throws IOException, InterruptedException {
		Flow.Publisher<ByteBuffer> chunks = subscriber -> {
			SubmissionPublisher<ByteBuffer> p = new SubmissionPublisher<>();
			p.subscribe(subscriber);
			Thread.ofPlatform().daemon().start(() -> {
				try (InputStream in = body.get()) {
					byte[] buf = new byte[8192];
					for (int n; (n = in.read(buf)) >= 0;) {
						if (n > 0) {
							p.submit(ByteBuffer.wrap(Arrays.copyOf(buf, n)));
						}
					}
					p.close();
				}
				catch (IOException e) {
					p.closeExceptionally(e);
				}
			});
		};
		return client.sendAsync(raw(method, path, contentType, HttpRequest.BodyPublishers.fromPublisher(chunks), csrf, headers).build(),
				HttpResponse.BodyHandlers.ofString());
	}

	/** get 을 비동기로(잠금을 기다리는 요청 시험). 60초 시한. */
	public CompletableFuture<HttpResponse<String>> getAsync(String path) {
		return client.sendAsync(HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(60)).build(),
				HttpResponse.BodyHandlers.ofString());
	}

	/** 본문 없이 CSRF 헤더를 붙여 비동기로 보낸다(DELETE 동시 요청 시험). 60초 시한. */
	public CompletableFuture<HttpResponse<String>> sendAsync(String method, String path) throws IOException, InterruptedException {
		return client.sendAsync(raw(method, path, "application/json", HttpRequest.BodyPublishers.noBody(), true)
			.timeout(Duration.ofSeconds(60)).build(), HttpResponse.BodyHandlers.ofString());
	}

	private HttpRequest.Builder raw(String method, String path, String contentType, HttpRequest.BodyPublisher p,
			boolean csrf, String... headers) throws IOException, InterruptedException {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).version(HttpClient.Version.HTTP_1_1)
			.header("Content-Type", contentType).method(method, p);
		for (String h : headers) {
			int colon = h.indexOf(':');
			b.header(h.substring(0, colon), h.substring(colon + 1).strip());
		}
		if (csrf) {
			if (xsrf() == null) {
				get("/api/health");
			}
			b.header("X-XSRF-TOKEN", xsrf());
		}
		return b;
	}

	/**
	 * 원시 소켓으로 요청 줄과 머리만 보내고 본문은 한 바이트도 보내지 않는다. 5초 안에 온 응답 줄의 상태, 없으면 -1 —
	 * 서버가 본문을 기다리면 -1 이다(1-C3 스펙 2.3). 쿠키·CSRF 는 부르는 쪽이 머리 줄로 넣는다(이 클라이언트의 쿠키를 쓰지 않는다).
	 */
	public int headersOnly(String method, String path, String... headerLines) throws IOException {
		URI u = URI.create(base);
		try (Socket s = new Socket(u.getHost(), u.getPort())) {
			s.setSoTimeout(5000);
			StringBuilder req = new StringBuilder(method + " " + path + " HTTP/1.1\r\nHost: " + u.getAuthority() + "\r\n");
			for (String h : headerLines) {
				req.append(h).append("\r\n");
			}
			s.getOutputStream().write(req.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1));
			s.getOutputStream().flush();
			String line = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1)).readLine();
			return line == null ? -1 : Integer.parseInt(line.split(" ")[1]);
		}
		catch (SocketTimeoutException e) {
			return -1;
		}
	}

	/** 이름이 같은 쿠키 값. 없으면 null. */
	public String cookie(String name) {
		return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals(name))
			.map(HttpCookie::getValue).findFirst().orElse(null);
	}

	/** 쿠키를 직접 심는다(세션 고정 시험: 공격자가 정한 값). */
	public void plant(String name, String value) {
		HttpCookie c = new HttpCookie(name, value);
		c.setPath("/");
		c.setVersion(0);
		cookies.getCookieStore().add(URI.create(base), c);
	}

	public void forget(String name) {
		cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals(name)).toList()
			.forEach(c -> cookies.getCookieStore().remove(null, c));
	}

	public String xsrf() {
		return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
			.map(HttpCookie::getValue).findFirst().orElse(null);
	}

	private HttpRequest.Builder json(String path, String json) {
		return HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(json));
	}
}
