package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgPayment;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import dev.ondolithj.commerce.payment.PaymentGateway.WebhookCheck;
import dev.ondolithj.commerce.payment.PaymentGateway.WebhookEvent;
import dev.ondolithj.commerce.payment.PaymentGateway.WebhookKind;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 토스 어댑터 선 시험(3-D 스펙 PD-4~7, 2.3, 5절, P3D-2, Review Focus 4). 앱 없이 127.0.0.1:0 의 JDK HttpServer 로만 돈다 — 바깥 망을 부르지
 * 않는다. 시한은 1초를 주입한다. 키·결제 키는 모두 누가 봐도 가짜다.
 */
class TossGatewayTest {

	static final String SECRET = "test_sk_FAKE00000000000000";

	static final JsonMapper json = JsonMapper.builder().build();

	/** 서버가 받은 요청 하나. path 는 디코딩하지 않은 원시 경로다. */
	record Seen(String method, String path, Map<String, List<String>> headers, String body) {

		String header(String name) {
			return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name)).map(e -> e.getValue().get(0))
				.findFirst().orElse(null);
		}
	}

	/** 시험마다 정하는 응답. */
	interface Reply {
		void send(com.sun.net.httpserver.HttpExchange x) throws Exception;
	}

	HttpServer server;

	ExecutorService exec;

	final List<Seen> seen = new CopyOnWriteArrayList<>();

	volatile Reply reply;

	TossGateway gateway;

	@BeforeEach
	void serve() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		exec = Executors.newCachedThreadPool();
		server.setExecutor(exec);
		server.createContext("/", x -> {
			seen.add(new Seen(x.getRequestMethod(), x.getRequestURI().getRawPath(), Map.copyOf(x.getRequestHeaders()),
					new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
			try {
				reply.send(x);
			}
			catch (Exception e) {
				// 클라이언트가 먼저 끊었다
			}
			x.close();
		});
		server.start();
		gateway = new TossGateway(TossGateway.HTTP, URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
				Duration.ofSeconds(1), SECRET);
	}

	@AfterEach
	void stop() {
		server.stop(0);
		exec.shutdownNow();
	}

	static void respond(com.sun.net.httpserver.HttpExchange x, int status, String body) throws Exception {
		byte[] b = body.getBytes(StandardCharsets.UTF_8);
		x.getResponseHeaders().add("Content-Type", "application/json");
		x.sendResponseHeaders(status, b.length == 0 ? -1 : b.length);
		if (b.length > 0) {
			try (OutputStream o = x.getResponseBody()) {
				o.write(b);
			}
		}
	}

	void answer(int status, String body) {
		reply = x -> respond(x, status, body);
	}

	static String error(String code) {
		return "{\"code\":\"" + code + "\",\"message\":\"가짜 메시지 원문\"}";
	}

	static String done(String key, String orderNo, String status, long total) {
		return "{\"paymentKey\":\"" + key + "\",\"orderId\":\"" + orderNo + "\",\"status\":\"" + status + "\",\"totalAmount\":" + total
				+ ",\"secret\":\"fake-secret-0001\",\"card\":{\"number\":\"4330000000000000\"},\"lastTransactionKey\":\"9f1c0e2a7b3d4c5e\"}";
	}

	static String reason(Outcome o) {
		return ((Outcome.Unknown) o).reason();
	}

	@Test
	void P3D_2_승인은_Basic_콜론_멱등키_JSON_본문을_보낸다() {
		answer(200, done("tpay-FAKE-0001", "20261212-3467934679", "DONE", 5500));
		Outcome o = gateway.confirm("tpay-FAKE-0001", "20261212-3467934679", 5500, "0b6c2d1e-0000-4000-8000-000000000001");
		Seen s = seen.getFirst();
		assertThat(s.method()).isEqualTo("POST");
		assertThat(s.path()).isEqualTo("/v1/payments/confirm");
		String basic = "Basic " + Base64.getEncoder().encodeToString((SECRET + ":").getBytes(StandardCharsets.UTF_8));
		assertThat(s.header("Authorization")).isEqualTo(basic).doesNotStartWith("Basic 77u/");
		assertThat(s.header("Content-Type")).isEqualTo("application/json");
		assertThat(s.header("Idempotency-Key")).isEqualTo("0b6c2d1e-0000-4000-8000-000000000001");
		JsonNode body = json.readTree(s.body());
		assertThat(body.propertyStream().map(Map.Entry::getKey).toList()).containsExactlyInAnyOrder("paymentKey", "orderId", "amount");
		assertThat(body.get("paymentKey").stringValue()).isEqualTo("tpay-FAKE-0001");
		assertThat(body.get("orderId").stringValue()).isEqualTo("20261212-3467934679");
		assertThat(body.get("amount").isIntegralNumber()).isTrue();
		assertThat(body.get("amount").longValue()).isEqualTo(5500);
		assertThat(o).isInstanceOf(Outcome.Done.class);
	}

	@Test
	void P3D_2_조회는_경로_인코딩된_키로_GET_하고_멱등키가_없다() {
		answer(200, done("tpay-FAKE-0002", "20261212-3467934679", "IN_PROGRESS", 5500));
		Outcome o = gateway.lookup("tpay-FAKE-0002");
		Seen s = seen.getFirst();
		assertThat(s.method()).isEqualTo("GET");
		assertThat(s.path()).isEqualTo("/v1/payments/tpay-FAKE-0002");
		assertThat(s.header("Idempotency-Key")).isNull();
		assertThat(s.header("Authorization")).startsWith("Basic ");
		assertThat(s.body()).isEmpty();
		assertThat(((Outcome.Done) o).payment().state()).isEqualTo(PgState.PENDING);
	}

	@Test
	void P3D_2_취소는_cancelReason_과_멱등키이고_금액_null_이면_칸이_없다() {
		answer(200, done("tpay-FAKE-0003", "20261212-3467934679", "CANCELED", 5500));
		gateway.cancel("tpay-FAKE-0003", "시험 취소", null, "idem-cancel-1");
		gateway.cancel("tpay-FAKE-0003", "시험 부분 취소", 1000L, "idem-cancel-2");
		Seen all = seen.get(0);
		Seen part = seen.get(1);
		assertThat(all.method()).isEqualTo("POST");
		assertThat(all.path()).isEqualTo("/v1/payments/tpay-FAKE-0003/cancel");
		assertThat(all.header("Idempotency-Key")).isEqualTo("idem-cancel-1");
		assertThat(all.header("Content-Type")).isEqualTo("application/json");
		JsonNode a = json.readTree(all.body());
		assertThat(a.propertyStream().map(Map.Entry::getKey).toList()).containsExactly("cancelReason");
		assertThat(a.get("cancelReason").stringValue()).isEqualTo("시험 취소");
		JsonNode p = json.readTree(part.body());
		assertThat(p.propertyStream().map(Map.Entry::getKey).toList()).containsExactlyInAnyOrder("cancelReason", "cancelAmount");
		assertThat(p.get("cancelAmount").longValue()).isEqualTo(1000);
		assertThat(part.header("Idempotency-Key")).isEqualTo("idem-cancel-2");
	}

	@Test
	void 결제_키의_등호_밑줄_하이픈은_경로_조각으로_인코딩된다() {
		answer(404, error("NOT_FOUND_PAYMENT"));
		gateway.lookup("tpay-FAKE_a=b");
		gateway.lookup("a/b?c#d%e\\f.g ");
		gateway.cancel("..", "시험", null, "idem-dot");
		assertThat(seen.stream().map(Seen::path).toList()).containsExactly("/v1/payments/tpay-FAKE_a%3Db",
				"/v1/payments/a%2Fb%3Fc%23d%25e%5Cf%2Eg%20", "/v1/payments/%2E%2E/cancel");
	}

	/** 스펙 2.3 승인 오류 표 49행을 글자 그대로 옮겼다(Declined 37·BadKey 3·Unknown 9). */
	@ParameterizedTest
	@CsvSource({
			"400,EXCEED_MAX_CARD_INSTALLMENT_PLAN,Declined",
			"400,INVALID_REQUEST,Declined",
			"400,NOT_ALLOWED_POINT_USE,Declined",
			"400,INVALID_REJECT_CARD,Declined",
			"400,BELOW_MINIMUM_AMOUNT,Declined",
			"400,INVALID_CARD_EXPIRATION,Declined",
			"400,INVALID_STOPPED_CARD,Declined",
			"400,EXCEED_MAX_DAILY_PAYMENT_COUNT,Declined",
			"400,NOT_SUPPORTED_INSTALLMENT_PLAN_CARD_OR_MERCHANT,Declined",
			"400,INVALID_CARD_INSTALLMENT_PLAN,Declined",
			"400,NOT_SUPPORTED_MONTHLY_INSTALLMENT_PLAN,Declined",
			"400,EXCEED_MAX_PAYMENT_AMOUNT,Declined",
			"400,NOT_FOUND_TERMINAL_ID,Declined",
			"400,INVALID_AUTHORIZE_AUTH,Declined",
			"400,INVALID_CARD_LOST_OR_STOLEN,Declined",
			"400,RESTRICTED_TRANSFER_ACCOUNT,Declined",
			"400,INVALID_CARD_NUMBER,Declined",
			"400,INVALID_UNREGISTERED_SUBMALL,Declined",
			"400,NOT_REGISTERED_BUSINESS,Declined",
			"400,EXCEED_MAX_ONE_DAY_WITHDRAW_AMOUNT,Declined",
			"400,EXCEED_MAX_ONE_TIME_WITHDRAW_AMOUNT,Declined",
			"400,EXCEED_MAX_AMOUNT,Declined",
			"400,INVALID_ACCOUNT_INFO_RE_REGISTER,Declined",
			"400,NOT_AVAILABLE_PAYMENT,Declined",
			"400,EXCEED_MAX_MONTHLY_PAYMENT_AMOUNT,Declined",
			"403,REJECT_ACCOUNT_PAYMENT,Declined",
			"403,REJECT_CARD_PAYMENT,Declined",
			"403,REJECT_CARD_COMPANY,Declined",
			"403,FORBIDDEN_REQUEST,Declined",
			"403,REJECT_TOSSPAY_INVALID_ACCOUNT,Declined",
			"403,EXCEED_MAX_AUTH_COUNT,Declined",
			"403,EXCEED_MAX_ONE_DAY_AMOUNT,Declined",
			"403,NOT_AVAILABLE_BANK,Declined",
			"403,INVALID_PASSWORD,Declined",
			"403,FDS_ERROR,Declined",
			"404,NOT_FOUND_PAYMENT,Declined",
			"404,NOT_FOUND_PAYMENT_SESSION,Declined",
			"400,INVALID_API_KEY,BadKey",
			"401,UNAUTHORIZED_KEY,BadKey",
			"403,INCORRECT_BASIC_AUTH_FORMAT,BadKey",
			"400,ALREADY_PROCESSED_PAYMENT,Unknown",
			"400,PROVIDER_ERROR,Unknown",
			"400,ALREADY_PROCESSING_REQUEST,Unknown",
			"400,CARD_PROCESSING_ERROR,Unknown",
			"400,UNAPPROVED_ORDER_ID,Unknown",
			"500,FAILED_PAYMENT_INTERNAL_SYSTEM_PROCESSING,Unknown",
			"500,FAILED_INTERNAL_SYSTEM_PROCESSING,Unknown",
			"500,FAILED_CARD_COMPANY_RESPONSE,Unknown",
			"500,UNKNOWN_PAYMENT_ERROR,Unknown"
	})
	void P3D_2_승인_오류_49개는_스펙_2_3_표의_분류다(int status, String code, String kind) {
		answer(status, error(code));
		Outcome o = gateway.confirm("tpay-FAKE-0004", "20261212-3467934679", 5500, "idem-49");
		assertThat(o.getClass().getSimpleName()).isEqualTo(kind);
		switch (o) {
			case Outcome.Declined d -> assertThat(d.code()).isEqualTo(code);
			case Outcome.BadKey b -> assertThat(b.code()).isEqualTo(code);
			case Outcome.Unknown u -> assertThat(u.reason()).isEqualTo(status + " " + code);
			default -> throw new AssertionError(o);
		}
		assertThat(seen).hasSize(1);
	}

	@Test
	void P3D_2_조회_오류_7개와_표_밖은_스펙_2_3_대로() {
		Object[][] cases = { { 401, "UNAUTHORIZED_KEY", "BadKey" }, { 403, "INCORRECT_BASIC_AUTH_FORMAT", "BadKey" },
				{ 400, "INVALID_API_KEY", "BadKey" }, { 404, "NOT_FOUND_PAYMENT", "NotFound" }, { 404, "NOT_FOUND", "NotFound" },
				{ 400, "NOT_SUPPORTED_MONTHLY_INSTALLMENT_PLAN_BELOW_AMOUNT", "Unknown" },
				{ 403, "FORBIDDEN_CONSECUTIVE_REQUEST", "Unknown" }, { 500, "FAILED_PAYMENT_INTERNAL_SYSTEM_PROCESSING", "Unknown" },
				// 승인의 거절 코드는 조회에서 거절이 아니다. 404 라도 표 밖 코드·코드 없음은 NotFound 가 아니다(돈 쪽으로 느슨해지지 않게)
				{ 403, "REJECT_CARD_PAYMENT", "Unknown" }, { 404, "NOT_FOUND_PAYMENT_SESSION", "Unknown" },
				{ 404, "SOMETHING_NEW", "Unknown" }, { 400, "NOT_FOUND_PAYMENT", "Unknown" } };
		for (Object[] c : cases) {
			answer((int) c[0], error((String) c[1]));
			assertThat(gateway.lookup("tpay-FAKE-0005").getClass().getSimpleName()).as("%s %s", c[0], c[1]).isEqualTo(c[2]);
		}
		reply = x -> {
			x.getResponseHeaders().add("Content-Type", "text/html");
			byte[] b = "<html>404</html>".getBytes(StandardCharsets.UTF_8);
			x.sendResponseHeaders(404, b.length);
			x.getResponseBody().write(b);
		};
		assertThat(gateway.lookup("tpay-FAKE-0005")).isInstanceOf(Outcome.Unknown.class);
		answer(404, "");
		assertThat(gateway.lookup("tpay-FAKE-0005")).isInstanceOf(Outcome.Unknown.class);
	}

	@Test
	void P3D_2_표_밖_코드와_409_멱등_처리중과_3xx_5xx_는_Unknown() {
		Object[][] cases = { { 409, "IDEMPOTENT_REQUEST_PROCESSING" }, { 400, "INVALID_IDEMPOTENCY_KEY" }, { 400, "SOMETHING_NEW" },
				{ 400, "BELOW_ZERO_AMOUNT" }, { 503, "REJECT_CARD_PAYMENT" }, { 500, "INVALID_API_KEY" }, { 302, "NOT_FOUND_PAYMENT" } };
		for (Object[] c : cases) {
			answer((int) c[0], error((String) c[1]));
			Outcome o = gateway.confirm("tpay-FAKE-0006", "20261212-3467934679", 5500, "idem-x");
			assertThat(o).as("%s %s", c[0], c[1]).isInstanceOf(Outcome.Unknown.class);
			assertThat(reason(o)).isEqualTo(c[0] + " " + c[1]);
		}
		reply = x -> {
			x.getResponseHeaders().add("Location", "http://127.0.0.1:1/elsewhere");
			x.sendResponseHeaders(302, -1);
		};
		assertThat(reason(gateway.confirm("tpay-FAKE-0006", "20261212-3467934679", 5500, "idem-x"))).isEqualTo("302 -");
		answer(201, done("tpay-FAKE-0006", "20261212-3467934679", "DONE", 5500));
		assertThat(gateway.confirm("tpay-FAKE-0006", "20261212-3467934679", 5500, "idem-x")).isInstanceOf(Outcome.Unknown.class);
		// PG 가 정한 글자는 이유에 그대로 싣지 않는다(코드 꼴이 아니면 「?」)
		answer(400, "{\"code\":\"bad code\\n줄바꿈\",\"message\":\"x\"}");
		assertThat(reason(gateway.confirm("tpay-FAKE-0006", "20261212-3467934679", 5500, "idem-x"))).isEqualTo("400 ?");
		// 연결 실패
		TossGateway closed = new TossGateway(TossGateway.HTTP, URI.create("http://127.0.0.1:1"), Duration.ofSeconds(1), SECRET);
		assertThat(closed.confirm("tpay-FAKE-0006", "20261212-3467934679", 5500, "idem-x")).isInstanceOf(Outcome.Unknown.class);
	}

	@Test
	void P3D_2_상태_여덟과_모르는_값의_접기() {
		assertThat(TossGateway.state("DONE")).isEqualTo(PgState.APPROVED);
		assertThat(TossGateway.state("WAITING_FOR_DEPOSIT")).isEqualTo(PgState.WAITING);
		assertThat(TossGateway.state("ABORTED")).isEqualTo(PgState.FAILED);
		assertThat(TossGateway.state("EXPIRED")).isEqualTo(PgState.FAILED);
		assertThat(TossGateway.state("CANCELED")).isEqualTo(PgState.CANCELLED);
		// 3-E 14절 I-3: 부분 취소는 남은 돈이 있어 정하지 못함이다
		assertThat(TossGateway.state("PARTIAL_CANCELED")).isEqualTo(PgState.PENDING);
		assertThat(TossGateway.state("READY")).isEqualTo(PgState.PENDING);
		assertThat(TossGateway.state("IN_PROGRESS")).isEqualTo(PgState.PENDING);
		assertThat(TossGateway.state("WHATEVER")).isEqualTo(PgState.PENDING);
		assertThat(TossGateway.state("done")).isEqualTo(PgState.PENDING);
		assertThat(TossGateway.state(null)).isEqualTo(PgState.PENDING);
	}

	@Test
	void P3D_2_200_본문은_Done_이고_raw_는_원문_그대로() {
		String raw = done("tpay-FAKE-0007", "20261212-3467934679", "WAITING_FOR_DEPOSIT", 2_000_000_000);
		answer(200, raw);
		PgPayment p = ((Outcome.Done) gateway.confirm("tpay-FAKE-0007", "20261212-3467934679", 2_000_000_000, "idem-7")).payment();
		assertThat(p.paymentKey()).isEqualTo("tpay-FAKE-0007");
		assertThat(p.orderNo()).isEqualTo("20261212-3467934679");
		assertThat(p.state()).isEqualTo(PgState.WAITING);
		assertThat(p.totalAmount()).isEqualTo(2_000_000_000L);
		assertThat(p.secret()).isEqualTo("fake-secret-0001");
		assertThat(p.raw()).isEqualTo(raw);
		// secret 이 없으면 null
		answer(200, "{\"paymentKey\":\"tpay-FAKE-0007\",\"orderId\":\"o\",\"status\":\"DONE\",\"totalAmount\":1}");
		assertThat(((Outcome.Done) gateway.lookup("tpay-FAKE-0007")).payment().secret()).isNull();
	}

	/** 4-B PB-6: 시한을 받은 조회는 그 시한으로 끝난다(어댑터 시한 1초보다 짧게). */
	@Test
	void P4B_6_조회는_받은_시한으로_Unknown_timeout() {
		reply = x -> {
			Thread.sleep(3000);
			respond(x, 200, done("tpay-FAKE-0009", "20261212-3467934679", "DONE", 5500));
		};
		long t = System.nanoTime();
		Outcome o = gateway.lookup("tpay-FAKE-0009", Duration.ofMillis(200));
		assertThat(o).isInstanceOf(Outcome.Unknown.class);
		assertThat(reason(o)).isEqualTo("timeout");
		// 어댑터 시한 1초와만 갈리면 된다 — CI 여유
		assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t)).isLessThan(900);
	}

	@Test
	void P3D_2_머리를_늦게_주면_Unknown() {
		reply = x -> {
			Thread.sleep(3000);
			respond(x, 200, done("tpay-FAKE-0008", "20261212-3467934679", "DONE", 5500));
		};
		long t = System.nanoTime();
		Outcome o = gateway.confirm("tpay-FAKE-0008", "20261212-3467934679", 5500, "idem-8");
		assertThat(o).isInstanceOf(Outcome.Unknown.class);
		assertThat(reason(o)).isEqualTo("timeout");
		assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t)).isLessThan(2500);
	}

	@Test
	void P3D_2_본문을_천천히_흘리면_Unknown() {
		// 끝까지 받으면 해석되는 DONE 본문이다 — 시한이 본문 읽기를 덮지 않으면 Done 이 된다(Task 1 실측 4)
		byte[] body = done("tpay-FAKE-0009", "20261212-3467934679", "DONE", 5500).getBytes(StandardCharsets.UTF_8);
		reply = x -> {
			x.getResponseHeaders().add("Content-Type", "application/json");
			x.sendResponseHeaders(200, body.length);
			OutputStream o = x.getResponseBody();
			o.write(body, 0, 10);
			o.flush();
			Thread.sleep(3000);
			o.write(body, 10, body.length - 10);
			o.close();
		};
		long t = System.nanoTime();
		Outcome o = gateway.confirm("tpay-FAKE-0009", "20261212-3467934679", 5500, "idem-9");
		assertThat(o).isInstanceOf(Outcome.Unknown.class);
		assertThat(reason(o)).isEqualTo("timeout");
		assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t)).isLessThan(2500);
	}

	@Test
	void P3D_2_1MiB_더하기_1바이트는_Unknown_이고_정확히_1MiB_는_해석() {
		String base = done("tpay-FAKE-0010", "20261212-3467934679", "DONE", 5500);
		String exact = base + " ".repeat(TossGateway.MAX_BODY - base.length());
		assertThat(exact.getBytes(StandardCharsets.UTF_8)).hasSize(1_048_576);
		answer(200, exact);
		assertThat(gateway.confirm("tpay-FAKE-0010", "20261212-3467934679", 5500, "idem-10")).isInstanceOf(Outcome.Done.class);
		answer(200, exact + " ");
		assertThat(gateway.confirm("tpay-FAKE-0010", "20261212-3467934679", 5500, "idem-10")).isInstanceOf(Outcome.Unknown.class);
		answer(400, error("REJECT_CARD_PAYMENT") + " ".repeat(TossGateway.MAX_BODY));
		assertThat(gateway.confirm("tpay-FAKE-0010", "20261212-3467934679", 5500, "idem-10")).isInstanceOf(Outcome.Unknown.class);
	}

	@Test
	void P3D_2_200_인데_JSON_이_아니면_Unknown() {
		for (String body : List.of("<html>ok</html>", "", "[]", "\"DONE\"",
				"{\"orderId\":\"o\",\"status\":\"DONE\",\"totalAmount\":1}",
				"{\"paymentKey\":\"k\",\"status\":\"DONE\",\"totalAmount\":1}",
				"{\"paymentKey\":\"k\",\"orderId\":\"o\",\"totalAmount\":1}",
				"{\"paymentKey\":\"k\",\"orderId\":\"o\",\"status\":\"DONE\"}",
				"{\"paymentKey\":\"k\",\"orderId\":\"o\",\"status\":\"DONE\",\"totalAmount\":\"5500\"}",
				"{\"paymentKey\":\"k\",\"orderId\":\"o\",\"status\":\"DONE\",\"totalAmount\":5500.5}",
				"{\"paymentKey\":\"k\",\"orderId\":\"o\",\"status\":\"DONE\",\"totalAmount\":99999999999999999999}",
				"{\"paymentKey\":1,\"orderId\":\"o\",\"status\":\"DONE\",\"totalAmount\":1}")) {
			answer(200, body);
			Outcome o = gateway.confirm("tpay-FAKE-0011", "20261212-3467934679", 5500, "idem-11");
			assertThat(o).as(body).isInstanceOf(Outcome.Unknown.class);
			assertThat(reason(o)).isEqualTo("200 unparsed");
		}
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void P3D_2_toString_과_Outcome_글자와_잡은_출력에_시크릿과_결제_키_전체가_없다(CapturedOutput output) {
		String key = "tpay-FAKE-WHOLEKEY-7c1d";
		String basic = Base64.getEncoder().encodeToString((SECRET + ":").getBytes(StandardCharsets.UTF_8));
		answer(200, done(key, "20261212-3467934679", "DONE", 5500));
		Outcome done = gateway.confirm(key, "20261212-3467934679", 5500, "idem-12");
		answer(500, error("UNKNOWN_PAYMENT_ERROR"));
		Outcome unknown = gateway.confirm(key, "20261212-3467934679", 5500, "idem-12");
		answer(401, error("UNAUTHORIZED_KEY"));
		Outcome badKey = gateway.lookup(key);
		reply = x -> {
			Thread.sleep(3000);
			respond(x, 200, "{}");
		};
		Outcome late = gateway.confirm(key, "20261212-3467934679", 5500, "idem-12");
		PaymentGateway.WebhookEvent event = new PaymentGateway.WebhookEvent("evt-1", "PAYMENT_STATUS_CHANGED", WebhookKind.PAYMENT,
				"20261212-3467934679", key, "fake-secret-0001", "{}");
		String all = String.join("\n", String.valueOf(gateway), String.valueOf(TossGateway.FACTORY.create(SECRET)),
				String.valueOf(done), String.valueOf(((Outcome.Done) done).payment()), String.valueOf(unknown),
				String.valueOf(badKey), String.valueOf(late), String.valueOf(event), output.getAll());
		assertThat(all).doesNotContain(SECRET, basic, key, "fake-secret-0001", "4330000000000000", "가짜 메시지 원문", "127.0.0.1");
		assertThat(String.valueOf(((Outcome.Done) done).payment())).contains("tpay");
		// 결과 불명·키 거부는 한 줄씩 남는다 — 동작·HTTP 상태·코드·결제 키 앞 네 글자
		assertThat(output.getAll()).contains("confirm", "500 UNKNOWN_PAYMENT_ERROR", "lookup", "401 UNAUTHORIZED_KEY", "timeout", "tpay");
	}

	// 3-E 웹훅 서명(PE-4·5·7, 5절, P3E-2). 앱 없이 verify 를 바로 부른다. 보안 키는 시험이 만든 가짜 hex 이고 서명은 시험이 Mac 으로 만든다
	// (공식 예제 값이 없다 — 구현의 판정이 시험의 계산과 맞는지만 본다)

	static final String WKEY = "0b".repeat(32);

	static final String SENT = "2024-09-05T12:19:21+09:00";

	static final Instant AT = OffsetDateTime.parse(SENT).toInstant();

	static final WebhookCheck SHAPE = new WebhookCheck.Rejected("shape");

	static final WebhookCheck SIGNATURE = new WebhookCheck.Rejected("signature");

	/** "v1:" + base64(HMAC-SHA256(key, body ‖ ":" ‖ time)). */
	static String sign(byte[] key, byte[] body, String time) throws Exception {
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(key, "HmacSHA256"));
		mac.update(body);
		mac.update((":" + time).getBytes(StandardCharsets.UTF_8));
		return "v1:" + Base64.getEncoder().encodeToString(mac.doFinal());
	}

	static byte[] hex(String key) {
		return HexFormat.of().parseHex(key);
	}

	/** 소문자 이름 지도. null 이면 넣지 않는다. */
	static Map<String, String> headers(String time, String signature) {
		Map<String, String> h = new HashMap<>();
		if (time != null) {
			h.put(TossGateway.TIME_HEADER, time);
		}
		if (signature != null) {
			h.put(TossGateway.SIGNATURE_HEADER, signature);
		}
		return h;
	}

	static WebhookCheck check(byte[] body, String time, String signature, Instant now) {
		return TossGateway.verify(WKEY, headers(time, signature), body, now);
	}

	/** 맞는 서명·시각으로 본 결과(꼴 판정만 남는다). */
	static WebhookCheck signed(byte[] body) throws Exception {
		return check(body, SENT, sign(hex(WKEY), body, SENT), AT);
	}

	static WebhookEvent event(WebhookCheck c) {
		assertThat(c).isInstanceOf(WebhookCheck.Verified.class);
		return ((WebhookCheck.Verified) c).event();
	}

	static byte[] utf8(String s) {
		return s.getBytes(StandardCharsets.UTF_8);
	}

	/** 결제 상태 알림(공식 예시 꼴 — 값은 가짜). */
	static byte[] payment(String key, String orderNo, String status) {
		return utf8("{\"eventType\":\"PAYMENT_STATUS_CHANGED\",\"createdAt\":\"2024-09-05T12:19:21.000000\",\"data\":{\"mId\":\"fake-mid\","
				+ "\"paymentKey\":\"" + key + "\",\"orderId\":\"" + orderNo + "\",\"status\":\"" + status + "\",\"totalAmount\":5500,"
				+ "\"secret\":\"fake-secret-0001\"}}");
	}

	/** 입금 알림(DEPOSIT_CALLBACK — eventType 이 없다). */
	static byte[] deposit(String orderNo, String transactionKey, String status) {
		return utf8("{\"createdAt\":\"2024-09-05T12:19:21.000\",\"secret\":\"fake-secret-0002\",\"status\":\"" + status
				+ "\",\"transactionKey\":\"" + transactionKey + "\",\"orderId\":\"" + orderNo + "\"}");
	}

	static final byte[] BODY = payment("tpay-FAKE-0001", "20261212-3467934679", "DONE");

	@Test
	void P3E_2_서명_하나_통과_둘_가운데_둘째만_맞아도_통과() throws Exception {
		String good = sign(hex(WKEY), BODY, SENT);
		String bad = sign(hex("0c".repeat(32)), BODY, SENT);
		assertThat(check(BODY, SENT, good, AT)).isInstanceOf(WebhookCheck.Verified.class);
		assertThat(check(BODY, SENT, bad + "," + good, AT)).isInstanceOf(WebhookCheck.Verified.class);
		assertThat(check(BODY, SENT, bad, AT)).isEqualTo(SIGNATURE);
		assertThat(seen).isEmpty();
	}

	@Test
	void P3E_2_v2_만_base64_아님_빈_헤더는_signature_또는_no_header() throws Exception {
		String good = sign(hex(WKEY), BODY, SENT);
		assertThat(check(BODY, SENT, "v2:" + good.substring(3), AT)).isEqualTo(SIGNATURE);
		assertThat(check(BODY, SENT, "v1:@@not-base64@@", AT)).isEqualTo(SIGNATURE);
		assertThat(check(BODY, SENT, "v1:", AT)).isEqualTo(SIGNATURE);
		assertThat(check(BODY, SENT, "", AT)).isEqualTo(new WebhookCheck.Rejected("no_header"));
		assertThat(check(BODY, "", good, AT)).isEqualTo(new WebhookCheck.Rejected("no_header"));
	}

	@Test
	void P3E_2_본문_한_바이트나_시각_한_자를_바꾸면_signature() throws Exception {
		String good = sign(hex(WKEY), BODY, SENT);
		byte[] oneByte = payment("tpay-FAKE-0002", "20261212-3467934679", "DONE");
		assertThat(oneByte).hasSameSizeAs(BODY);
		assertThat(check(oneByte, SENT, good, AT)).isEqualTo(SIGNATURE);
		String later = "2024-09-05T12:19:22+09:00";
		assertThat(check(BODY, later, good, AT)).isEqualTo(SIGNATURE);
		assertThat(check(BODY, later, sign(hex(WKEY), BODY, later), AT)).isInstanceOf(WebhookCheck.Verified.class);
	}

	@Test
	void P3E_2_시각은_4분59초_통과_5분1초는_앞뒤_모두_time() throws Exception {
		String good = sign(hex(WKEY), BODY, SENT);
		for (Duration d : List.of(Duration.ofSeconds(299), Duration.ofSeconds(-299))) {
			assertThat(check(BODY, SENT, good, AT.plus(d))).as(d.toString()).isInstanceOf(WebhookCheck.Verified.class);
		}
		for (Duration d : List.of(Duration.ofSeconds(301), Duration.ofSeconds(-301))) {
			assertThat(check(BODY, SENT, good, AT.plus(d))).as(d.toString()).isEqualTo(new WebhookCheck.Rejected("time"));
		}
	}

	@Test
	void P3E_2_오프셋_없는_시각과_헤더_없음은_Rejected() throws Exception {
		for (String time : List.of("2024-09-05T12:19:21", "2024-09-05 12:19:21+09:00", "not a time")) {
			assertThat(check(BODY, time, sign(hex(WKEY), BODY, time), AT)).as(time).isEqualTo(new WebhookCheck.Rejected("time"));
		}
		String good = sign(hex(WKEY), BODY, SENT);
		assertThat(check(BODY, null, good, AT)).isEqualTo(new WebhookCheck.Rejected("no_header"));
		assertThat(check(BODY, SENT, null, AT)).isEqualTo(new WebhookCheck.Rejected("no_header"));
		assertThat(TossGateway.verify(WKEY, Map.of(), BODY, AT)).isEqualTo(new WebhookCheck.Rejected("no_header"));
	}

	/** R-4: 키 바이트 해석은 공식 문서에 없다 — hex 를 푼 32바이트와 글자 그대로의 64바이트를 모두 받는다. */
	@Test
	void P3E_2_hex_를_푼_32바이트와_글자_그대로_키의_서명이_모두_통과하고_다른_키는_signature() throws Exception {
		assertThat(check(BODY, SENT, sign(hex(WKEY), BODY, SENT), AT)).isInstanceOf(WebhookCheck.Verified.class);
		assertThat(check(BODY, SENT, sign(utf8(WKEY), BODY, SENT), AT)).isInstanceOf(WebhookCheck.Verified.class);
		String other = "0c".repeat(32);
		assertThat(check(BODY, SENT, sign(hex(other), BODY, SENT), AT)).isEqualTo(SIGNATURE);
		assertThat(check(BODY, SENT, sign(utf8(other), BODY, SENT), AT)).isEqualTo(SIGNATURE);
	}

	/** Review Focus 5: 관리자가 대문자 16진수로 붙여 넣어도 hex 해석은 같은 바이트다. */
	@Test
	void 대문자_hex_보안_키도_hex_해석_서명이_통과() throws Exception {
		String upper = WKEY.toUpperCase(Locale.ROOT);
		assertThat(upper).isNotEqualTo(WKEY);
		assertThat(TossGateway.verify(upper, headers(SENT, sign(hex(WKEY), BODY, SENT)), BODY, AT))
			.isInstanceOf(WebhookCheck.Verified.class);
	}

	@Test
	void P3E_2_서명이_틀린_본문이_JSON_이_아니어도_사유는_signature() throws Exception {
		byte[] junk = utf8("not json {");
		assertThat(check(junk, SENT, sign(hex("0c".repeat(32)), junk, SENT), AT)).isEqualTo(SIGNATURE);
		assertThat(signed(junk)).isEqualTo(SHAPE);
	}

	/** Review Focus 3: 서명이 맞아도 객체가 아닌 본문은 400(shape)이지 500 이 아니다. */
	@Test
	void 서명이_맞은_JSON_배열과_BOM_은_shape() throws Exception {
		assertThat(signed(utf8("[1,2]"))).isEqualTo(SHAPE);
		byte[] bom = new byte[BODY.length + 3];
		bom[0] = (byte) 0xEF;
		bom[1] = (byte) 0xBB;
		bom[2] = (byte) 0xBF;
		System.arraycopy(BODY, 0, bom, 3, BODY.length);
		assertThat(signed(bom)).isEqualTo(SHAPE);
		assertThat(signed(new byte[0])).isEqualTo(SHAPE);
		assertThat(signed(utf8("null"))).isEqualTo(SHAPE);
	}

	@Test
	void P3E_2_결제_상태_알림은_PAYMENT_이고_이벤트_키에_결제_키와_상태() throws Exception {
		WebhookEvent e = event(signed(BODY));
		assertThat(e.eventKey()).isEqualTo("PAYMENT_STATUS_CHANGED:tpay-FAKE-0001:DONE");
		assertThat(e.type()).isEqualTo("PAYMENT_STATUS_CHANGED");
		assertThat(e.kind()).isEqualTo(WebhookKind.PAYMENT);
		assertThat(e.orderNo()).isEqualTo("20261212-3467934679");
		assertThat(e.paymentKey()).isEqualTo("tpay-FAKE-0001");
		assertThat(e.secret()).isEqualTo("fake-secret-0001");
		assertThat(e.raw()).isEqualTo(new String(BODY, StandardCharsets.UTF_8));
		// 카드 결제 알림에는 secret 이 없을 수 있다
		WebhookEvent noSecret = event(signed(utf8("{\"eventType\":\"PAYMENT_STATUS_CHANGED\",\"data\":{\"paymentKey\":\"tpay-FAKE-0001\","
				+ "\"orderId\":\"20261212-3467934679\",\"status\":\"WAITING_FOR_DEPOSIT\"}}")));
		assertThat(noSecret.secret()).isNull();
		assertThat(noSecret.eventKey()).isEqualTo("PAYMENT_STATUS_CHANGED:tpay-FAKE-0001:WAITING_FOR_DEPOSIT");
	}

	@Test
	void P3E_2_입금_알림은_DEPOSIT_이고_이벤트_키에_주문번호_거래_키_상태() throws Exception {
		byte[] body = deposit("20261212-3467934679", "fake-tx-0001", "DONE");
		WebhookEvent e = event(signed(body));
		assertThat(e.eventKey()).isEqualTo("DEPOSIT_CALLBACK:20261212-3467934679:fake-tx-0001:DONE");
		assertThat(e.type()).isEqualTo("DEPOSIT_CALLBACK");
		assertThat(e.kind()).isEqualTo(WebhookKind.DEPOSIT);
		assertThat(e.orderNo()).isEqualTo("20261212-3467934679");
		assertThat(e.paymentKey()).isNull();
		assertThat(e.secret()).isEqualTo("fake-secret-0002");
		assertThat(e.raw()).isEqualTo(new String(body, StandardCharsets.UTF_8));
	}

	@Test
	void P3E_2_CANCEL_STATUS_CHANGED_와_BILLING_DELETED_는_Ignored() throws Exception {
		for (String type : List.of("CANCEL_STATUS_CHANGED", "BILLING_DELETED")) {
			assertThat(signed(utf8("{\"eventType\":\"" + type + "\",\"data\":{}}"))).isEqualTo(new WebhookCheck.Ignored(type));
		}
	}

	@Test
	void P3E_2_orderId_5자_65자_슬래시와_모르는_status_와_301자_키는_shape() throws Exception {
		for (String orderNo : List.of("abcde", "a".repeat(65), "abc/def12", "주문번호여섯자")) {
			assertThat(signed(payment("tpay-FAKE-0001", orderNo, "DONE"))).as(orderNo).isEqualTo(SHAPE);
			assertThat(signed(deposit(orderNo, "fake-tx-0001", "DONE"))).as(orderNo).isEqualTo(SHAPE);
		}
		assertThat(event(signed(payment("tpay-FAKE-0001", "ab_=-1", "DONE"))).orderNo()).isEqualTo("ab_=-1");
		assertThat(event(signed(payment("tpay-FAKE-0001", "a".repeat(64), "DONE"))).orderNo()).hasSize(64);
		for (String status : List.of("WHATEVER", "done", "")) {
			assertThat(signed(payment("tpay-FAKE-0001", "20261212-3467934679", status))).as(status).isEqualTo(SHAPE);
			assertThat(signed(deposit("20261212-3467934679", "fake-tx-0001", status))).as(status).isEqualTo(SHAPE);
		}
		assertThat(signed(payment("k".repeat(201), "20261212-3467934679", "DONE"))).isEqualTo(SHAPE);
		assertThat(event(signed(payment("k".repeat(200), "20261212-3467934679", "DONE"))).paymentKey()).hasSize(200);
		assertThat(signed(payment("tpay FAKE", "20261212-3467934679", "DONE"))).isEqualTo(SHAPE);
		assertThat(signed(deposit("20261212-3467934679", "t".repeat(201), "DONE"))).isEqualTo(SHAPE);
		// 이벤트 키 300자: 입금 알림 「DEPOSIT_CALLBACK:」 17 + 주문번호 64 + 1 + 거래 키 + 1 + 상태 19
		assertThat(event(signed(deposit("a".repeat(64), "t".repeat(198), "WAITING_FOR_DEPOSIT"))).eventKey()).hasSize(300);
		assertThat(signed(deposit("a".repeat(64), "t".repeat(199), "WAITING_FOR_DEPOSIT"))).isEqualTo(SHAPE);
		// 칸 없음·형이 다름
		assertThat(signed(utf8("{\"eventType\":\"PAYMENT_STATUS_CHANGED\"}"))).isEqualTo(SHAPE);
		assertThat(signed(utf8("{\"eventType\":\"PAYMENT_STATUS_CHANGED\",\"data\":{\"paymentKey\":1,"
				+ "\"orderId\":\"20261212-3467934679\",\"status\":\"DONE\"}}"))).isEqualTo(SHAPE);
		assertThat(signed(utf8("{\"transactionKey\":\"fake-tx-0001\",\"orderId\":\"20261212-3467934679\",\"status\":\"DONE\"}")))
			.isEqualTo(SHAPE);
		assertThat(signed(utf8("{\"eventType\":7}"))).isEqualTo(SHAPE);
		assertThat(signed(utf8("{}"))).isEqualTo(SHAPE);
	}

	/** 14절 I-2: 만료 칸은 상태가 입금 대기일 때만 참이고 상태 접기는 그대로 WAITING 이다. */
	@Test
	void P3E_2_입금_대기_더하기_expired_참만_depositExpired_이고_상태는_WAITING() {
		record Case(String status, String extra, PgState state, boolean expired) {
		}
		for (Case c : List.of(new Case("WAITING_FOR_DEPOSIT", ",\"virtualAccount\":{\"expired\":true}", PgState.WAITING, true),
				new Case("WAITING_FOR_DEPOSIT", ",\"virtualAccount\":{\"expired\":false}", PgState.WAITING, false),
				new Case("WAITING_FOR_DEPOSIT", ",\"virtualAccount\":{}", PgState.WAITING, false),
				new Case("WAITING_FOR_DEPOSIT", "", PgState.WAITING, false),
				new Case("WAITING_FOR_DEPOSIT", ",\"virtualAccount\":{\"expired\":\"true\"}", PgState.WAITING, false),
				new Case("DONE", ",\"virtualAccount\":{\"expired\":true}", PgState.APPROVED, false))) {
			answer(200, "{\"paymentKey\":\"tpay-FAKE-0008\",\"orderId\":\"20261212-3467934679\",\"totalAmount\":5500,\"status\":\""
					+ c.status() + "\"" + c.extra() + "}");
			PgPayment p = ((Outcome.Done) gateway.lookup("tpay-FAKE-0008")).payment();
			assertThat(p.state()).as(c.toString()).isEqualTo(c.state());
			assertThat(p.depositExpired()).as(c.toString()).isEqualTo(c.expired());
		}
		// 여섯 칸 생성자는 거짓이다(3-D 호출처·가짜 어댑터 그대로)
		assertThat(new PgPayment("tpay-FAKE-0009", "20261212-3467934679", PgState.WAITING, 1, null, "{}").depositExpired()).isFalse();
	}

	@Test
	void P3E_2_WebhookEvent_와_PgPayment_의_toString_에_secret_과_결제_키_전체가_없다() {
		String key = "tpay-FAKE-WHOLEKEY-7c1d";
		String raw = "{\"virtualAccount\":{\"accountNumber\":\"X6000000\"}}";
		String e = new WebhookEvent("PAYMENT_STATUS_CHANGED:" + key + ":DONE", "PAYMENT_STATUS_CHANGED", WebhookKind.PAYMENT,
				"20261212-3467934679", key, "fake-secret-0001", raw).toString();
		String p = new PgPayment(key, "20261212-3467934679", PgState.WAITING, 5500, "fake-secret-0001", raw, true).toString();
		for (String s : List.of(e, p)) {
			assertThat(s).doesNotContain(key, "WHOLEKEY", "fake-secret-0001", "X6000000").contains("tpay");
		}
		assertThat(p).contains("depositExpired=true");
		assertThat(e).contains("PAYMENT");
	}

	/** PE-5 ⑤: 서명 바이트는 상수 시간 비교 하나로 견준다. */
	@Test
	void P3E_2_비교는_MessageDigest_isEqual_이다() throws Exception {
		String src = Files.readString(Path.of("src/main/java/dev/ondolithj/commerce/payment/TossGateway.java"));
		assertThat(src).contains("MessageDigest.isEqual(").doesNotContain("Arrays.equals(");
	}

	// ── 3-G 취소 해석(스펙 5절) ─────────────────────────────────────────────────────

	static String balanced(String key, String orderNo, String status, long total, String balance) {
		return "{\"paymentKey\":\"" + key + "\",\"orderId\":\"" + orderNo + "\",\"status\":\"" + status + "\",\"totalAmount\":" + total
				+ (balance == null ? "" : ",\"balanceAmount\":" + balance) + ",\"secret\":\"fake-secret-0001\"}";
	}

	@Test
	void P3G_취소_200_은_Done_이고_balanceAmount_를_읽는다() {
		answer(200, balanced("tpay-FAKE-0010", "20261212-3467934679", "PARTIAL_CANCELED", 27000, "17000"));
		PgPayment p = ((Outcome.Done) gateway.cancel("tpay-FAKE-0010", "부분 환불", 10000L, "refund-x-1")).payment();
		assertThat(p.balance()).isEqualTo(17000L);
		assertThat(p.totalAmount()).isEqualTo(27000L);
		// 조회도 같은 해석이다. 상태 접기(3-E R-9)는 그대로 — 부분 취소는 PENDING
		assertThat(((Outcome.Done) gateway.lookup("tpay-FAKE-0010")).payment().state()).isEqualTo(PgState.PENDING);
		assertThat(((Outcome.Done) gateway.lookup("tpay-FAKE-0010")).payment().balance()).isEqualTo(17000L);
		answer(200, balanced("tpay-FAKE-0010", "20261212-3467934679", "CANCELED", 27000, "0"));
		assertThat(((Outcome.Done) gateway.lookup("tpay-FAKE-0010")).payment().balance()).isZero();
	}

	@Test
	void balanceAmount_가_정수가_아니면_balance_null() {
		for (String b : java.util.Arrays.asList(null, "\"17000\"", "17000.5", "1e40", "null", "true", "{}")) {
			answer(200, balanced("tpay-FAKE-0011", "20261212-3467934679", "PARTIAL_CANCELED", 27000, b));
			Outcome o = gateway.cancel("tpay-FAKE-0011", "부분 환불", 10000L, "refund-x-1");
			assertThat(o).as(String.valueOf(b)).isInstanceOf(Outcome.Done.class);
			assertThat(((Outcome.Done) o).payment().balance()).as(String.valueOf(b)).isNull();
		}
	}

	@ParameterizedTest
	@CsvSource({ "400, REFUND_REJECTED", "400, EXCEED_CANCEL_AMOUNT_DISCOUNT_AMOUNT", "403, NOT_CANCELABLE_PAYMENT",
			"403, NOT_ALLOWED_PARTIAL_REFUND", "403, NOT_ALLOWED_PARTIAL_REFUND_WAITING_DEPOSIT", "403, EXCEED_MAX_REFUND_DUE",
			"403, NOT_CANCELABLE_PAYMENT_FOR_DORMANT_USER" })
	void P3G_취소_명시_거절_일곱은_Declined(int status, String code) {
		answer(status, error(code));
		assertThat(gateway.cancel("tpay-FAKE-0012", "부분 환불", 1000L, "refund-x-1")).isEqualTo(new Outcome.Declined(code));
		// 취소 전용 표다 — 승인·조회에서는 결과 불명
		assertThat(gateway.confirm("tpay-FAKE-0012", "20261212-3467934679", 1000, "idem-x")).isInstanceOf(Outcome.Unknown.class);
		assertThat(gateway.lookup("tpay-FAKE-0012")).isInstanceOf(Outcome.Unknown.class);
	}

	@Test
	void P3G_취소_표_밖_4xx_는_Unknown() {
		// 일시·모호한 코드, 이미 됐을 수 있다는 코드, 승인 표(DECLINED)에 있는 코드, 쓰지 않는 칸의 코드 — 모두 결과 불명(다시 확인이 조회로 닫는다)
		Object[][] cases = { { 403, "FORBIDDEN_CONSECUTIVE_REQUEST" }, { 400, "INVALID_REQUEST" }, { 403, "FORBIDDEN_REQUEST" },
				{ 403, "NOT_CANCELABLE_AMOUNT" }, { 403, "EXCEED_CANCEL_LIMIT" }, { 400, "PROVIDER_ERROR" },
				{ 400, "ALREADY_CANCELED_PAYMENT" }, { 400, "ALREADY_REFUND_PAYMENT" }, { 404, "NOT_FOUND_PAYMENT" },
				{ 400, "INVALID_REFUND_ACCOUNT_INFO" }, { 409, "IDEMPOTENT_REQUEST_PROCESSING" }, { 500, "REFUND_REJECTED" },
				{ 503, "NOT_CANCELABLE_PAYMENT" } };
		for (Object[] c : cases) {
			answer((int) c[0], error((String) c[1]));
			Outcome o = gateway.cancel("tpay-FAKE-0013", "부분 환불", 1000L, "refund-x-1");
			assertThat(o).as("%s %s", c[0], c[1]).isInstanceOf(Outcome.Unknown.class);
			assertThat(reason(o)).isEqualTo(c[0] + " " + c[1]);
		}
		// JSON 이 아닌 4xx·200, 연결 실패, 늦은 머리
		answer(403, "not json");
		assertThat(reason(gateway.cancel("tpay-FAKE-0013", "부분 환불", 1000L, "refund-x-1"))).isEqualTo("403 -");
		answer(200, "not json");
		assertThat(reason(gateway.cancel("tpay-FAKE-0013", "부분 환불", 1000L, "refund-x-1"))).isEqualTo("200 unparsed");
		TossGateway closed = new TossGateway(TossGateway.HTTP, URI.create("http://127.0.0.1:1"), Duration.ofSeconds(1), SECRET);
		assertThat(reason(closed.cancel("tpay-FAKE-0013", "부분 환불", 1000L, "refund-x-1"))).isEqualTo("io");
		reply = x -> {
			Thread.sleep(1500);
			respond(x, 200, balanced("tpay-FAKE-0013", "20261212-3467934679", "CANCELED", 1000, "0"));
		};
		assertThat(reason(gateway.cancel("tpay-FAKE-0013", "부분 환불", 1000L, "refund-x-1"))).isEqualTo("timeout");
	}

	@Test
	void P3G_취소_인증_셋은_BadKey_그대로() {
		for (String code : List.of("INVALID_API_KEY", "UNAUTHORIZED_KEY", "INCORRECT_BASIC_AUTH_FORMAT")) {
			answer(401, error(code));
			assertThat(gateway.cancel("tpay-FAKE-0014", "부분 환불", 1000L, "refund-x-1")).isEqualTo(new Outcome.BadKey(code));
		}
	}
}
