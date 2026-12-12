package dev.ondolithj.commerce.payment;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 토스페이먼츠 결제창(구버전)·API 개별 연동 어댑터(3-D 스펙 PD-2·5~7, 2.3). 기본 주소는 코드 상수다 — 설정으로 덮지 않는다. 승인은 재시도하지
 * 않는다(R-8). 해석은 fail-safe 다: 모르는 것은 결과 불명이고 부르는 쪽이 조회로 한 번 묻는다. 예외 메시지·URI·본문을 로그에 쓰지 않는다.
 */
final class TossGateway implements PaymentGateway {

	private static final Logger log = LoggerFactory.getLogger(TossGateway.class);

	static final URI BASE = URI.create("https://api.tosspayments.com");

	static final Duration TIMEOUT = Duration.ofSeconds(30);

	static final int MAX_BODY = 1_048_576;

	static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
		.followRedirects(HttpClient.Redirect.NEVER).build();

	static final PaymentGateway.Factory FACTORY = s -> new TossGateway(HTTP, BASE, TIMEOUT, s);

	/** 승인 오류 표 가운데 승인 안 됨이 확실한 37개(2.3 — 400 25·403 10·404 2). */
	static final Set<String> DECLINED = Set.of("EXCEED_MAX_CARD_INSTALLMENT_PLAN", "INVALID_REQUEST", "NOT_ALLOWED_POINT_USE",
			"INVALID_REJECT_CARD", "BELOW_MINIMUM_AMOUNT", "INVALID_CARD_EXPIRATION", "INVALID_STOPPED_CARD",
			"EXCEED_MAX_DAILY_PAYMENT_COUNT", "NOT_SUPPORTED_INSTALLMENT_PLAN_CARD_OR_MERCHANT", "INVALID_CARD_INSTALLMENT_PLAN",
			"NOT_SUPPORTED_MONTHLY_INSTALLMENT_PLAN", "EXCEED_MAX_PAYMENT_AMOUNT", "NOT_FOUND_TERMINAL_ID", "INVALID_AUTHORIZE_AUTH",
			"INVALID_CARD_LOST_OR_STOLEN", "RESTRICTED_TRANSFER_ACCOUNT", "INVALID_CARD_NUMBER", "INVALID_UNREGISTERED_SUBMALL",
			"NOT_REGISTERED_BUSINESS", "EXCEED_MAX_ONE_DAY_WITHDRAW_AMOUNT", "EXCEED_MAX_ONE_TIME_WITHDRAW_AMOUNT", "EXCEED_MAX_AMOUNT",
			"INVALID_ACCOUNT_INFO_RE_REGISTER", "NOT_AVAILABLE_PAYMENT", "EXCEED_MAX_MONTHLY_PAYMENT_AMOUNT", "REJECT_ACCOUNT_PAYMENT",
			"REJECT_CARD_PAYMENT", "REJECT_CARD_COMPANY", "FORBIDDEN_REQUEST", "REJECT_TOSSPAY_INVALID_ACCOUNT",
			"EXCEED_MAX_AUTH_COUNT", "EXCEED_MAX_ONE_DAY_AMOUNT", "NOT_AVAILABLE_BANK", "INVALID_PASSWORD", "FDS_ERROR",
			"NOT_FOUND_PAYMENT", "NOT_FOUND_PAYMENT_SESSION");

	/** 인증 단계 거부(2.3 — 승인·조회 어느 쪽이든 같다). */
	static final Set<String> BAD_KEY = Set.of("INVALID_API_KEY", "UNAUTHORIZED_KEY", "INCORRECT_BASIC_AUTH_FORMAT");

	/** 조회의 404 둘(2.3 조회 오류 표). 404 라도 이 밖의 코드는 결과 불명이다. */
	private static final Set<String> NOT_FOUND = Set.of("NOT_FOUND_PAYMENT", "NOT_FOUND");

	/** 이유에 싣는 코드 꼴. PG 가 정한 다른 글자는 「?」로 바꾼다. */
	private static final Pattern CODE = Pattern.compile("[A-Z0-9_]{1,64}");

	// 앱 JsonMapper 는 SNAKE_CASE 다 — 토스 칸 이름(paymentKey)을 그대로 쓰려고 따로 둔다
	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final HttpClient http;

	private final URI base;

	private final Duration timeout;

	private final String authorization;

	TossGateway(HttpClient http, URI base, Duration timeout, String secret) {
		this.http = http;
		this.base = base;
		this.timeout = timeout;
		this.authorization = "Basic " + Base64.getEncoder().encodeToString((secret + ":").getBytes(StandardCharsets.UTF_8));
	}

	@Override
	public Outcome confirm(String paymentKey, String orderNo, long amount, String idempotencyKey) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("paymentKey", paymentKey);
		body.put("orderId", orderNo);
		body.put("amount", amount);
		return call("confirm", paymentKey, post("/v1/payments/confirm", body, idempotencyKey));
	}

	@Override
	public Outcome cancel(String paymentKey, String reason, Long amount, String idempotencyKey) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("cancelReason", reason);
		if (amount != null) {
			body.put("cancelAmount", amount);
		}
		return call("cancel", paymentKey, post("/v1/payments/" + segment(paymentKey) + "/cancel", body, idempotencyKey));
	}

	@Override
	public Outcome lookup(String paymentKey) {
		return call("lookup", paymentKey, HttpRequest.newBuilder(URI.create(base + "/v1/payments/" + segment(paymentKey))).GET());
	}

	@Override
	public Optional<WebhookEvent> verifyWebhook(Map<String, String> headers, byte[] body) {
		throw new UnsupportedOperationException("웹훅 검증은 3-E 에서 구현한다");
	}

	/** PD-7: 공식 status 여덟 값. 모르는 값은 대기다(실패로 접으면 실제 승인이 재결제로 열린다). */
	static PgState state(String status) {
		return switch (status == null ? "" : status) {
			case "DONE" -> PgState.APPROVED;
			case "WAITING_FOR_DEPOSIT" -> PgState.WAITING;
			case "ABORTED", "EXPIRED" -> PgState.FAILED;
			case "CANCELED", "PARTIAL_CANCELED" -> PgState.CANCELLED;
			default -> PgState.PENDING;
		};
	}

	private HttpRequest.Builder post(String path, Map<String, Object> body, String idempotencyKey) {
		return HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json")
			.header("Idempotency-Key", idempotencyKey)
			.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
	}

	/**
	 * 시한 하나가 머리와 본문을 함께 덮는다 — HttpRequest.timeout 은 본문 읽기를 덮지 않는다(Task 1 실측 4). 본문은 1 MiB 까지만 받고 넘으면
	 * 결과 불명이다(JDK 25 BodyHandlers.limiting).
	 */
	private Outcome call(String action, String paymentKey, HttpRequest.Builder request) {
		CompletableFuture<HttpResponse<byte[]>> f = http.sendAsync(request.header("Authorization", authorization).build(),
				HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), MAX_BODY));
		HttpResponse<byte[]> r;
		try {
			r = f.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
		}
		catch (TimeoutException e) {
			f.cancel(true);
			return unknown(action, paymentKey, "timeout");
		}
		catch (ExecutionException e) {
			return unknown(action, paymentKey, "io");
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			f.cancel(true);
			return unknown(action, paymentKey, "interrupted");
		}
		int status = r.statusCode();
		if (status == 200) {
			return done(r.body()).<Outcome>map(Outcome.Done::new).orElseGet(() -> unknown(action, paymentKey, "200 unparsed"));
		}
		String code = code(r.body());
		if (code != null && status >= 400 && status < 500) {
			if (BAD_KEY.contains(code)) {
				log.error("토스 {} 키 거부: {} {}, 결제 키 {}…", action, status, code, PaymentGateway.head(paymentKey));
				return new Outcome.BadKey(code);
			}
			if (action.equals("confirm") && DECLINED.contains(code)) {
				return new Outcome.Declined(code);
			}
			if (action.equals("lookup") && status == 404 && NOT_FOUND.contains(code)) {
				return new Outcome.NotFound();
			}
		}
		return unknown(action, paymentKey, status + " " + (code == null ? "-" : CODE.matcher(code).matches() ? code : "?"));
	}

	private static Outcome unknown(String action, String paymentKey, String reason) {
		log.warn("토스 {} 결과 불명: {}, 결제 키 {}…", action, reason, PaymentGateway.head(paymentKey));
		return new Outcome.Unknown(reason);
	}

	/** 200 본문의 칸 넷이 꼴대로 있을 때만 값이다. raw 는 받은 글자 그대로다. */
	private static Optional<PgPayment> done(byte[] body) {
		JsonNode n;
		try {
			n = JSON.readTree(body);
		}
		catch (JacksonException e) {
			return Optional.empty();
		}
		if (n == null || !n.isObject() || !string(n, "paymentKey") || !string(n, "orderId") || !string(n, "status")
				|| !n.path("totalAmount").isIntegralNumber() || !n.path("totalAmount").canConvertToLong()) {
			return Optional.empty();
		}
		return Optional.of(new PgPayment(n.get("paymentKey").stringValue(), n.get("orderId").stringValue(),
				state(n.get("status").stringValue()), n.get("totalAmount").longValue(),
				string(n, "secret") ? n.get("secret").stringValue() : null, new String(body, StandardCharsets.UTF_8)));
	}

	private static boolean string(JsonNode n, String field) {
		return n.path(field).isString();
	}

	/** 오류 본문의 code. 없거나 JSON 이 아니면 null. */
	private static String code(byte[] body) {
		try {
			JsonNode n = JSON.readTree(body);
			return n != null && n.path("code").isString() ? n.get("code").stringValue() : null;
		}
		catch (JacksonException e) {
			return null;
		}
	}

	/** 경로 한 조각: 영문·숫자·-·_·~ 밖의 바이트는 %XX 다(. 도 — 「.」「..」 조각이 경로를 바꾸지 않게). */
	static String segment(String s) {
		StringBuilder b = new StringBuilder();
		for (byte x : s.getBytes(StandardCharsets.UTF_8)) {
			int c = x & 0xff;
			if (c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-' || c == '_' || c == '~') {
				b.append((char) c);
			}
			else {
				b.append('%').append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
					.append(Character.toUpperCase(Character.forDigit(c & 15, 16)));
			}
		}
		return b.toString();
	}
}
