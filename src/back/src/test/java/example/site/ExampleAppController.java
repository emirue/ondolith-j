package example.site;

import dev.ondolithj.site.AppApi;
import dev.ondolithj.site.AppCaller;
import dev.ondolithj.site.Auth;
import java.util.Map;
import java.util.concurrent.Callable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 시험용 앱 API(사이트 확장 스펙 4절 PR1). 사이트 표는 JdbcClient 로 읽는다(2.3). */
@RestController
public class ExampleAppController {

	private final JdbcClient jdbc;

	ExampleAppController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@AppApi(Auth.APP)
	@GetMapping("/api/app/v1/notes")
	public Map<String, Object> notes(@AuthenticationPrincipal AppCaller caller) {
		return Map.of("app", caller.app(), "notes", jdbc.sql("SELECT body FROM site_notes ORDER BY id").query(String.class).list());
	}

	/** 문자 로그인 토큰이 있어야 열린다(PR3). 대상은 PhoneLookup 이 돌려준 값이다. */
	@AppApi(Auth.PERSON)
	@GetMapping("/api/app/v1/me")
	public Map<String, Object> me(@AuthenticationPrincipal AppCaller caller) {
		return Map.of("app", caller.app(), "subject", caller.subject());
	}

	@AppApi(Auth.APP)
	@PostMapping("/api/app/v1/notes")
	public Map<String, Object> add(@RequestBody Map<String, String> in) {
		jdbc.sql("INSERT INTO site_notes (body) VALUES (?)").param(in.get("body")).update();
		return Map.of("ok", true);
	}

	/** 비동기 처리기 — 응답은 ASYNC 디스패치로 한 번 더 체인을 지난다. */
	@AppApi(Auth.APP)
	@GetMapping("/api/app/v1/later")
	public Callable<Map<String, Object>> later(@AuthenticationPrincipal AppCaller caller) {
		return () -> Map.of("app", caller.app());
	}

	@AppApi(Auth.APP)
	@GetMapping("/api/app/v1/boom")
	public Map<String, Object> boom() {
		throw new IllegalStateException("사이트 처리기 예외(시험)");
	}
}
