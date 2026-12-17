package example.outside;

import dev.ondolithj.site.SiteAdmin;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 사이트 관리자 API 하나. /api/admin/site/ 아래에 @SiteAdmin(등록한 키)을 단다. 쓰기는 SiteAdminTools 의 requireReauth·log 를 쓴다 — 코어 저장소의
 * src/back/src/test/java/example/site/ExampleAdminController.java 를 본다.
 */
@RestController
class HelloAdmin {

	private final JdbcClient jdbc;

	HelloAdmin(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@SiteAdmin("site.hello")
	@GetMapping("/api/admin/site/hello")
	public Map<String, String> hello() {
		return Map.of("greeting", jdbc.sql("SELECT text FROM site_hello ORDER BY id LIMIT 1").query(String.class).single());
	}
}
