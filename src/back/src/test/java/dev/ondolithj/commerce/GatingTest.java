package dev.ondolithj.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.util.ClassUtils;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 커머스 게이팅(3-A1 스펙 2.2): cms 컨텍스트에 커머스가 「존재하지 않음」을 구조·HTTP·소스로 본다.
 * 이 패키지의 시험 클래스에는 스프링 애너테이션을 달지 않는다 — shop 컨텍스트의 CommerceModule 이 시험 클래스패스까지 스캔한다.
 */
class GatingTest {

	static AuthFixture cms;

	static AuthFixture shop;

	static final Pattern IMPORT = Pattern.compile("^\\s*import\\s+(static\\s+)?dev\\.ondolithj\\.commerce\\b");

	@BeforeAll
	static void start() throws Exception {
		cms = new AuthFixture().start(false);
		shop = new AuthFixture().startShop(false);
	}

	@AfterAll
	static void stop() {
		if (cms != null) {
			cms.close();
		}
		if (shop != null) {
			shop.close();
		}
	}

	static boolean commerce(Class<?> type) {
		String p = ClassUtils.getUserClass(type).getPackageName();
		return p.equals("dev.ondolithj.commerce") || p.startsWith("dev.ondolithj.commerce.");
	}

	/** 모든 RequestMappingHandlerMapping 의 처리기 가운데 빈 타입이 commerce 패키지(또는 그 아래)인 것의 수. */
	static long commerceHandlers(ConfigurableApplicationContext ctx) {
		return ctx.getBeansOfType(RequestMappingHandlerMapping.class).values().stream()
			.flatMap(m -> m.getHandlerMethods().values().stream()).filter(h -> commerce(h.getBeanType())).count();
	}

	/** 빈 정의 가운데 타입이 commerce 패키지(또는 그 아래)인 것의 수. */
	static long commerceBeans(ConfigurableApplicationContext ctx) {
		return Arrays.stream(ctx.getBeanDefinitionNames()).map(ctx::getType).filter(t -> t != null && commerce(t)).count();
	}

	static String read(Path p) {
		try {
			return Files.readString(p);
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	static List<Path> javaFiles(Path root) throws IOException {
		try (Stream<Path> files = Files.walk(root)) {
			return files.filter(p -> p.toString().endsWith(".java")).toList();
		}
	}

	@Test
	void P3A1_1_cms_에는_커머스_처리기와_빈이_없고_shop_에는_CommerceModule_이_있다() {
		assertThat(commerceHandlers(cms.ctx)).isZero();
		assertThat(commerceBeans(cms.ctx)).isZero();
		assertThat(commerceBeans(shop.ctx)).isGreaterThanOrEqualTo(1);
		assertThat(shop.ctx.getBeanNamesForType(CommerceModule.class)).isNotEmpty();
		assertThat(commerceHandlers(shop.ctx)).isGreaterThanOrEqualTo(4);
	}

	/**
	 * 404 하나로는 부재가 증명되지 않는다(스펙 2.2 ②). URL 층이 permitAll 이라 처리기가 없으면 MVC 가 404 를, 있으면 메서드 보안이 401 을 낸다.
	 * 없는 경로의 몸은 경로를 실을 수 있어 각자의 경로 꼬리를 바꾼 뒤 견준다.
	 */
	@Test
	void P3A1_2_cms_에서는_익명_관리자_GET_과_토큰을_실은_POST_모두_404_이고_몸은_경로_치환_뒤_지어낸_경로와_같다() throws Exception {
		TestHttp anon = cms.http();
		HttpResponse<String> real = anon.get("/api/admin/shop/categories");
		HttpResponse<String> made = anon.get("/api/admin/shop/nope-3a1");
		assertThat(real.statusCode()).as(real.body()).isEqualTo(404);
		assertThat(made.statusCode()).isEqualTo(404);
		assertThat(real.body().replace("admin/shop/categories", "{p}"))
			.isEqualTo(made.body().replace("admin/shop/nope-3a1", "{p}"));
		cms.user("gating-cms@ondolith.test", "admin");
		TestHttp admin = cms.loginAs("gating-cms@ondolith.test");
		assertThat(admin.get("/api/admin/shop/categories").statusCode()).isEqualTo(404);
		assertThat(admin.post("/api/admin/shop/categories", "{\"name\":\"시험\",\"slug\":\"gating-cms\"}").statusCode())
			.isEqualTo(404);
	}

	@Test
	void P3A1_2_shop_에서는_익명_401_superuser_GET_200_POST_201() throws Exception {
		assertThat(shop.http().get("/api/admin/shop/categories").statusCode()).isEqualTo(401);
		shop.user("gating-shop@ondolith.test", "admin");
		TestHttp admin = shop.loginAs("gating-shop@ondolith.test");
		assertThat(admin.get("/api/admin/shop/categories").statusCode()).isEqualTo(200);
		HttpResponse<String> r = admin.post("/api/admin/shop/categories", "{\"name\":\"시험\",\"slug\":\"gating-shop\"}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
	}

	/** 3-A2 P3A2-19: 상품 목록(관리)과 공개 사진(첫 공개 /api/shop 처리기)도 cms 에는 없다. shop 에서는 처리기가 답한다. */
	@Test
	void P3A2_19_cms_에서_상품_목록과_공개_사진은_404_이고_몸은_경로_치환_뒤_지어낸_경로와_같다() throws Exception {
		String image = "/api/shop/images/" + UUID.randomUUID();
		TestHttp anon = cms.http();
		for (List<String> pair : List.of(List.of("/api/admin/shop/products", "/api/admin/shop/nope-3a2"),
				List.of(image, "/api/shop/nope-3a2"))) {
			HttpResponse<String> real = anon.get(pair.get(0));
			HttpResponse<String> made = anon.get(pair.get(1));
			assertThat(real.statusCode()).as(pair.get(0)).isEqualTo(404);
			assertThat(made.statusCode()).isEqualTo(404);
			assertThat(real.body().replace(pair.get(0).substring(5), "{p}")).as(pair.get(0))
				.isEqualTo(made.body().replace(pair.get(1).substring(5), "{p}"));
		}
		assertThat(shop.http().get("/api/admin/shop/products").statusCode()).isEqualTo(401);
		HttpResponse<String> gone = shop.http().get(image);
		assertThat(gone.statusCode()).isEqualTo(404);
		assertThat(gone.body()).contains("\"detail\":\"사진을 찾을 수 없습니다\"");
	}

	/** 3-B P3B-18: 공개 쇼핑몰 경로 여덟 가운데 표본 다섯(GET 셋·CSRF 를 실은 POST 둘). cms 에는 처리기가 없어 처음부터 Green — 회귀 방지. */
	@Test
	void P3B_18_cms_에서_공개_쇼핑몰_경로_다섯은_404_이고_몸은_경로_치환_뒤_지어낸_경로와_같다() throws Exception {
		TestHttp anon = cms.http();
		for (String path : List.of("/api/shop/products", "/api/shop/products/x", "/api/shop/cart")) {
			HttpResponse<String> real = anon.get(path);
			HttpResponse<String> made = anon.get("/api/shop/nope-3b");
			assertThat(real.statusCode()).as(path).isEqualTo(404);
			assertThat(made.statusCode()).isEqualTo(404);
			assertThat(real.body().replace(path.substring(5), "{p}")).as(path)
				.isEqualTo(made.body().replace("shop/nope-3b", "{p}"));
		}
		for (String path : List.of("/api/shop/cart/items", "/api/shop/cart/clear")) {
			HttpResponse<String> real = anon.post(path, "{}");
			HttpResponse<String> made = anon.post("/api/shop/nope-3b", "{}");
			assertThat(real.statusCode()).as(path).isEqualTo(404);
			assertThat(made.statusCode()).isEqualTo(404);
			assertThat(real.body().replace(path.substring(5), "{p}")).as(path)
				.isEqualTo(made.body().replace("shop/nope-3b", "{p}"));
		}
	}

	/** 3-C P3C-22: 주문·약관·정책 경로 일곱 가운데 표본 다섯(GET 셋·CSRF 를 실은 POST 둘). cms 에는 처리기가 없어 처음부터 Green — 회귀 방지. */
	@Test
	void P3C_22_cms_에서_주문_약관_정책_경로_다섯은_404_이고_몸은_경로_치환_뒤_지어낸_경로와_같다() throws Exception {
		TestHttp anon = cms.http();
		for (String path : List.of("/api/shop/checkout", "/api/shop/terms/x", "/api/admin/shop/terms")) {
			HttpResponse<String> real = anon.get(path);
			HttpResponse<String> made = anon.get("/api/shop/nope-3c");
			assertThat(real.statusCode()).as(path).isEqualTo(404);
			assertThat(made.statusCode()).isEqualTo(404);
			assertThat(real.body().replace(path.substring(5), "{p}")).as(path)
				.isEqualTo(made.body().replace("shop/nope-3c", "{p}"));
		}
		for (String path : List.of("/api/shop/orders", "/api/admin/shop/policy")) {
			HttpResponse<String> real = anon.post(path, "{}");
			HttpResponse<String> made = anon.post("/api/shop/nope-3c", "{}");
			assertThat(real.statusCode()).as(path).isEqualTo(404);
			assertThat(made.statusCode()).isEqualTo(404);
			assertThat(real.body().replace(path.substring(5), "{p}")).as(path)
				.isEqualTo(made.body().replace("shop/nope-3c", "{p}"));
		}
	}

	/** 3-D P3D-20: 결제 경로 다섯(GET 둘·CSRF 를 실은 POST 셋). cms 에는 처리기가 없어 처음부터 Green — 회귀 방지. */
	@Test
	void P3D_20_cms_에서_결제_경로_다섯은_지어낸_경로와_같은_404_몸() throws Exception {
		TestHttp anon = cms.http();
		for (String path : List.of("/api/shop/orders/20261212-3467934679/payment", "/api/admin/shop/payment")) {
			HttpResponse<String> real = anon.get(path);
			HttpResponse<String> made = anon.get("/api/shop/nope-3d");
			assertThat(real.statusCode()).as(path).isEqualTo(404);
			assertThat(made.statusCode()).isEqualTo(404);
			assertThat(real.body().replace(path.substring(5), "{p}")).as(path)
				.isEqualTo(made.body().replace("shop/nope-3d", "{p}"));
		}
		for (String path : List.of("/api/shop/payments/confirm", "/api/admin/shop/payment", "/api/admin/shop/payment/verify")) {
			HttpResponse<String> real = anon.post(path, "{}");
			HttpResponse<String> made = anon.post("/api/shop/nope-3d", "{}");
			assertThat(real.statusCode()).as(path).isEqualTo(404);
			assertThat(made.statusCode()).isEqualTo(404);
			assertThat(real.body().replace(path.substring(5), "{p}")).as(path)
				.isEqualTo(made.body().replace("shop/nope-3d", "{p}"));
		}
	}

	/** 3-E P3E-12: 결제 대사 경로 셋(GET 둘·CSRF 를 실은 POST 반영). cms 에는 처리기가 없어 처음부터 Green — 회귀 방지. */
	@Test
	void P3E_12_cms_에서_대사_경로_셋은_지어낸_경로와_같은_404_몸() throws Exception {
		TestHttp anon = cms.http();
		for (String path : List.of("/api/admin/shop/payments", "/api/admin/shop/webhooks")) {
			HttpResponse<String> real = anon.get(path);
			HttpResponse<String> made = anon.get("/api/shop/nope-3e");
			assertThat(real.statusCode()).as(path).isEqualTo(404);
			assertThat(made.statusCode()).isEqualTo(404);
			assertThat(real.body().replace(path.substring(5), "{p}")).as(path)
				.isEqualTo(made.body().replace("shop/nope-3e", "{p}"));
		}
		String resolve = "/api/admin/shop/payments/" + java.util.UUID.randomUUID() + "/resolve";
		HttpResponse<String> real = anon.post(resolve, "{}");
		HttpResponse<String> made = anon.post("/api/shop/nope-3e", "{}");
		assertThat(real.statusCode()).isEqualTo(404);
		assertThat(made.statusCode()).isEqualTo(404);
		assertThat(real.body().replace(resolve.substring(5), "{p}")).isEqualTo(made.body().replace("shop/nope-3e", "{p}"));
	}

	/** 3-I P3I-10: 재고·입고·조사·라벨·피킹(GET·POST) 여섯. cms 에는 처리기가 없어 처음부터 Green — 회귀 방지. */
	@Test
	void P3I_10_cms_에서_재고_라벨_피킹_경로_여섯은_지어낸_경로와_같은_404_몸() throws Exception {
		TestHttp anon = cms.http();
		String pick = "/api/admin/shop/orders/20261215-3467934679/pick";
		for (String path : List.of("/api/admin/shop/stock", "/api/admin/shop/products/" + UUID.randomUUID() + "/labels", pick)) {
			HttpResponse<String> real = anon.get(path);
			HttpResponse<String> made = anon.get("/api/shop/nope-3i");
			assertThat(real.statusCode()).as(path).isEqualTo(404);
			assertThat(made.statusCode()).isEqualTo(404);
			assertThat(real.body().replace(path.substring(5), "{p}")).as(path)
				.isEqualTo(made.body().replace("shop/nope-3i", "{p}"));
		}
		for (String path : List.of("/api/admin/shop/stock/receive", "/api/admin/shop/stock/count", pick)) {
			HttpResponse<String> real = anon.post(path, "{}");
			HttpResponse<String> made = anon.post("/api/shop/nope-3i", "{}");
			assertThat(real.statusCode()).as(path).isEqualTo(404);
			assertThat(made.statusCode()).isEqualTo(404);
			assertThat(real.body().replace(path.substring(5), "{p}")).as(path)
				.isEqualTo(made.body().replace("shop/nope-3i", "{p}"));
		}
	}

	/**
	 * 3-E P3E-12: cms 에도 CSRF 제외(코어)는 걸리므로 토큰 없는 웹훅 POST 는 404 다. 지어낸 경로는 토큰 없이 보내면 403 이라 견줄 대상은 토큰을 실은
	 * POST 다(경로 치환 뒤 같은 몸).
	 */
	@Test
	void P3E_12_cms_에서_토큰_없는_웹훅_POST_의_404_몸은_토큰을_실은_지어낸_경로_POST_와_같다() throws Exception {
		TestHttp anon = cms.http();
		String hook = "/api/webhooks/payment/toss";
		HttpResponse<String> real = anon.postRaw(hook, "{}");
		HttpResponse<String> made = anon.post("/api/shop/nope-3e", "{}");
		assertThat(real.statusCode()).as(real.body()).isEqualTo(404);
		assertThat(made.statusCode()).isEqualTo(404);
		assertThat(real.body().replace(hook.substring(5), "{p}")).isEqualTo(made.body().replace("shop/nope-3e", "{p}"));
	}

	@Test
	void P3B_18_shop_에서는_공개_목록이_200() throws Exception {
		HttpResponse<String> r = shop.http().get("/api/shop/products");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
	}

	@Test
	void P3B_18_shop_에서_장바구니_보기는_200_이고_CSRF_없는_담기는_403() throws Exception {
		TestHttp anon = shop.http();
		HttpResponse<String> view = anon.get("/api/shop/cart");
		assertThat(view.statusCode()).as(view.body()).isEqualTo(200);
		assertThat(anon.postRaw("/api/shop/cart/items", "{}").statusCode()).isEqualTo(403);
		assertThat(anon.cookie("SESSION")).isNull();
	}

	/**
	 * 처리기 안의 유형 검사는 주문 생성이 유형 행을 공유 잠금으로 읽는 한 문장뿐이다(3-C 스펙 C-21·R-16, 독립 검토 M-15). 주석까지 세어 commerce
	 * 전체에서 한 번이고, 그 한 번은 그 문장 글자 안이다 — 같은 파일의 다른 문장에 끼울 수 없다.
	 */
	@Test
	void P3A1_3_commerce_소스의_유형_글자는_주문_생성의_FOR_SHARE_한_문장뿐이다() throws IOException {
		Pattern type = Pattern.compile(Pattern.quote("site.type"));
		Pattern mode = Pattern.compile(Pattern.quote("SiteMode"));
		List<String> hits = new java.util.ArrayList<>();
		long modes = 0;
		for (Path p : javaFiles(Path.of("src/main/java/dev/ondolithj/commerce"))) {
			long n = type.matcher(read(p)).results().count();
			if (n > 0) {
				hits.add(p.getFileName() + " " + n);
			}
			modes += mode.matcher(read(p)).results().count();
		}
		assertThat(hits).containsExactly("CheckoutController.java 1");
		assertThat(read(Path.of("src/main/java/dev/ondolithj/commerce/order/CheckoutController.java")))
			.contains("\"SELECT value FROM settings WHERE key = 'site.type' FOR SHARE\"");
		assertThat(modes).isZero();
	}

	/**
	 * 가짜 PG 격리(3-D 스펙 PD-26, P3D-24). 본 소스의 PaymentGateway 구현은 토스 하나이고, 공장 빈을 정의하는 파일이 없다 — 본 코드는 공장 빈이 없으면
	 * 토스 공장(상수 주소)을 쓴다. 가짜는 시험 소스의 fixture.payment 에만 있다.
	 */
	@Test
	void P3D_24_본_소스의_PaymentGateway_구현은_TossGateway_하나이고_공장_빈이_없다() throws IOException {
		Path main = Path.of("src/main");
		Pattern implementsGateway = Pattern.compile("implements\\s[^{]*\\bPaymentGateway\\b");
		List<String> impls = javaFiles(main.resolve("java")).stream().filter(p -> implementsGateway.matcher(read(p)).find())
			.map(p -> p.getFileName().toString()).toList();
		assertThat(impls).containsExactly("TossGateway.java");
		List<String> beanFactories = javaFiles(main.resolve("java")).stream()
			.filter(p -> read(p).contains("@Bean") && read(p).contains("PaymentGateway.Factory"))
			.map(p -> p.getFileName().toString()).toList();
		assertThat(beanFactories).isEmpty();
		try (Stream<Path> all = Files.walk(main)) {
			List<Path> files = all.toList();
			assertThat(files.stream().filter(p -> p.getFileName().toString().equals("fixture"))).isEmpty();
			assertThat(files.stream().filter(Files::isRegularFile).filter(p -> read(p).contains("fixture.payment"))).isEmpty();
		}
		assertThat(Files.exists(Path.of("src/test/java/fixture/payment/FakeGatewayConfig.java"))).isTrue();
	}

	@Test
	void P3A1_3_코어에서_commerce_를_import_하는_파일은_Launcher_하나다() throws IOException {
		Path main = Path.of("src/main/java/dev/ondolithj");
		Path commerce = main.resolve("commerce");
		Set<String> names = javaFiles(main).stream().filter(p -> !p.startsWith(commerce))
			.filter(p -> read(p).lines().anyMatch(l -> IMPORT.matcher(l).find()))
			.map(p -> p.getFileName().toString()).collect(Collectors.toSet());
		assertThat(names).containsExactly("Launcher.java");
	}
}
