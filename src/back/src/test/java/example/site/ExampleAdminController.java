package example.site;

import dev.ondolithj.site.SiteAdmin;
import dev.ondolithj.site.SiteAdminTools;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 시험용 사이트 관리자 API(사이트 확장 스펙 4절 PR2). 쓰기는 재확인 뒤에 하고 작업 로그를 남긴다. 프런트 예제 화면 src/extension/example 이 부른다. */
@RestController
public class ExampleAdminController {

	record Note(long id, String body) {
	}

	private final JdbcClient jdbc;

	private final SiteAdminTools tools;

	ExampleAdminController(JdbcClient jdbc, SiteAdminTools tools) {
		this.jdbc = jdbc;
		this.tools = tools;
	}

	@SiteAdmin("site.notes_view")
	@GetMapping("/api/admin/site/notes")
	public Map<String, List<Note>> notes() {
		return Map.of("notes", jdbc.sql("SELECT id, body FROM site_notes ORDER BY id").query(Note.class).list());
	}

	@SiteAdmin("site.notes_edit")
	@PostMapping("/api/admin/site/notes")
	public ResponseEntity<Void> add(@RequestBody Map<String, String> in, HttpServletRequest request) {
		tools.requireReauth(request);
		String body = in.get("body");
		if (body == null || body.isBlank()) {
			// 오류는 Spring 예외로 던진다 — 코어가 Problem Details 로 바꾼다(스펙 2.3)
			throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "메모를 넣으세요");
		}
		long id = jdbc.sql("INSERT INTO site_notes (body) VALUES (?) RETURNING id").param(body).query(Long.class).single();
		tools.log(request, "site.note_add", Long.toString(id), "");
		return ResponseEntity.noContent().build();
	}
}
