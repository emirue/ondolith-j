package dev.ondolithj.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.GuardCheck;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.ops.ShellSource;
import dev.ondolithj.shared.CoreVersion;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfoService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-602 시스템 정보(1-B1 스펙 5절). 칸은 이것뿐이다 — Flyway 정보 객체를 그대로 내지 않는다(installed_by 는 DB 계정 이름).
 * DSN·호스트·포트·DB 계정은 어디에도 없다. DB 연결은 server_version 으로 보인다.
 */
@RestController
class SystemController {

	private static final String PROBLEM = "application/problem+json";

	record MigrationRow(String version, String description, Instant installedOn, boolean success) {
	}

	record Database(String serverVersion) {
	}

	/** 가져온 공개 HTML 껍데기(4-D 스펙 PD-13): 껍데기 안 ondolith-version 값(없거나 틀리면 null)과 가져온 시각. */
	record FrontShell(String version, Instant fetchedAt) {
	}

	/** 사이트 확장 실행 파일의 사이트(사이트 확장 스펙 PR2). name 은 사이트 jar 의 artifactId(없으면 사이트 모듈 패키지), version 은 그 판(없으면 dev). */
	record SiteInfo(String name, String version) {
	}

	/** shell 은 껍데기를 한 번도 못 가져왔으면 null 이다. site 는 사이트 모듈이 없으면 칸째 없다 — 코어만이면 응답이 PR2 전과 같다(스펙 2.8). */
	record SystemInfo(String version, FrontShell shell, List<MigrationRow> migrations, int pendingCount, Database database,
			@JsonInclude(JsonInclude.Include.NON_NULL) SiteInfo site) {
	}

	private final Flyway flyway;

	private final JdbcClient jdbc;

	private final String version;

	private final ShellSource shells;

	private final SiteInfo site;

	SystemController(Flyway flyway, JdbcClient jdbc, ShellSource shells, ObjectProvider<GuardCheck.SitePackage> sitePackage) {
		this.flyway = flyway;
		this.jdbc = jdbc;
		this.shells = shells;
		CoreVersion v = CoreVersion.current();
		this.version = v.core();
		GuardCheck.SitePackage pkg = sitePackage.getIfAvailable();
		this.site = pkg == null ? null
				: new SiteInfo(v.siteName() != null ? v.siteName() : pkg.name(), v.siteVersion() != null ? v.siteVersion() : "dev");
	}

	@AdminPermission(Permission.SETTINGS_VIEW)
	@GetMapping("/api/admin/system")
	@ApiResponse(responseCode = "200", description = "jar 버전·가져온 프런트 껍데기의 판(shell — 못 가져왔으면 null)·적용된 마이그레이션·대기 수·DB 서버 판·사이트(site — 사이트 확장 실행 파일에만 있다)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.view 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	SystemInfo info() {
		MigrationInfoService info = flyway.info();
		// 반복 마이그레이션(R__)은 버전이 없다 — 지금은 쓰지 않는다
		List<MigrationRow> rows = Arrays.stream(info.applied())
			.map(m -> new MigrationRow(m.getVersion().getVersion(), m.getDescription(), m.getInstalledOn().toInstant(),
					!m.getState().isFailed()))
			.toList();
		String server = jdbc.sql("SHOW server_version").query(String.class).single();
		FrontShell shell = shells.last().map(s -> new FrontShell(s.version(), s.fetchedAt())).orElse(null);
		return new SystemInfo(version, shell, rows, info.pending().length, new Database(server), site);
	}
}
