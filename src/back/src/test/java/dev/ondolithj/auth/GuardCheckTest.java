package dev.ondolithj.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.Launcher;
import dev.ondolithj.config.ConfigFile;
import dev.ondolithj.install.ContextSwitch;
import dev.ondolithj.install.InstallApplication;
import dev.ondolithj.install.InstallTarget;
import dev.ondolithj.commerce.PlainProbe;
import dev.ondolithj.commerce.orderview.ViewProbe;
import dev.ondolithj.commerce.orderview.x.SubProbe;
import dev.ondolithj.site.AppApi;
import dev.ondolithj.site.Auth;
import dev.ondolithj.siteext.SiteextProbe;
import fixture.guard.OutsideConfig;
import fixture.site.SiteProbes;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import dev.ondolithj.TestPostgres;
import dev.ondolithj.TestShop;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 기동 점검(1-A 스펙 5절). 규칙은 단위로, 「실제로 기동이 멈춘다」는 컨텍스트로 본다. */
@Testcontainers
class GuardCheckTest {

	@Container
	static PostgreSQLContainer pg = new TestPostgres("postgres:18-alpine");

	@TempDir
	Path dir;

	// 단위 시험용 처리기 모양. @Controller 가 없어 컴포넌트 스캔에 잡히지 않는다
	static class None {
		public String m() {
			return "";
		}
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	static class ClassLevel {
		public String m() {
			return "";
		}
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	static class Both {
		@PublicApi
		public String m() {
			return "";
		}
	}

	static class Direct {
		@PreAuthorize("permitAll()")
		public String m() {
			return "";
		}
	}

	static class Private {
		@RequiresPermission(Permission.ADMIN_ACCESS)
		private String m() {
			return "";
		}
	}

	static class Final {
		@RequiresPermission(Permission.ADMIN_ACCESS)
		public final String m() {
			return "";
		}
	}

	static class Static {
		@RequiresPermission(Permission.ADMIN_ACCESS)
		public static String m() {
			return "";
		}
	}

	/** 누군가 만든 합성 애너테이션: 메서드의 @PreAuthorize 가 클래스의 @RequiresPermission 을 덮는다. */
	@java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
	@PreAuthorize("permitAll()")
	@interface Sneaky {
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	static class Composed {
		@Sneaky
		public String m() {
			return "";
		}
	}

	static class Public {
		@PublicApi
		public String m() {
			return "";
		}
	}

	static class AdminOnly {
		@AdminPermission(Permission.SETTINGS_VIEW)
		public String m() {
			return "";
		}
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	static class AdminAndClass {
		@AdminPermission(Permission.SETTINGS_VIEW)
		public String m() {
			return "";
		}
	}

	static class SignedInOnly {
		@SignedIn
		public String m() {
			return "";
		}
	}

	@RequiresPermission(Permission.ADMIN_ACCESS)
	static class SignedInAndClass {
		@SignedIn
		public String m() {
			return "";
		}
	}

	static class OtherPermission {
		@RequiresPermission(Permission.SETTINGS_VIEW)
		public String m() {
			return "";
		}
	}

	static class LogView {
		@AdminPermission(Permission.LOG_VIEW)
		public String m() {
			return "";
		}
	}

	static class BoardScopeNotScoped {
		@PublicApi
		@BoardScope(Permission.BOARD_VIEW)
		public String m() {
			return "";
		}
	}

	static class BoardScopeRead {
		@PublicApi
		@BoardScope(Permission.POST_READ)
		public String m() {
			return "";
		}
	}

	static HandlerMethod handler(Class<?> type) throws Exception {
		return new HandlerMethod(type.getDeclaredConstructor().newInstance(), type.getDeclaredMethod("m"));
	}

	static List<String> adminPathProblems(Class<?> type) throws Exception {
		var admin = org.springframework.web.servlet.mvc.method.RequestMappingInfo.paths("/api/admin/x").build();
		return GuardCheck.checkAdminPaths(java.util.Map.of(admin, handler(type)));
	}

	static List<String> problems(Class<?> type) throws Exception {
		Method m = Arrays.stream(type.getDeclaredMethods()).filter(x -> x.getName().equals("m")).findFirst().orElseThrow();
		Object bean = type.getDeclaredConstructor().newInstance();
		return GuardCheck.check(List.of(new HandlerMethod(bean, m)), Set.of(), null);
	}

	@Test
	void 표시가_정확히_하나인_공개_메서드만_통과한다() throws Exception {
		assertThat(problems(Public.class)).isEmpty();
		assertThat(problems(ClassLevel.class)).isEmpty();
		assertThat(problems(None.class)).singleElement().asString().contains("None#m").contains("표시가 없다");
		assertThat(problems(Both.class)).singleElement().asString().contains("둘 이상");
		assertThat(problems(Direct.class)).singleElement().asString().contains("@PreAuthorize");
		// 프록시가 가로채지 못해 표시가 있어도 열린다(일회성 확인: 익명 200)
		assertThat(problems(Private.class)).singleElement().asString().contains("private");
		assertThat(problems(Final.class)).singleElement().asString().contains("final");
		assertThat(problems(Static.class)).singleElement().asString().contains("static");
		assertThat(problems(Composed.class)).singleElement().asString().contains("둘 이상");
		assertThat(problems(AdminOnly.class)).isEmpty();
		assertThat(problems(AdminAndClass.class)).singleElement().asString().contains("둘 이상");
	}

	@Test
	void 관리자_경로에는_공개_표시를_달_수_없다() throws Exception {
		java.lang.reflect.Method m = Public.class.getDeclaredMethod("m");
		HandlerMethod h = new HandlerMethod(new Public(), m);
		var admin = org.springframework.web.servlet.mvc.method.RequestMappingInfo.paths("/api/admin/x").build();
		var other = org.springframework.web.servlet.mvc.method.RequestMappingInfo.paths("/api/x").build();
		assertThat(GuardCheck.checkAdminPaths(java.util.Map.of(admin, h))).singleElement().asString().contains("/api/admin");
		assertThat(GuardCheck.checkAdminPaths(java.util.Map.of(other, h))).isEmpty();
	}

	@Test
	void 관리자_경로에는_admin_access_를_요구하는_표시만_단다() throws Exception {
		assertThat(adminPathProblems(OtherPermission.class)).singleElement().asString().contains("/api/admin")
			.contains("OtherPermission#m");
		assertThat(adminPathProblems(ClassLevel.class)).isEmpty();
		assertThat(adminPathProblems(AdminOnly.class)).isEmpty();
		assertThat(adminPathProblems(Public.class)).singleElement().asString().contains("@PublicApi");
	}

	@Test
	void SignedIn_하나는_통과() throws Exception {
		assertThat(problems(SignedInOnly.class)).isEmpty();
	}

	@Test
	void SignedIn_이_다른_표시와_겹치면_문제() throws Exception {
		assertThat(problems(SignedInAndClass.class)).singleElement().asString().contains("둘 이상");
	}

	@Test
	void admin_경로의_SignedIn_은_문제() throws Exception {
		assertThat(adminPathProblems(SignedInOnly.class)).singleElement().asString().contains("/api/admin")
			.contains("SignedInOnly#m").contains("@SignedIn");
		var other = org.springframework.web.servlet.mvc.method.RequestMappingInfo.paths("/api/x").build();
		assertThat(GuardCheck.checkAdminPaths(java.util.Map.of(other, handler(SignedInOnly.class)))).isEmpty();
	}

	@Test
	void API_바로_다음_마디의_변수와_와일드카드는_문제다() throws Exception {
		HandlerMethod h = handler(ClassLevel.class);
		for (String bad : List.of("/api/{area}/probe", "/api/*/x", "/api/**", "/api/admi?/x")) {
			var info = org.springframework.web.servlet.mvc.method.RequestMappingInfo.paths(bad).build();
			assertThat(GuardCheck.checkApiRoot(java.util.Map.of(info, h))).as(bad).singleElement().asString()
				.contains("바로 다음 마디").contains("ClassLevel#m");
		}
		for (String ok : List.of("/api/admin/users/{id}", "/api/admin")) {
			var info = org.springframework.web.servlet.mvc.method.RequestMappingInfo.paths(ok).build();
			assertThat(GuardCheck.checkApiRoot(java.util.Map.of(info, h))).as(ok).isEmpty();
		}
	}

	@Test
	void 첫_마디의_변수와_와일드카드도_문제다() throws Exception {
		HandlerMethod h = handler(ClassLevel.class);
		for (String bad : List.of("/{x}/admin/y", "/**", "/*", "/{*rest}")) {
			var info = org.springframework.web.servlet.mvc.method.RequestMappingInfo.paths(bad).build();
			assertThat(GuardCheck.checkApiRoot(java.util.Map.of(info, h))).as(bad).singleElement().asString()
				.contains("첫 마디").contains("ClassLevel#m");
		}
		for (String ok : List.of("/api/pages/{slug}", "/api/admin/users/{id}", "/error")) {
			var info = org.springframework.web.servlet.mvc.method.RequestMappingInfo.paths(ok).build();
			assertThat(GuardCheck.checkApiRoot(java.util.Map.of(info, h))).as(ok).isEmpty();
		}
	}

	/** 4-D PD-5·P4D-9: 패턴 전체가 이름 있는 변수 한 마디일 때만 허용한다(껍데기의 /{slug}). 여러 마디를 받는 꼴은 그대로 문제다. */
	@Test
	void 첫_마디_변수는_패턴_전체가_한_마디일_때만_통과한다() throws Exception {
		HandlerMethod h = handler(ClassLevel.class);
		var ok = RequestMappingInfo.paths("/{slug}").build();
		assertThat(GuardCheck.checkApiRoot(Map.of(ok, h))).isEmpty();
		for (String bad : List.of("/{x}/admin/y", "/**", "/api/{x}", "/admi?/x", "/{*x}", "/{x:.+}")) {
			var info = RequestMappingInfo.paths(bad).build();
			assertThat(GuardCheck.checkApiRoot(Map.of(info, h))).as(bad).singleElement().asString()
				.contains("바로 다음 마디").contains("ClassLevel#m");
		}
	}

	/** 껍데기 처리기는 ops 패키지다 — /shop/p/{slug} 는 /api/shop 아래가 아니라 커머스 경로가 아니다(PD-5). */
	@Test
	void ops_의_shop_문서_경로는_checkCommerce_에_걸리지_않는다() throws Exception {
		HandlerMethod h = new HandlerMethod(new dev.ondolithj.ops.OpsProbe(), dev.ondolithj.ops.OpsProbe.class.getMethod("m"));
		for (String p : List.of("/shop", "/shop/c/{slug}", "/shop/p/{slug}")) {
			assertThat(GuardCheck.checkCommerce(Map.of(RequestMappingInfo.paths(p).build(), h), true)).as(p).isEmpty();
		}
	}

	@Test
	void 쓰는_권한에_AdminPermission_의_값도_센다() throws Exception {
		assertThat(GuardCheck.used(List.of(handler(LogView.class)))).containsExactly(Permission.LOG_VIEW);
	}

	/** Phase 2 스펙 1.5: 범위 판정을 전역 키에 쓰지 않는다 — 값이 범위 가능이 아니면 기동이 멈춘다. */
	@Test
	void BoardScope_값이_범위_가능이_아니면_문제다() throws Exception {
		assertThat(problems(BoardScopeNotScoped.class)).singleElement().asString().contains("BoardScopeNotScoped#m")
			.contains("@BoardScope").contains("board.view");
		assertThat(problems(BoardScopeRead.class)).isEmpty();
	}

	@Test
	void BoardScope_값도_쓰는_권한으로_센다() throws Exception {
		assertThat(GuardCheck.used(List.of(handler(BoardScopeRead.class)))).containsExactly(Permission.POST_READ);
	}

	@Test
	void 쓰는_권한을_모은다() throws Exception {
		Method m = ClassLevel.class.getDeclaredMethod("m");
		assertThat(GuardCheck.used(List.of(new HandlerMethod(new ClassLevel(), m)))).containsExactly(Permission.ADMIN_ACCESS);
	}

	ConfigurableInstall install(Class<?>... extra) {
		Class<?>[] sources = new Class<?>[extra.length + 1];
		sources[0] = InstallApplication.class;
		System.arraycopy(extra, 0, sources, 1, extra.length);
		InstallTarget target = new InstallTarget(dir.resolve("x.properties"));
		ContextSwitch sw = c -> {
		};
		return () -> new SpringApplicationBuilder(sources).initializers(c -> {
			c.getBeanFactory().registerSingleton("installTarget", target);
			c.getBeanFactory().registerSingleton("contextSwitch", sw);
		}).run("--server.port=0", "--server.address=127.0.0.1").close();
	}

	interface ConfigurableInstall {
		void run();
	}

	@Test
	void 패키지_밖의_처리기는_허용_목록에_없으면_기동이_멈춘다() {
		assertThatThrownBy(install(OutsideConfig.class)::run).hasStackTraceContaining("fixture.guard.Outside");
	}

	@Test
	void 관리자_경로에_admin_access_가_빠진_표시가_있으면_기동이_멈춘다() {
		// 허용 빈이 있으니 「패키지 밖」 때문이 아니다
		assertThatThrownBy(install(fixture.guard.WrongAdminConfig.class, fixture.guard.AllowOutsideConfig.class)::run)
			.hasStackTraceContaining("/api/admin").hasStackTraceContaining("WrongAdminMark");
	}

	@Test
	void API_바로_다음_마디에_변수가_있으면_기동이_멈춘다() {
		// 허용 빈이 있으니 「패키지 밖」 때문이 아니다
		assertThatThrownBy(install(fixture.guard.AreaVariableConfig.class, fixture.guard.AllowOutsideConfig.class)::run)
			.hasStackTraceContaining("/api/ 바로 다음 마디").hasStackTraceContaining("AreaVariable#probe");
	}

	@Test
	void 첫_마디에_변수가_있으면_기동이_멈춘다() {
		// 허용 빈이 있으니 「패키지 밖」 때문이 아니다
		assertThatThrownBy(install(fixture.guard.RootVariableConfig.class, fixture.guard.AllowOutsideConfig.class)::run)
			.hasStackTraceContaining("첫 마디").hasStackTraceContaining("RootVariable#probe");
	}

	@Test
	void 허용_빈이_있으면_패키지_밖의_처리기도_뜬다() {
		install(OutsideConfig.class, fixture.guard.AllowOutsideConfig.class).run();
	}

	@Test
	void DB_의_권한과_코드의_권한이_다르면_운영_기동이_멈춘다() throws Exception {
		try (Connection c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())) {
			c.createStatement().execute("CREATE DATABASE extra");
		}
		String url = pg.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/extra$1");
		Flyway.configure().dataSource(url, pg.getUsername(), pg.getPassword()).load().migrate();
		try (Connection c = DriverManager.getConnection(url, pg.getUsername(), pg.getPassword())) {
			c.createStatement().execute("INSERT INTO permissions (key) VALUES ('ghost.read')");
		}
		ConfigFile config = new ConfigFile(url, pg.getUsername(), pg.getPassword(), URI.create("http://site.ondolith.test"),
				false, ConfigFile.newSealKey(), dir.resolve("u"), dir.resolve("b"), Instant.now());
		assertThatThrownBy(() -> Launcher.startRunning(config, "--server.port=0", "--server.address=127.0.0.1").close())
			.hasStackTraceContaining("ghost.read");
	}

	@Test
	void checkCommerce_는_패키지_밖의_커머스_경로를_문제로_낸다() throws Exception {
		HandlerMethod h = new HandlerMethod(new ClassLevel(), ClassLevel.class.getMethod("m"));
		for (String p : List.of("/api/shop", "/api/shop/x", "/api/admin/shop/x")) {
			assertThat(GuardCheck.checkCommerce(Map.of(RequestMappingInfo.paths(p).build(), h), false)).as(p).singleElement()
				.asString().contains("커머스 경로는 dev.ondolithj.commerce 안에만 둔다");
		}
	}

	@Test
	void checkCommerce_는_패키지_안의_비커머스_경로를_문제로_낸다() throws Exception {
		HandlerMethod h = new HandlerMethod(new PlainProbe(), PlainProbe.class.getMethod("m"));
		for (String p : List.of("/api/x", "/api/shopping")) {
			assertThat(GuardCheck.checkCommerce(Map.of(RequestMappingInfo.paths(p).build(), h), false)).as(p).singleElement()
				.asString().contains("commerce 패키지의 처리기는 /api/shop·/api/admin/shop·/api/webhooks/payment 아래에만 둔다");
		}
		for (String p : List.of("/api/shop/x", "/api/admin/shop/y")) {
			assertThat(GuardCheck.checkCommerce(Map.of(RequestMappingInfo.paths(p).build(), h), false)).as(p).isEmpty();
		}
	}

	@Test
	void checkCommerce_는_접두만_닮은_경로를_문제로_보지_않는다() throws Exception {
		HandlerMethod h = new HandlerMethod(new ClassLevel(), ClassLevel.class.getMethod("m"));
		for (String p : List.of("/api/shopping", "/api/admin/shopping")) {
			assertThat(GuardCheck.checkCommerce(Map.of(RequestMappingInfo.paths(p).build(), h), false)).as(p).isEmpty();
		}
	}

	/** 3-E PE-26(코어 변경 여섯째): PG 웹훅 접두 하나만 커머스 경로다 — commerce 처리기는 그 아래에서 뜬다. */
	@Test
	void checkCommerce_는_패키지_안의_PG_웹훅_경로를_통과시킨다() throws Exception {
		HandlerMethod h = new HandlerMethod(new PlainProbe(), PlainProbe.class.getMethod("m"));
		for (String p : List.of("/api/webhooks/payment/{pg}", "/api/webhooks/payment/toss")) {
			assertThat(GuardCheck.checkCommerce(Map.of(RequestMappingInfo.paths(p).build(), h), false)).as(p).isEmpty();
		}
	}

	@Test
	void checkCommerce_는_패키지_밖의_PG_웹훅_경로를_문제로_낸다() throws Exception {
		HandlerMethod h = new HandlerMethod(new ClassLevel(), ClassLevel.class.getMethod("m"));
		assertThat(GuardCheck.checkCommerce(Map.of(RequestMappingInfo.paths("/api/webhooks/payment/{pg}").build(), h), false))
			.singleElement().asString().contains("커머스 경로는 dev.ondolithj.commerce 안에만 둔다");
	}

	/** 접두는 정확히 /api/webhooks/payment 다 — /api/webhooks 전체를 열지 않는다. */
	@Test
	void checkCommerce_는_패키지_안의_다른_웹훅_경로를_문제로_낸다() throws Exception {
		HandlerMethod h = new HandlerMethod(new PlainProbe(), PlainProbe.class.getMethod("m"));
		for (String p : List.of("/api/webhooks", "/api/webhooks/other", "/api/webhooks/paymentx", "/api/webhooks/{x}/payment")) {
			assertThat(GuardCheck.checkCommerce(Map.of(RequestMappingInfo.paths(p).build(), h), false)).as(p).singleElement()
				.asString().contains("commerce 패키지의 처리기는");
		}
		HandlerMethod outside = new HandlerMethod(new ClassLevel(), ClassLevel.class.getMethod("m"));
		for (String p : List.of("/api/webhooks/other", "/api/webhooks/paymentx")) {
			assertThat(GuardCheck.checkCommerce(Map.of(RequestMappingInfo.paths(p).build(), outside), false)).as(p).isEmpty();
		}
	}

	@Test
	void 패키지_밖의_커머스_경로_처리기를_더하면_운영_기동이_멈춘다() {
		AuthFixture other = new AuthFixture();
		try {
			assertThatThrownBy(() -> other.start(false, "--spring.main.sources=fixture.guard.ShopOutsideConfig"))
				.hasStackTraceContaining("커머스 경로는 dev.ondolithj.commerce 안에만 둔다")
				.hasStackTraceContaining("ShopOutside#probe");
		}
		finally {
			other.close();
		}
	}

	@Test
	void cms_에_CommerceModule_을_소스로_더하면_운영_기동이_멈춘다() {
		// site.type 행이 없는 새 DB 라 cms 다. Launcher 밖의 길로 커머스 패키지가 들어와도 열리지 않는다(FR-710)
		AuthFixture other = new AuthFixture();
		try {
			assertThatThrownBy(() -> other.start(false, "--spring.main.sources=dev.ondolithj.commerce.CommerceModule"))
				.hasStackTraceContaining("cms 사이트에는 commerce 처리기를 두지 않는다")
				.hasStackTraceContaining("CategoriesController#");
		}
		finally {
			other.close();
		}
	}

	static final String ORDER_VIEW_ONLY = "cms + 주문 있음에서는 commerce.orderview 의 GET 처리기만 둔다";

	/**
	 * 3-F 스펙 PF-22 ⑥, P3F-15: cms + 주문 있음에서 commerce 처리기는 패키지가 정확히 commerce.orderview(하위 패키지 아님)이고 메서드 집합이
	 * 정확히 {GET} 이어야 한다 — 메서드 없는 매핑(모든 메서드를 받는다)·GET 이 섞인 집합도 문제다. commerce 밖의 처리기는 보지 않는다.
	 */
	@Test
	void checkOrderView_는_orderview_의_GET_만_통과시킨다() throws Exception {
		HandlerMethod view = new HandlerMethod(new ViewProbe(), ViewProbe.class.getMethod("m"));
		String path = "/api/admin/shop/orders";
		assertThat(GuardCheck.checkOrderView(Map.of(RequestMappingInfo.paths(path).methods(RequestMethod.GET).build(), view))).isEmpty();
		HandlerMethod core = new HandlerMethod(new ClassLevel(), ClassLevel.class.getMethod("m"));
		assertThat(GuardCheck.checkOrderView(Map.of(RequestMappingInfo.paths("/api/admin/x").methods(RequestMethod.POST).build(), core)))
			.isEmpty();
		Map<String, Map<RequestMappingInfo, HandlerMethod>> bad = Map.of(
				"commerce 루트 GET", Map.of(RequestMappingInfo.paths(path).methods(RequestMethod.GET).build(),
						new HandlerMethod(new PlainProbe(), PlainProbe.class.getMethod("m"))),
				"orderview POST", Map.of(RequestMappingInfo.paths(path).methods(RequestMethod.POST).build(), view),
				"orderview 메서드 없음", Map.of(RequestMappingInfo.paths(path).build(), view),
				"orderview GET+POST", Map.of(RequestMappingInfo.paths(path).methods(RequestMethod.GET, RequestMethod.POST).build(), view),
				"orderview 하위 패키지 GET", Map.of(RequestMappingInfo.paths(path).methods(RequestMethod.GET).build(),
						new HandlerMethod(new SubProbe(), SubProbe.class.getMethod("m"))));
		bad.forEach((name, mapping) -> assertThat(GuardCheck.checkOrderView(mapping)).as(name).singleElement().asString()
			.contains(ORDER_VIEW_ONLY));
	}

	/** 주문이 있는 cms 에 커머스 모듈이 들어와도(소스·스캔) 상태를 바꾸는 처리기는 열리지 않는다 — checkOrderView 가 기동을 멈춘다(V20). */
	@Test
	void cms_주문_있음에_CommerceModule_을_소스로_더하면_운영_기동이_멈춘다() throws Exception {
		AuthFixture other = new AuthFixture();
		try {
			other.pg.start();
			TestShop.markOrders(other.pg.getJdbcUrl(), other.pg.getUsername(), other.pg.getPassword());
			assertThatThrownBy(() -> other.start(false, "--spring.main.sources=dev.ondolithj.commerce.CommerceModule"))
				.hasStackTraceContaining(ORDER_VIEW_ONLY)
				.hasStackTraceContaining("CategoriesController#");
		}
		finally {
			other.close();
		}
	}

	// --- 사이트 확장(사이트 확장 스펙 2.4): 사이트 처리기는 모듈 패키지 아래 /api/app + @AppApi 만, siteext 는 세 접두만 ---

	static final GuardCheck.SitePackage SITE = new GuardCheck.SitePackage("fixture.site");

	/** dev.ondolithj 의 처리기에 단 @AppApi(코어가 /api/app 밖에 달면 안 된다). */
	static class CoreApp {
		@AppApi(Auth.APP)
		public String m() {
			return "";
		}
	}

	static Map<RequestMappingInfo, HandlerMethod> at(String path, Class<?> type) throws Exception {
		return Map.of(RequestMappingInfo.paths(path).build(), handler(type));
	}

	static List<String> siteProblems(String path, Class<?> type, GuardCheck.SitePackage site) throws Exception {
		List<String> p = new ArrayList<>(GuardCheck.check(List.of(handler(type)), Set.of(), site));
		p.addAll(GuardCheck.checkApp(at(path, type), site));
		return p;
	}

	@Test
	void 밖_패키지_처리기는_사이트_모듈_패키지_아래만_된다() throws Exception {
		assertThat(siteProblems("/api/app/v1/x", SiteProbes.App.class, SITE)).isEmpty();
		assertThat(siteProblems("/api/app/v1/x", SiteProbes.App.class, null)).anySatisfy(s -> assertThat(s).contains("허용 목록에 없다"));
		// 접두만 닮은 패키지는 사이트가 아니다
		assertThat(siteProblems("/api/app/v1/x", SiteProbes.App.class, new GuardCheck.SitePackage("fixture.si")))
			.anySatisfy(s -> assertThat(s).contains("허용 목록에 없다"));
	}

	@Test
	void 사이트_처리기는_AppApi_하나만_단다() throws Exception {
		assertThat(siteProblems("/api/app/v1/x", SiteProbes.None.class, SITE)).anySatisfy(s -> assertThat(s).contains("표시가 없다"));
		assertThat(siteProblems("/api/app/v1/x", SiteProbes.Public.class, SITE)).anySatisfy(s -> assertThat(s).contains("@AppApi"));
		assertThat(siteProblems("/api/app/v1/x", SiteProbes.AppAndPermission.class, SITE)).anySatisfy(s -> assertThat(s).contains("둘 이상"));
	}

	@Test
	void 사이트_처리기는_api_app_아래_코어_몫이_아닌_곳에만_둔다() throws Exception {
		for (String p : List.of("/api/app/auth/code", "/api/app/auth", "/api/admin/x", "/api/admin/app-api", "/api/other", "/api/app",
				"/api/app/{v}/x", "/api/app/**", "/api/app/v?/x", "/x")) {
			assertThat(siteProblems(p, SiteProbes.App.class, SITE)).as(p).isNotEmpty();
		}
		assertThat(siteProblems("/api/app/v1/{id}", SiteProbes.App.class, SITE)).isEmpty();
	}

	@Test
	void 코어_처리기는_api_app_에_둘_수_없고_AppApi_는_api_app_밖에_달_수_없다() throws Exception {
		assertThat(GuardCheck.checkApp(at("/api/app/v1/x", ClassLevel.class), SITE)).singleElement().asString().contains("/api/app");
		assertThat(GuardCheck.checkApp(at("/api/x", CoreApp.class), SITE)).singleElement().asString().contains("@AppApi");
	}

	@Test
	void siteext_처리기는_앱_로그인_A_213_A_215_경로에만_둔다() throws Exception {
		for (String p : List.of("/api/admin/app-api", "/api/admin/app-api/keys/{id}/revoke", "/api/admin/sms", "/api/admin/sms/test")) {
			assertThat(GuardCheck.checkApp(at(p, SiteextProbe.class), SITE)).as(p).isEmpty();
		}
		for (String p : List.of("/api/admin/settings", "/api/app/v1/x", "/api/admin/app-apix", "/api/site")) {
			assertThat(GuardCheck.checkApp(at(p, SiteextProbe.class), SITE)).as(p).isNotEmpty();
		}
		// 앱 로그인 경로라도 @AppApi 는 단다
		assertThat(GuardCheck.checkApp(at("/api/app/auth/code", SiteextProbe.class), SITE)).singleElement().asString().contains("@AppApi");
	}

	// --- 사이트 관리자(사이트 확장 스펙 PR2): /api/admin/site/ 는 사이트 모듈 + @SiteAdmin(등록된 키)만 ---

	/** dev.ondolithj 의 처리기에 단 @SiteAdmin(코어가 /api/admin/site 를 쓰면 안 된다). */
	static class CoreSiteAdmin {
		@dev.ondolithj.site.SiteAdmin("site.notes_view")
		public String m() {
			return "";
		}
	}

	@Test
	void 사이트_처리기는_api_admin_site_아래에_SiteAdmin_으로도_둔다() throws Exception {
		for (String p : List.of("/api/admin/site/notes", "/api/admin/site/notes/{id}", "/api/admin/site/a/b")) {
			assertThat(siteProblems(p, SiteProbes.Admin.class, SITE)).as(p).isEmpty();
		}
		// 표시가 @SiteAdmin 이 아니면 거부한다
		assertThat(siteProblems("/api/admin/site/x", SiteProbes.App.class, SITE)).anySatisfy(s -> assertThat(s).contains("@SiteAdmin"));
		assertThat(siteProblems("/api/admin/site/x", SiteProbes.Public.class, SITE)).anySatisfy(s -> assertThat(s).contains("@SiteAdmin"));
		assertThat(siteProblems("/api/admin/site/x", SiteProbes.None.class, SITE)).anySatisfy(s -> assertThat(s).contains("표시가 없다"));
	}

	@Test
	void SiteAdmin_은_api_admin_site_아래에만_단다() throws Exception {
		// 접두는 빗금까지 본다 — 코어의 /api/admin/site-type 과 겹치지 않게
		for (String p : List.of("/api/app/v1/x", "/api/admin/site-type", "/api/admin/site", "/api/admin/sitex/a", "/api/admin/x")) {
			assertThat(siteProblems(p, SiteProbes.Admin.class, SITE)).as(p).anySatisfy(s -> assertThat(s).contains("@SiteAdmin"));
		}
	}

	@Test
	void api_admin_site_는_사이트_모듈만_쓴다() throws Exception {
		assertThat(GuardCheck.checkApp(at("/api/admin/site/x", CoreSiteAdmin.class), SITE)).isNotEmpty()
			.anySatisfy(s -> assertThat(s).contains("사이트 모듈"));
		assertThat(GuardCheck.checkApp(at("/api/admin/site/x", SiteextProbe.class), SITE)).isNotEmpty();
		// 사이트가 없는 실행 파일에서도 같다
		assertThat(GuardCheck.checkApp(at("/api/admin/site/x", CoreSiteAdmin.class), null)).isNotEmpty();
	}

	@Test
	void SiteAdmin_의_키는_등록된_사이트_키여야_한다() throws Exception {
		assertThat(GuardCheck.checkSiteKeys(at("/api/admin/site/x", SiteProbes.Admin.class), Set.of("site.notes_view"))).isEmpty();
		assertThat(GuardCheck.checkSiteKeys(at("/api/admin/site/x", SiteProbes.AdminUnknown.class), Set.of("site.notes_view")))
			.singleElement().asString().contains("site.nope");
		// 확장 목록이 없으면 어느 키도 등록되지 않았다
		assertThat(GuardCheck.checkSiteKeys(at("/api/admin/site/x", SiteProbes.Admin.class), Set.of())).hasSize(1);
		assertThat(GuardCheck.checkSiteKeys(at("/api/app/v1/x", SiteProbes.App.class), Set.of())).isEmpty();
	}

	/** PERSON 처리기는 문자 로그인(SiteExtension.phone)이 있어야 한다(사이트 확장 스펙 4절 PR3) — 없으면 토큰을 받을 길이 없어 늘 401 인 라우트가 된다. */
	@Test
	void PERSON_처리기가_있는데_phone_이_없으면_거부한다() throws Exception {
		assertThat(GuardCheck.checkPerson(at("/api/app/v1/me", SiteProbes.Person.class), false)).singleElement().asString()
			.contains("SiteProbes$Person#m").contains("phone");
		assertThat(GuardCheck.checkPerson(at("/api/app/v1/me", SiteProbes.Person.class), true)).isEmpty();
		assertThat(GuardCheck.checkPerson(at("/api/app/v1/x", SiteProbes.App.class), false)).isEmpty();
		assertThat(siteProblems("/api/app/v1/me", SiteProbes.Person.class, SITE)).isEmpty();
	}

	@Test
	void AppApi_없는_사이트_처리기가_있으면_기동이_멈춘다() {
		assertThatThrownBy(install(fixture.site.UnmarkedSite.class)::run).hasStackTraceContaining("Unmarked#open")
			.hasStackTraceContaining("@AppApi");
	}

	@Test
	void 사이트가_있으면_RouterFunction_빈과_URL_이름_빈은_기동이_멈춘다() {
		assertThatThrownBy(install(fixture.site.RoutedSite.class)::run).hasStackTraceContaining("RouterFunction 빈 routedOpen")
			.hasStackTraceContaining("/named-open");
	}

	/**
	 * 권한 표 대조(사이트 확장 스펙 2.4): 코드 = enum ∪ 등록된 사이트 키. DB 에 남은 site.* 는 등록되지 않았어도 문제가 아니다 — 사이트 jar 에서 코어 jar 로
	 * 돌아가도 뜬다. 컨텍스트 없이 사이트 시험 컨테이너의 새 database 에 코어 Flyway 만 돌려 부른다.
	 */
	@Test
	void checkDb_는_등록된_사이트_키를_코드로_세고_남은_site_키는_문제로_세지_않는다() throws Exception {
		String db = dev.ondolithj.siteext.SiteFixture.newDatabase();
		String url = dev.ondolithj.siteext.SiteFixture.url(db);
		var user = dev.ondolithj.siteext.SiteFixture.PG.getUsername();
		var pass = dev.ondolithj.siteext.SiteFixture.PG.getPassword();
		Flyway.configure().dataSource(url, user, pass).locations("classpath:db/migration").load().migrate();
		var ds = new org.springframework.jdbc.datasource.DriverManagerDataSource(url, user, pass);
		assertThat(GuardCheck.checkDb(ds, Set.of())).isEmpty();
		try (Connection c = DriverManager.getConnection(url, user, pass)) {
			c.createStatement().execute("INSERT INTO permissions (key) VALUES ('site.gone'), ('site.kept')");
		}
		assertThat(GuardCheck.checkDb(ds, Set.of())).isEmpty();
		assertThat(GuardCheck.checkDb(ds, Set.of("site.kept"))).isEmpty();
		assertThat(GuardCheck.checkDb(ds, Set.of("site.missing"))).singleElement().asString().contains("코드에만").contains("site.missing");
		// site 가 아닌 낯선 키는 그대로 문제다
		try (Connection c = DriverManager.getConnection(url, user, pass)) {
			c.createStatement().execute("INSERT INTO permissions (key) VALUES ('ghost.key')");
		}
		assertThat(GuardCheck.checkDb(ds, Set.of())).singleElement().asString().contains("DB 에만").contains("ghost.key");
	}
}
