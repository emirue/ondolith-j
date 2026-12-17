package dev.ondolithj.auth;

import dev.ondolithj.shared.SiteMode;
import dev.ondolithj.site.AppApi;
import dev.ondolithj.site.Auth;
import dev.ondolithj.site.SiteAdmin;
import dev.ondolithj.site.SiteExtension;
import dev.ondolithj.site.SitePermission;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.handler.BeanNameUrlHandlerMapping;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 기동 점검(1-A 스펙 5절, ondolith D15 4.4). 웹 서버가 요청을 받기 전에 돌고, 하나라도 어긋나면 기동을 멈춘다.
 * URL 층은 permitAll 이라, 기본 거부는 이 점검이 맡는다 — 표시 없는 API 는 앱이 뜨지 않는다.
 */
@Component
public class GuardCheck implements SmartInitializingSingleton {

	/** dev.ondolithj 밖에서 허용할 처리기의 패키지 접두사. 시험만 쓴다(운영 설정 속성으로는 열 수 없다). */
	public record Allowed(String packagePrefix) {
	}

	/**
	 * 사이트 모듈의 패키지(사이트 확장 스펙 2.4). 이 아래의 처리기만 dev.ondolithj 밖에서 받는다. Launcher 가 코드로 등록하고 설정 속성으로는 열 수 없다
	 * (Allowed 와 같은 원칙).
	 */
	public record SitePackage(String name) {

		boolean contains(String pkg) {
			return pkg.equals(name) || pkg.startsWith(name + ".");
		}
	}

	private static final Logger log = LoggerFactory.getLogger(GuardCheck.class);

	private static final String SITEEXT = "dev.ondolithj.siteext";

	/** 사이트 앱 경로: /api/app/ 바로 다음 마디가 글자이고 코어 몫(auth)이 아니다 — 변수·와일드카드로 코어의 /api/app/auth 를 받지 못하게. */
	private static final Pattern SITE_APP = Pattern.compile("^/api/app/(?!auth(?:/|$))[A-Za-z0-9._~-]+(?:/.*)?$");

	/** Boot 의 오류 처리기(/error). 우리 코드가 아니지만 늘 있다. */
	private static final String BOOT_ERROR = "org.springframework.boot.webmvc.autoconfigure.error";

	private static final Pattern API_ROOT_VARIABLE = Pattern.compile("^/(api/)?[^/]*[{*?]");

	/** 패턴 전체가 이름 있는 변수 한 마디(껍데기의 /{slug}, 4-D PD-5). 이 꼴은 /api/admin/x 를 받을 수 없다. */
	private static final Pattern SINGLE_VARIABLE = Pattern.compile("^/\\{[A-Za-z][A-Za-z0-9]*\\}$");

	private final ListableBeanFactory beans;

	private final ObjectProvider<DataSource> dataSource;

	private final ObjectProvider<Allowed> allowed;

	private final ObjectProvider<SiteMode> siteMode;

	private final ObjectProvider<SitePackage> sitePackage;

	private final ObjectProvider<SiteExtension> siteExtension;

	GuardCheck(ListableBeanFactory beans, ObjectProvider<DataSource> dataSource, ObjectProvider<Allowed> allowed,
			ObjectProvider<SiteMode> siteMode, ObjectProvider<SitePackage> sitePackage, ObjectProvider<SiteExtension> siteExtension) {
		this.beans = beans;
		this.dataSource = dataSource;
		this.allowed = allowed;
		this.siteMode = siteMode;
		this.sitePackage = sitePackage;
		this.siteExtension = siteExtension;
	}

	@Override
	public void afterSingletonsInstantiated() {
		Map<RequestMappingInfo, HandlerMethod> mappings = new HashMap<>();
		beans.getBeansOfType(RequestMappingHandlerMapping.class).values().forEach(m -> mappings.putAll(m.getHandlerMethods()));
		List<HandlerMethod> handlers = List.copyOf(mappings.values());
		Set<String> prefixes = Stream.concat(Stream.of(BOOT_ERROR), allowed.stream().map(Allowed::packagePrefix))
			.collect(Collectors.toSet());
		SitePackage site = sitePackage.getIfAvailable();
		// 등록된 사이트 키(사이트 확장 스펙 2.4). 사이트 모듈이 없으면 비었다
		Set<String> siteKeys = siteExtension.stream().flatMap(e -> e.permissions().stream()).map(SitePermission::key)
			.collect(Collectors.toSet());
		List<String> problems = new ArrayList<>(check(handlers, prefixes, site));
		problems.addAll(checkAdminPaths(mappings));
		problems.addAll(checkApiRoot(mappings));
		problems.addAll(checkApp(mappings, site));
		problems.addAll(checkSiteKeys(mappings, siteKeys));
		problems.addAll(checkPerson(mappings, siteExtension.stream().anyMatch(e -> e.phone() != null)));
		if (site != null) {
			problems.addAll(checkUrlHandlers(beans));
		}
		SiteMode mode = siteMode.getIfAvailable();
		problems.addAll(checkCommerce(mappings, mode == SiteMode.CMS));
		if (mode == SiteMode.CMS_ORDERS) {
			problems.addAll(checkOrderView(mappings));
		}
		Set<Permission> used = used(handlers);
		DataSource ds = dataSource.getIfAvailable();
		if (ds != null) {
			problems.addAll(checkDb(ds, siteKeys));
			EnumSet<Permission> unused = EnumSet.allOf(Permission.class);
			unused.removeAll(used);
			// cms 에 없는 쇼핑몰 전용 키는 경고가 아니라 INFO 한 줄이다(3-A1 스펙 A1-5). 운영 컨텍스트에는 siteMode 빈이 늘 있다.
			// 주문이 남은 cms 도 같다(3-F PF-22 ⑥). 설치 컨텍스트는 모드가 없어(null) 접지 않는다 — != SHOP 으로 쓰지 않는다
			boolean cms = mode == SiteMode.CMS || mode == SiteMode.CMS_ORDERS;
			List<String> folded = unused.stream().filter(p -> cms && p.shop()).map(Permission::key).toList();
			unused.stream().filter(p -> !(cms && p.shop())).forEach(p -> log.warn("어느 API 도 쓰지 않는 권한: {}", p.key()));
			if (!folded.isEmpty()) {
				log.info("사이트 유형 cms — 쇼핑몰이 아니라 등록하지 않은 API·권한: {}", String.join(", ", folded));
			}
		}
		if (!problems.isEmpty()) {
			throw new IllegalStateException("권한 표시 점검 실패:\n- " + String.join("\n- ", problems));
		}
	}

	/**
	 * 처리기마다 문제를 모은다. dev.ondolithj 밖은 허용 접두사에 있으면 넘기고, 사이트 모듈 패키지 아래면 코어와 같은 표시 규칙을 받고(어느 표시인지는
	 * checkApp 이 @AppApi·@SiteAdmin 으로 좁힌다), 둘 다 아니면 문제다.
	 */
	static List<String> check(Collection<HandlerMethod> handlers, Set<String> allowedPrefixes, SitePackage site) {
		List<String> problems = new ArrayList<>();
		for (HandlerMethod h : handlers) {
			Class<?> type = h.getBeanType();
			Method m = h.getMethod();
			String name = type.getName() + "#" + m.getName();
			if (!type.getPackageName().startsWith("dev.ondolithj")) {
				if (allowedPrefixes.stream().anyMatch(type.getPackageName()::startsWith)) {
					continue;
				}
				if (site == null || !site.contains(type.getPackageName())) {
					problems.add(name + ": dev.ondolithj 밖의 처리기다(허용 목록에 없다)");
					continue;
				}
			}
			if (m.isAnnotationPresent(PreAuthorize.class) || type.isAnnotationPresent(PreAuthorize.class)) {
				problems.add(name + ": @PreAuthorize 를 직접 쓰지 않는다(@RequiresPermission·@AdminPermission·@PublicApi·@SignedIn·@AppApi·@SiteAdmin)");
				continue;
			}
			// 메타 애너테이션까지 센다 — 누가 만든 합성 애너테이션의 @PreAuthorize 가 클래스의 표시를 덮을 수 있다
			long marks = Stream.of(RequiresPermission.class, AdminPermission.class, PublicApi.class, SignedIn.class, AppApi.class,
					SiteAdmin.class)
				.mapToLong(a -> Stream.of(m, type).filter(e -> AnnotatedElementUtils.hasAnnotation(e, a)).count()).sum();
			long rules = Stream.of(m, type)
				.mapToLong(e -> AnnotatedElementUtils.findAllMergedAnnotations(e, PreAuthorize.class).size()).sum();
			if (marks == 0) {
				problems.add(name + ": 권한 표시가 없다(@RequiresPermission·@AdminPermission·@PublicApi·@SignedIn·@AppApi·@SiteAdmin)");
			}
			else if (marks > 1 || rules > 1) {
				problems.add(name + ": 권한 표시가 둘 이상이다(메서드·클래스 합쳐 하나)");
			}
			// 보안 프록시가 가로채지 못해 표시가 있어도 열린다(일회성 확인: 익명 200)
			else if (Modifier.isPrivate(m.getModifiers())) {
				problems.add(name + ": private 처리 메서드는 권한 검사가 걸리지 않는다");
			}
			else if (Modifier.isFinal(m.getModifiers())) {
				problems.add(name + ": final 처리 메서드는 권한 검사가 걸리지 않는다");
			}
			else if (Modifier.isStatic(m.getModifiers())) {
				problems.add(name + ": static 처리 메서드는 권한 검사가 걸리지 않는다");
			}
			// 범위 판정을 전역 키에 쓰지 않는다(Phase 2 스펙 1.5)
			BoardScope scope = AnnotatedElementUtils.findMergedAnnotation(m, BoardScope.class);
			if (scope != null) {
				Arrays.stream(scope.value()).filter(p -> !p.scoped())
					.forEach(p -> problems.add(name + ": @BoardScope 는 범위 가능 권한만 된다(" + p.key() + ")"));
			}
		}
		return problems;
	}

	/**
	 * /api/admin/** 는 관리자 트리 진입 경계다(1-A 스펙 5절, D15 1.2) — 공개·로그인만 표시(@PublicApi·@SignedIn)를 달 수 없고,
	 * @RequiresPermission 은 ADMIN_ACCESS 만 된다. 다른 권한은 @AdminPermission 으로 admin.access 와 함께 요구한다(1-B1 스펙 3절).
	 */
	static List<String> checkAdminPaths(Map<RequestMappingInfo, HandlerMethod> mappings) {
		List<String> problems = new ArrayList<>();
		mappings.forEach((info, h) -> {
			boolean admin = info.getPatternValues().stream().anyMatch(p -> p.equals("/api/admin") || p.startsWith("/api/admin/"));
			boolean open = Stream.of(h.getMethod(), h.getBeanType())
				.anyMatch(e -> AnnotatedElementUtils.hasAnnotation(e, PublicApi.class));
			String name = h.getBeanType().getName() + "#" + h.getMethod().getName();
			if (admin && open) {
				problems.add(name + ": /api/admin 경로에 @PublicApi 를 달 수 없다");
			}
			if (admin && Stream.of(h.getMethod(), h.getBeanType()).anyMatch(e -> AnnotatedElementUtils.hasAnnotation(e, SignedIn.class))) {
				problems.add(name + ": /api/admin 경로에 @SignedIn 을 달 수 없다");
			}
			RequiresPermission r = requires(h);
			if (admin && r != null && r.value() != Permission.ADMIN_ACCESS) {
				problems.add(name + ": /api/admin 경로의 @RequiresPermission 은 ADMIN_ACCESS 만 된다(@AdminPermission 을 쓴다)");
			}
		});
		return problems;
	}

	/**
	 * 첫 마디나 /api/ 바로 다음 마디의 변수·와일드카드(/{x}/admin/y, /**, /api/{area}/x, /api/**, /api/admi?/x 처럼 { · * · ? 가
	 * 든 것 — PathPattern 에서 ? 는 한 글자 와일드카드다)는 /api/admin/x 요청을 받지만
	 * 관리자 경로로 세지 않는다 — checkAdminPaths 를 비켜 간다(1-B2 스펙 7절 M-7, 1-C1 스펙 9절 M-11). 더 깊은 마디의 변수는 된다.
	 * 예외는 패턴 전체가 이름 있는 변수 한 마디일 때뿐이다(4-D PD-5). /{*x}·/{x:.+} 는 여러 마디를 받아 그대로 막는다.
	 */
	static List<String> checkApiRoot(Map<RequestMappingInfo, HandlerMethod> mappings) {
		List<String> problems = new ArrayList<>();
		mappings.forEach((info, h) -> {
			if (info.getPatternValues().stream()
				.anyMatch(p -> API_ROOT_VARIABLE.matcher(p).find() && !SINGLE_VARIABLE.matcher(p).matches())) {
				problems.add(h.getBeanType().getName() + "#" + h.getMethod().getName()
						+ ": 첫 마디나 /api/ 바로 다음 마디에 변수·와일드카드를 쓸 수 없다");
			}
		});
		return problems;
	}

	/**
	 * 커머스 경로 ⇔ commerce 패키지(3-A1 스펙 A1-3). commerce 패키지는 shop 일 때만 뜬다(A1-1). 커머스 경로의 처리기가 패키지 밖에 있으면
	 * cms 에도 열리고, 패키지 안의 비커머스 경로는 cms 에서 사라질 코어 API 다. 첫 마디 변수 금지(checkApiRoot)로 /api/{x}/… 도 비켜 갈 수 없다.
	 * cms 로 떴는데 commerce 처리기가 있으면(누가 소스·스캔으로 모듈을 더함) 그것도 문제다(FR-710). 설치 컨텍스트는 모드가 없어 cms 가 거짓이다.
	 */
	static List<String> checkCommerce(Map<RequestMappingInfo, HandlerMethod> mappings, boolean cms) {
		List<String> problems = new ArrayList<>();
		mappings.forEach((info, h) -> {
			String pkg = h.getBeanType().getPackageName();
			boolean inCommerce = pkg.equals("dev.ondolithj.commerce") || pkg.startsWith("dev.ondolithj.commerce.");
			String name = h.getBeanType().getName() + "#" + h.getMethod().getName();
			if (!inCommerce && info.getPatternValues().stream().anyMatch(GuardCheck::commercePath)) {
				problems.add(name + ": 커머스 경로는 dev.ondolithj.commerce 안에만 둔다");
			}
			if (inCommerce && !info.getPatternValues().stream().allMatch(GuardCheck::commercePath)) {
				problems.add(name + ": commerce 패키지의 처리기는 /api/shop·/api/admin/shop·/api/webhooks/payment 아래에만 둔다");
			}
			if (cms && inCommerce) {
				problems.add(name + ": cms 사이트에는 commerce 처리기를 두지 않는다(CommerceModule 은 shop 일 때만 더한다)");
			}
		});
		return problems;
	}

	/**
	 * cms + 주문 있음(3-F 스펙 PF-22 ⑥, 12.3 Ruling 1): commerce 처리기는 패키지가 정확히 commerce.orderview(하위 패키지 아님)이고 매핑의 메서드
	 * 집합이 정확히 {GET} 이어야 한다. 메서드 없는 매핑은 모든 메서드를 받으므로 문제다. 상태를 바꾸는 경로가 cms 에 열리지 않게 한다.
	 */
	static List<String> checkOrderView(Map<RequestMappingInfo, HandlerMethod> mappings) {
		List<String> problems = new ArrayList<>();
		mappings.forEach((info, h) -> {
			String pkg = h.getBeanType().getPackageName();
			boolean inCommerce = pkg.equals("dev.ondolithj.commerce") || pkg.startsWith("dev.ondolithj.commerce.");
			if (inCommerce && !(pkg.equals("dev.ondolithj.commerce.orderview")
					&& info.getMethodsCondition().getMethods().equals(Set.of(RequestMethod.GET)))) {
				problems.add(h.getBeanType().getName() + "#" + h.getMethod().getName()
						+ ": cms + 주문 있음에서는 commerce.orderview 의 GET 처리기만 둔다");
			}
		});
		return problems;
	}

	/**
	 * 앱 API·사이트 관리자 API(사이트 확장 스펙 2.4). /api/app/ 은 사이트 모듈(코어 몫 auth 밖)과 siteext(앱 로그인 auth)만 쓰고, 그 처리기는 모두
	 * @AppApi 를 단다. /api/admin/site/ 는 사이트 모듈만 쓰고 @SiteAdmin 을 단다. 사이트 처리기는 이 둘 밖의 경로에 둘 수 없고, siteext 는 앱 로그인·
	 * A-213·A-215 접두에만 둔다. @AppApi 는 /api/app/ 밖에, @SiteAdmin 은 /api/admin/site/ 밖에 달 수 없다.
	 */
	static List<String> checkApp(Map<RequestMappingInfo, HandlerMethod> mappings, SitePackage site) {
		List<String> problems = new ArrayList<>();
		mappings.forEach((info, h) -> {
			String pkg = h.getBeanType().getPackageName();
			String name = h.getBeanType().getName() + "#" + h.getMethod().getName();
			Set<String> paths = info.getPatternValues();
			boolean app = Stream.of(h.getMethod(), h.getBeanType()).anyMatch(e -> AnnotatedElementUtils.hasAnnotation(e, AppApi.class));
			boolean admin = Stream.of(h.getMethod(), h.getBeanType()).anyMatch(e -> AnnotatedElementUtils.hasAnnotation(e, SiteAdmin.class));
			boolean appPath = paths.stream().anyMatch(p -> p.startsWith("/api/app/"));
			boolean adminPath = paths.stream().anyMatch(GuardCheck::siteAdminPath);
			boolean inSite = site != null && site.contains(pkg);
			boolean inSiteext = pkg.equals(SITEEXT) || pkg.startsWith(SITEEXT + ".");
			if (inSite) {
				paths.stream().filter(p -> !SITE_APP.matcher(p).matches() && !siteAdminPath(p))
					.forEach(p -> problems.add(name + ": 사이트 처리기는 /api/app/ 아래(코어 몫 auth 밖, 다음 마디는 글자)나 /api/admin/site/ 아래에만 둔다: " + p));
			}
			else if (inSiteext) {
				paths.stream().filter(p -> !siteextPath(p))
					.forEach(p -> problems.add(name + ": siteext 처리기는 /api/app/auth·/api/admin/app-api·/api/admin/sms 아래에만 둔다: " + p));
			}
			else if (appPath) {
				problems.add(name + ": /api/app 경로는 사이트 모듈과 siteext 만 쓴다");
			}
			if (adminPath && !inSite) {
				problems.add(name + ": /api/admin/site 경로는 사이트 모듈만 쓴다");
			}
			if ((inSite || inSiteext) && appPath && !app) {
				problems.add(name + ": /api/app 처리기에는 @AppApi 를 단다");
			}
			if (inSite && adminPath && !admin) {
				problems.add(name + ": /api/admin/site 처리기에는 @SiteAdmin 을 단다");
			}
			if (app && !paths.stream().allMatch(p -> p.startsWith("/api/app/"))) {
				problems.add(name + ": @AppApi 는 /api/app/ 아래에만 단다");
			}
			if (admin && !paths.stream().allMatch(GuardCheck::siteAdminPath)) {
				problems.add(name + ": @SiteAdmin 은 /api/admin/site/ 아래에만 단다");
			}
		});
		return problems;
	}

	/** 사이트 관리자 경로. 빗금까지 본다 — 코어의 /api/admin/site-type 은 아니다. */
	private static boolean siteAdminPath(String p) {
		return p.startsWith("/api/admin/site/");
	}

	/**
	 * @SiteAdmin 의 키는 등록된 사이트 키(SiteExtension.permissions)여야 한다(사이트 확장 스펙 2.4). 등록되지 않은 키는 권한 표에도 역할 편집기에도 없어
	 * superuser 밖에는 아무도 열 수 없다 — 오타를 기동에서 잡는다.
	 */
	static List<String> checkSiteKeys(Map<RequestMappingInfo, HandlerMethod> mappings, Set<String> siteKeys) {
		List<String> problems = new ArrayList<>();
		mappings.values().forEach(h -> {
			SiteAdmin a = AnnotatedElementUtils.findMergedAnnotation(h.getMethod(), SiteAdmin.class);
			if (a == null) {
				a = AnnotatedElementUtils.findMergedAnnotation(h.getBeanType(), SiteAdmin.class);
			}
			if (a != null && !siteKeys.contains(a.value())) {
				problems.add(h.getBeanType().getName() + "#" + h.getMethod().getName() + ": @SiteAdmin 의 키 " + a.value()
						+ " 는 등록된 사이트 권한이 아니다(SiteExtension.permissions 에 적는다)");
			}
		});
		return problems;
	}

	/** @AppApi(PERSON) 처리기는 문자 로그인(SiteExtension.phone)이 있어야 한다(사이트 확장 스펙 2.4) — 없으면 토큰을 받을 길이 없어 늘 401 인 라우트다. */
	static List<String> checkPerson(Map<RequestMappingInfo, HandlerMethod> mappings, boolean phone) {
		List<String> problems = new ArrayList<>();
		mappings.values().forEach(h -> {
			AppApi a = AnnotatedElementUtils.findMergedAnnotation(h.getMethod(), AppApi.class);
			if (a == null) {
				a = AnnotatedElementUtils.findMergedAnnotation(h.getBeanType(), AppApi.class);
			}
			if (!phone && a != null && a.value() == Auth.PERSON) {
				problems.add(h.getBeanType().getName() + "#" + h.getMethod().getName()
						+ ": @AppApi(PERSON) 처리기에는 문자 로그인(SiteExtension.phone)이 있어야 한다");
			}
		});
		return problems;
	}

	private static boolean siteextPath(String p) {
		return p.startsWith("/api/app/auth/")
				|| Stream.of("/api/admin/app-api", "/api/admin/sms").anyMatch(x -> p.equals(x) || p.startsWith(x + "/"));
	}

	/**
	 * 사이트 jar 의 classpath 자원(사이트 확장 스펙 2.3). 같은 이름의 자원은 먼저 잡힌 한 벌만 읽혀, 사이트가 application.properties 나 db/migration 을
	 * 가지면 코어의 보안 설정이 사라지거나 코어 Flyway 가 사이트 SQL 을 돌린다. Boot 정적 자원 폴더 넷은 /** 로 표시 점검 없이 공개된다(코어는 쓰지 않는다).
	 * 이것들이 코어(core — Launcher 의 코드 출처) 밖에서 나오면 문제다. 사이트 모듈이 있을 때만 Launcher 가 컨텍스트를 띄우기 전에 부른다 — 코어 Flyway
	 * 보다 먼저여야 한다.
	 * ponytail: 폴더는 jar 의 디렉터리 항목으로만 찾는다 — 항목 없이 파일만 든 jar 는 못 본다. 그런 사이트 jar 가 나오면 jar 를 직접 훑는다.
	 */
	public static List<String> classpathProblems(ClassLoader loader, URL core) {
		List<String> problems = new ArrayList<>();
		for (String name : List.of("application.properties", "db/migration", "static", "public", "resources", "META-INF/resources")) {
			String hint = switch (name) {
				case "application.properties" -> "사이트 설정은 바깥 config/application.properties 에 둔다";
				case "db/migration" -> "사이트 SQL 은 db/site 에 둔다";
				default -> "Boot 가 이 폴더를 표시 점검 없이 공개한다 — 사이트 화면은 프런트(@site)에 둔다";
			};
			try {
				Collections.list(loader.getResources(name)).stream().filter(u -> !u.toString().startsWith(core.toString()))
					.forEach(u -> problems.add(name + " 이 코어 밖에도 있다: " + u + " — " + hint));
			}
			catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
		return problems;
	}

	/**
	 * 사이트가 있을 때 @RequestMapping 밖의 URL 처리기(사이트 확장 스펙 2.4). RouterFunction 빈과 이름이 / 로 시작하는 빈(BeanNameUrlHandlerMapping)은
	 * 표시 점검을 거치지 않고 공개된다. 코어도 Boot 도 이 둘을 만들지 않는다.
	 * ponytail: SimpleUrlHandlerMapping 빈·addResourceHandlers·addViewControllers·Servlet/Filter 등록은 보지 않는다 — 사이트가 그 길을 쓰게 되면 더한다.
	 */
	static List<String> checkUrlHandlers(ListableBeanFactory beans) {
		List<String> problems = new ArrayList<>();
		beans.getBeansOfType(RouterFunction.class).keySet()
			.forEach(n -> problems.add("RouterFunction 빈 " + n + " — 사이트 경로는 @AppApi 를 단 @RequestMapping 처리기로만 연다"));
		beans.getBeansOfType(BeanNameUrlHandlerMapping.class).values().forEach(m -> m.getHandlerMap().keySet()
			.forEach(p -> problems.add("URL 이름 빈 " + p + " — 사이트 경로는 @AppApi 를 단 @RequestMapping 처리기로만 연다")));
		return problems;
	}

	/** PG 웹훅 수신(3-E PE-26)도 커머스 경로다 — 그 접두 하나만 더한다(/api/webhooks 전체를 열지 않는다). */
	private static boolean commercePath(String p) {
		return Stream.of("/api/shop", "/api/admin/shop", "/api/webhooks/payment").anyMatch(x -> p.equals(x) || p.startsWith(x + "/"));
	}

	static Set<Permission> used(Collection<HandlerMethod> handlers) {
		Set<Permission> used = EnumSet.noneOf(Permission.class);
		for (HandlerMethod h : handlers) {
			RequiresPermission r = requires(h);
			if (r != null) {
				used.add(r.value());
			}
			AdminPermission a = AnnotatedElementUtils.findMergedAnnotation(h.getMethod(), AdminPermission.class);
			if (a == null) {
				a = AnnotatedElementUtils.findMergedAnnotation(h.getBeanType(), AdminPermission.class);
			}
			if (a != null) {
				used.add(a.value());
			}
			BoardScope scope = AnnotatedElementUtils.findMergedAnnotation(h.getMethod(), BoardScope.class);
			if (scope != null) {
				used.addAll(Arrays.asList(scope.value()));
			}
			if (AnnotatedElementUtils.hasAnnotation(h.getMethod(), ThemeScreenScope.class)) {
				used.add(Permission.THEME_EDIT_CONTENT);
			}
		}
		return used;
	}

	/** 메서드 먼저, 없으면 클래스. */
	private static RequiresPermission requires(HandlerMethod h) {
		RequiresPermission r = AnnotatedElementUtils.findMergedAnnotation(h.getMethod(), RequiresPermission.class);
		return r != null ? r : AnnotatedElementUtils.findMergedAnnotation(h.getBeanType(), RequiresPermission.class);
	}

	/**
	 * DB 의 권한 키 집합이 코드의 권한 목록과 같아야 한다(D15 P1: 코드가 정하고 마이그레이션이 심는다). 코드 = enum ∪ 등록된 사이트 키(사이트 확장 스펙 2.4).
	 * DB 의 site.* 는 등록되지 않았어도 문제가 아니다 — 사이트 jar 에서 코어 jar 로 돌아가도 뜨게. 효력은 없다(ActorQuery 가 건너뛴다).
	 */
	static List<String> checkDb(DataSource ds, Set<String> siteKeys) {
		Set<String> db = new HashSet<>();
		try (Connection c = ds.getConnection(); ResultSet r = c.createStatement().executeQuery("SELECT key FROM permissions")) {
			while (r.next()) {
				db.add(r.getString(1));
			}
		}
		catch (SQLException e) {
			return List.of("permissions 표를 읽지 못했다: " + e.getMessage());
		}
		Set<String> code = Stream.concat(Arrays.stream(Permission.values()).map(Permission::key), siteKeys.stream())
			.collect(Collectors.toSet());
		List<String> problems = new ArrayList<>();
		db.stream().filter(k -> !code.contains(k) && !SitePermission.KEY.matcher(k).matches()).sorted()
			.forEach(k -> problems.add("DB 에만 있는 권한: " + k + "(코드의 Permission 에 없다)"));
		code.stream().filter(k -> !db.contains(k)).sorted()
			.forEach(k -> problems.add("코드에만 있는 권한: " + k + "(마이그레이션이 심지 않았다)"));
		return problems;
	}
}
