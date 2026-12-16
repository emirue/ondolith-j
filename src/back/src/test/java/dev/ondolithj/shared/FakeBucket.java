package dev.ondolithj.shared;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 루프백 가짜 S3 버킷(6-F2, R4). 업로드 저장소가 부르는 넷(PUT·GET·HEAD·DELETE)만 안다. 너그럽지 않다 — SDK 가 실제 보내는 꼴을 풀어 저장한다:
 * <ul>
 * <li>SigV4 {@code Authorization} 이 있고 Credential 의 access key·리전·서비스가 설정과 같아야 한다(서명 값 자체는 검증하지 않는다).</li>
 * <li>몸은 {@code x-amz-content-sha256} 갈래대로 푼다: 16진 해시면 SHA-256 대조, {@code STREAMING-AWS4-HMAC-SHA256-PAYLOAD} 면 aws-chunked 를
 * 청크 서명 줄째 풀고 {@code x-amz-decoded-content-length} 와 대조, {@code UNSIGNED-PAYLOAD} 면 그대로. 그 밖(트레일러 갈래 포함)은 400.</li>
 * <li>체크섬 머리({@code x-amz-checksum-*}·{@code x-amz-sdk-checksum-algorithm}·{@code Content-MD5})와 {@code Range} 는 400 — 저장소는 보내지
 * 않는다(체크섬 WHEN_REQUIRED, Range 는 Spring 이 몸 위에서 한다).</li>
 * </ul>
 * 오류는 S3 XML({@code <Error><Code>})이고 {@code <Message>} 에 {@link #MESSAGE} 를 넣는다 — 그 글자가 응답·작업 로그에 새지 않는지 시험이 본다.
 */
public final class FakeBucket implements AutoCloseable {

	/** 서버 문장 표지. 응답·작업 로그에 이 글자가 있으면 서버 메시지가 샌 것이다. */
	public static final String MESSAGE = "fake-s3-server-says-6f2";

	public record Seen(String method, String host, String path, String authorization, String contentSha256,
			Set<String> headers) {
	}

	record Obj(byte[] bytes, Instant modified) {
	}

	private static final Pattern AUTH = Pattern.compile(
			"AWS4-HMAC-SHA256 Credential=([^/]+)/(\\d{8})/([^/]+)/s3/aws4_request, ?SignedHeaders=([a-z0-9;-]+), ?Signature=[0-9a-f]{64}");

	private static final Pattern HEX64 = Pattern.compile("[0-9a-f]{64}");

	private static final Pattern CHUNK_SIG = Pattern.compile("chunk-signature=[0-9a-f]{64}");

	public final String bucket;

	public final String accessKey;

	public final String region;

	public final List<Seen> seen = new CopyOnWriteArrayList<>();

	/** 받아 둔 몸 갈래(x-amz-content-sha256 의 이름 — 16진 해시는 「sha256」). 어느 꼴을 풀었는지 시험이 본다. */
	public final List<String> modes = new CopyOnWriteArrayList<>();

	/** 있으면 모든 요청에 403 과 이 코드. */
	public volatile String rejectCode;

	/** 없는 키를 404 NoSuchKey 대신 403 AccessDenied 로 답한다 — AWS 에서 키에 s3:ListBucket 이 없을 때. */
	public volatile boolean missingDenied;

	/** 있으면 rejectCode 를 이 메서드(GET 등)에만 준다. */
	public volatile String rejectOnly;

	/** 있으면 모든 요청에 307 과 Location: 이 주소 + 경로. */
	public volatile String redirectTo;

	/** 이 메서드(PUT·DELETE 등)의 요청은 받아 둔 채 답하지 않는다 — 답하지 않는 버킷. null 로 바꾸면 놓아준다. */
	public volatile String hold;

	/** 참이면 PUT 의 몸에서 마지막 바이트를 빼고 둔 채 200 으로 답한다 — 2xx 를 믿으면 안 되는 버킷(6-F3 검토 I-1). */
	public volatile boolean truncate;

	/** 남은 수만큼 다음 PUT 에 503 SlowDown 으로 답한다(몸은 다 받은 뒤) — SDK 가 다시 보내게 한다(6-F3 검토 I-1). */
	public final AtomicInteger busy = new AtomicInteger();

	/** GET 마다 몸을 보낸 바이트 수(보내기가 끝나거나 끊긴 뒤). 받는 쪽이 남은 몸을 받았는지 본다. */
	public final List<Long> sent = new CopyOnWriteArrayList<>();

	private final Map<String, Obj> objects = new ConcurrentHashMap<>();

	private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

	private final HttpServer server;

	public FakeBucket(String bucket, String accessKey, String region) throws IOException {
		this.bucket = bucket;
		this.accessKey = accessKey;
		this.region = region;
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(threads);
		server.createContext("/", x -> {
			try {
				serve(x);
			}
			catch (Exception e) {
				// 받는 쪽이 끊었다
			}
			finally {
				x.close();
			}
		});
		server.start();
	}

	public int port() {
		return server.getAddress().getPort();
	}

	/** 경로 방식 엔드포인트(호스트·포트만). */
	public String endpoint() {
		return "http://127.0.0.1:" + port();
	}

	public Optional<byte[]> object(String key) {
		return Optional.ofNullable(objects.get(key)).map(Obj::bytes);
	}

	public Set<String> keys() {
		return new TreeSet<>(objects.keySet());
	}

	/** 버킷에 직접 둔다(로컬로 되돌린 뒤 버킷 파일이 보이는지 같은 시험). */
	public void put(String key, byte[] bytes) {
		objects.put(key, new Obj(bytes, Instant.now().truncatedTo(ChronoUnit.SECONDS)));
	}

	public Instant modified(String key) {
		return objects.get(key).modified();
	}

	@Override
	public void close() {
		server.stop(0);
		threads.shutdownNow();
	}

	private void serve(HttpExchange x) throws Exception {
		Headers h = x.getRequestHeaders();
		String host = h.getFirst("Host");
		Set<String> names = new TreeSet<>();
		h.keySet().forEach(k -> names.add(k.toLowerCase(Locale.ROOT)));
		seen.add(new Seen(x.getRequestMethod(), host, x.getRequestURI().getRawPath(), h.getFirst("Authorization"),
				h.getFirst("x-amz-content-sha256"), names));
		byte[] raw = x.getRequestBody().readAllBytes();
		while (x.getRequestMethod().equals(hold)) {
			Thread.sleep(10);
		}
		if (redirectTo != null) {
			x.getResponseHeaders().set("Location", redirectTo + x.getRequestURI().getRawPath());
			error(x, 307, "TemporaryRedirect");
			return;
		}
		if (rejectCode != null && (rejectOnly == null || rejectOnly.equals(x.getRequestMethod()))) {
			error(x, 403, rejectCode);
			return;
		}
		Matcher auth = AUTH.matcher(Optional.ofNullable(h.getFirst("Authorization")).orElse(""));
		if (!auth.matches() || h.getFirst("X-Amz-Date") == null) {
			error(x, 403, "AccessDenied");
			return;
		}
		if (!auth.group(1).equals(accessKey)) {
			error(x, 403, "InvalidAccessKeyId");
			return;
		}
		List<String> signed = List.of(auth.group(4).split(";"));
		if (!auth.group(3).equals(region) || !signed.containsAll(List.of("host", "x-amz-date", "x-amz-content-sha256"))) {
			error(x, 400, "AuthorizationHeaderMalformed");
			return;
		}
		if (names.stream().anyMatch(n -> n.startsWith("x-amz-checksum-") || n.equals("x-amz-sdk-checksum-algorithm")
				|| n.equals("content-md5") || n.equals("x-amz-trailer"))) {
			error(x, 400, "UnexpectedChecksum");
			return;
		}
		if (names.contains("range")) {
			error(x, 400, "UnexpectedRange");
			return;
		}
		// 가상 호스트(bucket.호스트) 또는 경로 방식(/bucket/key)
		String path = x.getRequestURI().getPath();
		String key;
		if (host != null && host.startsWith(bucket + ".")) {
			key = path.substring(1);
		}
		else {
			String[] p = path.substring(1).split("/", 2);
			if (!p[0].equals(bucket)) {
				error(x, 404, "NoSuchBucket");
				return;
			}
			key = p.length == 2 ? p[1] : "";
		}
		if (key.isEmpty()) {
			error(x, 400, "UnexpectedBucketCall");
			return;
		}
		switch (x.getRequestMethod()) {
			case "PUT" -> {
				byte[] body;
				try {
					body = decode(h, raw);
				}
				catch (IllegalArgumentException e) {
					error(x, 400, e.getMessage());
					return;
				}
				String mode = h.getFirst("x-amz-content-sha256");
				modes.add(HEX64.matcher(mode).matches() ? "sha256" : mode);
				if (busy.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
					error(x, 503, "SlowDown");
					return;
				}
				put(key, truncate && body.length > 0 ? Arrays.copyOf(body, body.length - 1) : body);
				x.getResponseHeaders().set("ETag", "\"" + hex(MessageDigest.getInstance("MD5").digest(body)) + "\"");
				x.sendResponseHeaders(200, -1);
			}
			case "GET", "HEAD" -> {
				Obj o = objects.get(key);
				if (o == null) {
					missing(x);
					return;
				}
				x.getResponseHeaders().set("Content-Type", "application/octet-stream");
				x.getResponseHeaders().set("Last-Modified",
						DateTimeFormatter.RFC_1123_DATE_TIME.format(o.modified().atZone(ZoneOffset.UTC)));
				x.getResponseHeaders().set("ETag", "\"" + hex(MessageDigest.getInstance("MD5").digest(o.bytes())) + "\"");
				if (x.getRequestMethod().equals("HEAD")) {
					x.getResponseHeaders().set("Content-Length", Integer.toString(o.bytes().length));
					x.sendResponseHeaders(200, -1);
				}
				else {
					x.sendResponseHeaders(200, o.bytes().length);
					long n = 0;
					try (OutputStream out = x.getResponseBody()) {
						for (int i = 0; i < o.bytes().length; i += 65536) {
							int len = Math.min(65536, o.bytes().length - i);
							out.write(o.bytes(), i, len);
							n += len;
						}
					}
					finally {
						sent.add(n);
					}
				}
			}
			case "DELETE" -> {
				objects.remove(key);
				x.sendResponseHeaders(204, -1);
			}
			default -> error(x, 405, "MethodNotAllowed");
		}
	}

	private void missing(HttpExchange x) throws IOException {
		if (x.getRequestMethod().equals("HEAD")) {
			// HEAD 의 오류에는 몸이 없다(S3 와 같다)
			x.sendResponseHeaders(missingDenied ? 403 : 404, -1);
		}
		else {
			error(x, missingDenied ? 403 : 404, missingDenied ? "AccessDenied" : "NoSuchKey");
		}
	}

	/** 갈래대로 몸을 푼다. 꼴이 틀리면 IllegalArgumentException(메시지 = 돌려줄 오류 코드). */
	static byte[] decode(Headers h, byte[] raw) throws Exception {
		String mode = h.getFirst("x-amz-content-sha256");
		if (mode == null) {
			throw new IllegalArgumentException("MissingContentSha256");
		}
		if (HEX64.matcher(mode).matches()) {
			if (!hex(MessageDigest.getInstance("SHA-256").digest(raw)).equals(mode)) {
				throw new IllegalArgumentException("XAmzContentSHA256Mismatch");
			}
			return raw;
		}
		if (mode.equals("UNSIGNED-PAYLOAD")) {
			return raw;
		}
		if (!mode.equals("STREAMING-AWS4-HMAC-SHA256-PAYLOAD")) {
			throw new IllegalArgumentException("UnsupportedContentSha256");
		}
		String encoding = Optional.ofNullable(h.getFirst("Content-Encoding")).orElse("");
		if (!List.of(encoding.split(",\\s*")).contains("aws-chunked")) {
			throw new IllegalArgumentException("MissingAwsChunked");
		}
		byte[] body = dechunk(raw);
		if (!Long.toString(body.length).equals(h.getFirst("x-amz-decoded-content-length"))) {
			throw new IllegalArgumentException("DecodedLengthMismatch");
		}
		return body;
	}

	/** aws-chunked: {@code 16진길이;chunk-signature=64자\r\n바이트\r\n} 를 되풀이하고 {@code 0;chunk-signature=…\r\n\r\n} 로 끝난다. */
	static byte[] dechunk(byte[] raw) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		int i = 0;
		while (true) {
			int eol = crlf(raw, i);
			if (eol < 0) {
				throw new IllegalArgumentException("BadChunk");
			}
			String[] head = new String(raw, i, eol - i, StandardCharsets.US_ASCII).split(";", 2);
			if (head.length != 2 || !CHUNK_SIG.matcher(head[1]).matches() || !head[0].matches("[0-9a-fA-F]{1,8}")) {
				throw new IllegalArgumentException("BadChunk");
			}
			int size = Integer.parseInt(head[0], 16);
			i = eol + 2;
			if (size == 0) {
				if (raw.length != i + 2 || raw[i] != '\r' || raw[i + 1] != '\n') {
					throw new IllegalArgumentException("BadChunk");
				}
				return out.toByteArray();
			}
			if (i + size + 2 > raw.length || raw[i + size] != '\r' || raw[i + size + 1] != '\n') {
				throw new IllegalArgumentException("BadChunk");
			}
			out.write(raw, i, size);
			i += size + 2;
		}
	}

	private static int crlf(byte[] b, int from) {
		for (int i = from; i + 1 < b.length; i++) {
			if (b[i] == '\r' && b[i + 1] == '\n') {
				return i;
			}
		}
		return -1;
	}

	private static String hex(byte[] b) {
		return HexFormat.of().formatHex(b);
	}

	private static void error(HttpExchange x, int status, String code) throws IOException {
		byte[] body = ("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Error><Code>" + code + "</Code><Message>" + MESSAGE
				+ "</Message><RequestId>fake-request</RequestId></Error>").getBytes(StandardCharsets.UTF_8);
		x.getResponseHeaders().set("Content-Type", "application/xml");
		x.sendResponseHeaders(status, body.length);
		try (OutputStream out = x.getResponseBody()) {
			out.write(body);
		}
	}
}
