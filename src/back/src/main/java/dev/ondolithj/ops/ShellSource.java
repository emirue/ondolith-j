package dev.ondolithj.ops;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 공개 HTML 껍데기(4-D 스펙 PD-6~8). 설정 파일의 ondolithj.shell-url 아래 판별 경로(jar 판/index.html)에서 가져와 60초 쓰고, 지나면 뒤에서 하나만
 * If-None-Match 로 다시 묻는다 — 그동안 요청은 옛 값을 쓴다. 실패하면 5초 쉰다. 부르기는 TossGateway.call 꼴이다(리다이렉트 없음, 총 시한, 몸 상한).
 * 요청의 경로·쿼리·헤더는 가져오는 주소에 들어가지 않는다. 주소·판이 규칙 밖이거나 없으면 꺼진다(문서 요청 503 → CloudFront failover).
 */
@Component
public class ShellSource {

	/**
	 * 가져온 껍데기. 위치 넷은 `<html` 바로 뒤, title 내용의 시작·끝과 </head> 의 시작이다(바이트). version 은 껍데기의 ondolith-version
	 * 메타(규칙 밖이면 null), fetchedAt 은 마지막으로 받거나 304 로 확인한 시각, checkedAt 은 그때의 System.nanoTime 이다(TTL).
	 */
	public record Shell(byte[] bytes, int htmlAt, int titleStart, int titleEnd, int headEnd, String version, String etag,
			Instant fetchedAt, long checkedAt) {

		/**
		 * 위치로 잘라 이어 붙인다: 앞 + html 속성 + 그다음 + title + 가운데 + meta + 뒤. 셋 다 부르는 쪽이 만든 글이다. 다시 직렬화하지 않는다(PD-8).
		 * html 속성은 `<html` 바로 뒤에 들어간다 — 따옴표 안의 > 를 헤아리지 않고, 껍데기에 같은 속성이 있으면 앞의 것(우리 값)이 이긴다(PD-15).
		 */
		public byte[] render(String html, String title, String meta) {
			ByteArrayOutputStream out = new ByteArrayOutputStream(bytes.length + 4096);
			out.write(bytes, 0, htmlAt);
			out.writeBytes(html.getBytes(StandardCharsets.UTF_8));
			out.write(bytes, htmlAt, titleStart - htmlAt);
			out.writeBytes(title.getBytes(StandardCharsets.UTF_8));
			out.write(bytes, titleEnd, headEnd - titleEnd);
			out.writeBytes(meta.getBytes(StandardCharsets.UTF_8));
			out.write(bytes, headEnd, bytes.length - headEnd);
			return out.toByteArray();
		}

		Shell checked() {
			return new Shell(bytes, htmlAt, titleStart, titleEnd, headEnd, version, etag, Instant.now(), System.nanoTime());
		}
	}

	private static final Logger log = LoggerFactory.getLogger(ShellSource.class);

	/** jar 판과 껍데기 판 글자(PD-7). . 과 .. 은 경로 마디가 되므로 거부한다. */
	static final Pattern VERSION = Pattern.compile("^(?!\\.{1,2}$)[0-9A-Za-z.+-]{1,64}$");

	static final int MAX_BODY = 256 * 1024;

	static final Duration TIMEOUT = Duration.ofSeconds(3);

	// 마디마다 영문·숫자·._- 이고 . 으로 시작하지 않는다(./.. 과 %2e 꼴을 막는다). / 로 끝난다
	private static final Pattern PATH = Pattern.compile("^(/[A-Za-z0-9_-][A-Za-z0-9._-]*)*/$");

	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
		.followRedirects(HttpClient.Redirect.NEVER).build();

	/** null 이면 꺼짐. */
	private final URI target;

	private final long ttl;

	private final long pause;

	private volatile Shell cached;

	// 아래 셋은 this 로 잠근다
	private CompletableFuture<Shell> inflight;

	private long resumeAt = System.nanoTime();

	private long nextWarn = System.nanoTime();

	@Autowired
	ShellSource(@Value("${ondolithj.shell-url}") String url, ObjectProvider<BuildProperties> build) {
		this(url, build.getIfAvailable() == null ? "dev" : build.getIfAvailable().getVersion(), Duration.ofSeconds(60),
				Duration.ofSeconds(5));
	}

	ShellSource(String url, String jarVersion, Duration ttl, Duration pause) {
		this.ttl = ttl.toNanos();
		this.pause = pause.toNanos();
		if (url.isEmpty()) {
			log.warn("ondolithj.shell-url 이 없어 공개 HTML 껍데기가 꺼져 있습니다 — 문서 요청은 503 입니다");
			this.target = null;
		}
		else if (!VERSION.matcher(jarVersion).matches()) {
			check(url);
			log.warn("jar 판이 판별 경로 규칙에 맞지 않아 공개 HTML 껍데기가 꺼져 있습니다 — 문서 요청은 503 입니다");
			this.target = null;
		}
		else {
			this.target = URI.create(check(url) + jarVersion + "/index.html");
		}
	}

	/**
	 * 설정 값 검사(PD-6). 어기면 기동이 멈춘다. 문구에 값을 싣지 않고 원인도 잇지 않는다(URI 예외 문구에 값이 든다).
	 * /assets/ 밖이면 기본 동작이 이 서버라 자기를 부르는 고리가 된다 — 호스트와 관계없다.
	 */
	static String check(String value) {
		URI u;
		try {
			u = new URI(value);
		}
		catch (URISyntaxException e) {
			throw bad("절대 URL 이 아님");
		}
		if (!u.isAbsolute() || u.isOpaque() || u.getHost() == null) {
			throw bad("절대 URL 이 아님");
		}
		if (!"https".equals(u.getScheme()) && !("http".equals(u.getScheme()) && loopback(u.getHost()))) {
			throw bad("https 가 아님(http 는 루프백 IP 리터럴만)");
		}
		if (u.getRawUserInfo() != null || u.getRawQuery() != null || u.getRawFragment() != null) {
			throw bad("userinfo·쿼리·조각이 있음");
		}
		if (!PATH.matcher(u.getRawPath()).matches()) {
			throw bad("경로가 / 로 끝나지 않거나 마디에 영문·숫자·._- 밖의 글자·. 으로 시작하는 마디가 있음");
		}
		if (!u.getRawPath().startsWith("/assets/")) {
			throw bad("경로가 /assets/ 로 시작하지 않음");
		}
		return value;
	}

	private static boolean loopback(String host) {
		try {
			return InetAddress.ofLiteral(host).isLoopbackAddress();
		}
		catch (IllegalArgumentException e) {
			return false;
		}
	}

	private static IllegalArgumentException bad(String why) {
		return new IllegalArgumentException("ondolithj.shell-url: " + why);
	}

	/** 쓸 껍데기. 없으면(꺼짐·처음 가져오기 실패·쉬는 중) 비어 있다. 옛 값이 있으면 기다리지 않는다. */
	public Optional<Shell> current() {
		if (target == null) {
			return Optional.empty();
		}
		Shell s = cached;
		if (s != null && System.nanoTime() - s.checkedAt() < ttl) {
			return Optional.of(s);
		}
		CompletableFuture<Shell> f = refresh();
		if (s != null || f == null) {
			return Optional.ofNullable(s);
		}
		return Optional.ofNullable(f.join());
	}

	/** 마지막으로 가져온 껍데기(A-602). 가져오기를 부르지 않는다. */
	public Optional<Shell> last() {
		return Optional.ofNullable(cached);
	}

	/** 기동이 끝나면 한 번 미리 가져온다. 기다리지 않는다 — 실패해도 WARN 만 남고 계속 뜬다. */
	@EventListener(ApplicationReadyEvent.class)
	public void prefetch() {
		if (target != null) {
			refresh();
		}
	}

	/** 진행 중인 가져오기를 함께 쓰거나 새로 하나 시작한다. 쉬는 중이면 null. */
	private synchronized CompletableFuture<Shell> refresh() {
		CompletableFuture<Shell> f = inflight;
		if (f == null) {
			if (System.nanoTime() - resumeAt < 0) {
				return null;
			}
			CompletableFuture<Shell> started = new CompletableFuture<>();
			f = started;
			inflight = started;
			// 해석이 예외로 끝나도 inflight 가 남지 않게 whenComplete 로 닫는다
			fetch(cached).whenComplete((shell, e) -> settle(started, e == null ? shell : fail("껍데기를 읽지 못함")));
		}
		return f;
	}

	private synchronized void settle(CompletableFuture<Shell> f, Shell shell) {
		inflight = null;
		if (shell != null) {
			cached = shell;
		}
		else {
			resumeAt = System.nanoTime() + pause;
		}
		f.complete(shell);
	}

	/** 실패는 null 로 끝난다(예외로 끝나지 않는다). 시한이 지나면 보내기를 취소한다 — HttpRequest.timeout 은 몸 읽기를 덮지 않는다. */
	private CompletableFuture<Shell> fetch(Shell old) {
		CompletableFuture<HttpResponse<byte[]>> send;
		try {
			HttpRequest.Builder b = HttpRequest.newBuilder(target).GET();
			if (old != null && old.etag() != null) {
				b.header("If-None-Match", old.etag());
			}
			send = HTTP.sendAsync(b.build(), HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), MAX_BODY));
		}
		catch (RuntimeException e) {
			return CompletableFuture.completedFuture(fail("요청을 만들 수 없음"));
		}
		return send.copy().orTimeout(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS).handle((r, e) -> {
			if (e != null) {
				send.cancel(true);
				return fail("연결 실패·시한 초과·몸 상한 초과");
			}
			return parse(r, old);
		});
	}

	private Shell parse(HttpResponse<byte[]> r, Shell old) {
		if (r.statusCode() == 304 && old != null) {
			return old.checked();
		}
		if (r.statusCode() != 200) {
			return fail("상태 " + r.statusCode());
		}
		// 304 에는 Content-Type 이 없을 수 있어 200 에만 본다
		if (!r.headers().firstValue("Content-Type").orElse("").toLowerCase(Locale.ROOT).startsWith("text/html")) {
			return fail("Content-Type 이 text/html 이 아님");
		}
		byte[] b = r.body();
		int html = once(b, "<html");
		int open = once(b, "<title>");
		int close = once(b, "</title>");
		int head = once(b, "</head>");
		// <html 뒤가 공백이나 > 여야 시작 태그다(<htmlx 가 아니다)
		int at = html + "<html".length();
		if (html < 0 || open < 0 || close < 0 || head < 0 || !(at < open && open < close && close < head)
				|| !(b[at] == '>' || b[at] == ' ' || b[at] == '\t' || b[at] == '\n' || b[at] == '\r' || b[at] == '\f')) {
			return fail("<html·<title>·</title>·</head> 가 한 번씩 차례대로 있지 않음");
		}
		Element meta = Jsoup.parse(new String(b, StandardCharsets.UTF_8)).selectFirst("meta[name=ondolith-version]");
		String version = meta == null ? null : meta.attr("content");
		return new Shell(b, at, open + "<title>".length(), close, head,
				version != null && VERSION.matcher(version).matches() ? version : null, r.headers().firstValue("ETag").orElse(null),
				Instant.now(), System.nanoTime());
	}

	/** needle(소문자 ASCII)이 정확히 한 번 있으면 그 위치, 아니면 -1. ASCII 대소문자를 무시한다. */
	private static int once(byte[] b, String needle) {
		int i = find(b, needle, 0);
		return i >= 0 && find(b, needle, i + 1) < 0 ? i : -1;
	}

	private static int find(byte[] b, String needle, int from) {
		outer: for (int i = from; i <= b.length - needle.length(); i++) {
			for (int j = 0; j < needle.length(); j++) {
				int c = b[i + j];
				if (c >= 'A' && c <= 'Z') {
					c += 'a' - 'A';
				}
				if (c != needle.charAt(j)) {
					continue outer;
				}
			}
			return i;
		}
		return -1;
	}

	/** WARN 은 분당 한 줄이다. 주소·응답 몸은 찍지 않는다. */
	private synchronized Shell fail(String why) {
		long now = System.nanoTime();
		if (now - nextWarn >= 0) {
			log.warn("공개 HTML 껍데기를 가져오지 못했습니다: {} (1분 동안 다시 찍지 않습니다)", why);
			nextWarn = now + TimeUnit.MINUTES.toNanos(1);
		}
		return null;
	}
}
