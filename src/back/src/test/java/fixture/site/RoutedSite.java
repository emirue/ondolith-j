package fixture.site;

import dev.ondolithj.auth.GuardCheck;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.HttpRequestHandler;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

/** @RequestMapping 을 거치지 않는 두 길 — RouterFunction 빈과 이름이 / 로 시작하는 빈(GuardCheckTest 의 설치 컨텍스트). */
@Configuration
public class RoutedSite {

	@Bean
	GuardCheck.SitePackage sitePackage() {
		return new GuardCheck.SitePackage("fixture.site");
	}

	@Bean
	RouterFunction<ServerResponse> routedOpen() {
		return RouterFunctions.route().GET("/routed-open", r -> ServerResponse.ok().build()).build();
	}

	@Bean("/named-open")
	HttpRequestHandler namedOpen() {
		return (req, res) -> res.getWriter().write("open");
	}
}
