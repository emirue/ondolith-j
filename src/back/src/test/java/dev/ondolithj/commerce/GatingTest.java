package dev.ondolithj.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.AuthFixture;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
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
 * 커머스 게이팅(3-A1 스펙 2.2): cms 컨텍스트에 커머스가 「존재하지 않음」을 구조·소스로 본다.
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
	}

	@Test
	void P3A1_3_commerce_소스에는_유형_검사가_없다() throws IOException {
		List<String> hits = javaFiles(Path.of("src/main/java/dev/ondolithj/commerce")).stream()
			.filter(p -> read(p).contains("site.type") || read(p).contains("SiteMode"))
			.map(Path::toString).toList();
		assertThat(hits).isEmpty();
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
