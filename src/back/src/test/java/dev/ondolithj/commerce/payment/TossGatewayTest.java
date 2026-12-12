package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.ondolithj.commerce.payment.PaymentGateway.Outcome;
import dev.ondolithj.commerce.payment.PaymentGateway.PgPayment;
import dev.ondolithj.commerce.payment.PaymentGateway.PgState;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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

	@Test
	void P3D_2_verifyWebhook_은_UnsupportedOperationException() {
		assertThatThrownBy(() -> gateway.verifyWebhook(Map.of(), new byte[0])).isInstanceOf(UnsupportedOperationException.class);
		assertThat(seen).isEmpty();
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
		assertThat(TossGateway.state("PARTIAL_CANCELED")).isEqualTo(PgState.CANCELLED);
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
		PaymentGateway.WebhookEvent event = new PaymentGateway.WebhookEvent("evt-1", "PAYMENT_STATUS_CHANGED", "20261212-3467934679",
				key, "fake-secret-0001");
		String all = String.join("\n", String.valueOf(gateway), String.valueOf(TossGateway.FACTORY.create(SECRET)),
				String.valueOf(done), String.valueOf(((Outcome.Done) done).payment()), String.valueOf(unknown),
				String.valueOf(badKey), String.valueOf(late), String.valueOf(event), output.getAll());
		assertThat(all).doesNotContain(SECRET, basic, key, "fake-secret-0001", "4330000000000000", "가짜 메시지 원문", "127.0.0.1");
		assertThat(String.valueOf(((Outcome.Done) done).payment())).contains("tpay");
		// 결과 불명·키 거부는 한 줄씩 남는다 — 동작·HTTP 상태·코드·결제 키 앞 네 글자
		assertThat(output.getAll()).contains("confirm", "500 UNKNOWN_PAYMENT_ERROR", "lookup", "401 UNAUTHORIZED_KEY", "timeout", "tpay");
	}
}
