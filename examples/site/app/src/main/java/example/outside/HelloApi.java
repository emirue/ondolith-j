package example.outside;

import dev.ondolithj.site.AppApi;
import dev.ondolithj.site.AppCaller;
import dev.ondolithj.site.Auth;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 앱 API 하나. /api/app/ 아래에 @AppApi 를 달고, 사이트 표는 JdbcClient 로 읽는다. */
@RestController
class HelloApi {

	private final JdbcClient jdbc;

	HelloApi(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@AppApi(Auth.APP)
	@GetMapping("/api/app/v1/hello")
	public Map<String, Object> hello(@AuthenticationPrincipal AppCaller caller) {
		return Map.of("app", caller.app(), "greeting", jdbc.sql("SELECT text FROM site_hello ORDER BY id LIMIT 1").query(String.class).single());
	}
}
