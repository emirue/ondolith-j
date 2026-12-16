package dev.ondolithj.admin;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-604 백업(6-D, FR-713). 모두 settings.update + superuser 다(원문 A-604 — 덤프에 모든 회원의 비밀번호 해시와 봉인된 자격증명이 있다).
 * 만들기(POST 202)는 재인증 대상이고 실행기(Backups)에 맡긴다 — 요청 안에서 만들지 않는다(개요 R1). 목록은 데이터를 내보내지 않아 재인증을 묻지 않는다.
 * 내려받기는 둘로 나눈다: 허락(POST)이 재인증·CSRF 를 보고 작업 로그를 남긴 뒤 세션에 그 id 를 찍고, 파일(GET)은 superuser·재인증 창·그 표만 보고
 * 기록하지 않는다(읽기 전용 — CloudFront 가 GET 을 다시 보내도 기록·파일이 늘지 않는다). 브라우저는 허락 204 뒤 주소로 옮겨 받는다(묶음을 메모리에 올리지 않는다).
 * 차례는 superuser → 재인증 → id. 거절은 작업 로그를 남기지 않는다(원문 A-604 오류 표).
 * 자동 백업 설정(6-E, FR-715)도 superuser + 재인증이다 — 지시대로다. 원문 FR-726·A-604 는 「데이터를 내보내지 않아」 재인증을 묻지 않는다(decisions.md 6-E 사용자 확인).
 */
@RestController
class BackupController {

	private static final String PROBLEM = "application/problem+json";

	static final String SUPERUSER_ONLY = "백업은 「관리자」 역할만 할 수 있습니다.";

	static final String BUSY = "다른 백업을 만드는 중입니다. 끝난 뒤 다시 시도하세요.";

	static final String GONE = "그 백업 파일이 없습니다.";

	static final String NOT_ALLOWED = "백업 화면의 내려받기 단추로 받으세요.";

	/**
	 * 세션에 찍는 내려받기 허락(마지막 하나): id·사용자·그때의 재인증 시각. GET 은 셋이 모두 같을 때만 받는다 — 창이 닫힌 뒤 다른 일로 다시 재인증하거나
	 * 같은 쿠키 통에서 다른 사람이 로그인하면(세션 속성은 로그인 뒤에도 남는다) 새 허락이 있어야 한다(6-D 독립 검토 I-1). 창 안의 재전송·이어 받기는 된다.
	 */
	static final String TICKET = "ondolithj.backup_download";

	/**
	 * state 는 idle·running·done·failed(앱이 뜬 뒤 마지막 만들기 — 수동·자동). error 는 failed 일 때 원인 요약(서버 경로·pg_dump 출력은 서버 로그에만).
	 * files 는 다 만든 묶음, 새것부터(auto 는 자동 묶음 — 보관 개수는 이것에만 건다). auto 는 자동 백업 설정과 마지막·다음 시각(서버 시계, zone).
	 */
	record BackupsView(String state, String error, List<Backups.BackupFile> files, AutoBackup.AutoView auto) {
	}

	/** 자동 백업 설정(원문 A-604 action=settings). enabled 가 없으면 끈다(원문 「체크하지 않으면 끈다」). hour·keep 은 필수. */
	record AutoRequest(Boolean enabled, Integer hour, Integer keep) {
	}

	static final String BAD_HOUR = "0~23시 중 하나를 고르세요";

	static final String BAD_KEEP = "1~30개 사이로 정하세요";

	record BackupCreated(String id) {
	}

	private final Backups backups;

	private final Reauth reauth;

	private final OperationLog operationLog;

	private final AutoBackup auto;

	BackupController(Backups backups, Reauth reauth, OperationLog operationLog, AutoBackup auto) {
		this.backups = backups;
		this.reauth = reauth;
		this.operationLog = operationLog;
		this.auto = auto;
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@GetMapping("/api/admin/backups")
	@ApiResponse(responseCode = "200", description = "만들기 상태와 다 만든 묶음 목록. 재인증을 묻지 않는다")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·superuser 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	BackupsView backupList(@AuthenticationPrincipal Actor actor) {
		superuser(actor);
		Backups.Status s = backups.status();
		return new BackupsView(s.state(), s.error(), backups.list(), auto.view());
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/backups/auto")
	@ApiResponse(responseCode = "204", description = "저장됨(값이 같아도). 바뀌었으면 작업 로그 backup.settings 한 줄(켜짐/꺼짐·시·보관 개수)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 맞지 않음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·superuser 아님·재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.hour(0~23 밖·없음)·errors.keep(1~30 밖·없음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> autoSave(@RequestBody AutoRequest req, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		superuser(actor);
		reauth.require(request);
		Map<String, String> errors = new LinkedHashMap<>();
		if (req.hour() == null || req.hour() < 0 || req.hour() > 23) {
			errors.put("hour", BAD_HOUR);
		}
		if (req.keep() == null || req.keep() < 1 || req.keep() > 30) {
			errors.put("keep", BAD_KEEP);
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		boolean on = Boolean.TRUE.equals(req.enabled());
		// 끈 사람도 남는다 — 복구할 것이 없게 된 원인이다(원문 D15 7절)
		if (auto.save(on, req.hour(), req.keep())) {
			operationLog.record(actor, Action.BACKUP_SETTINGS, null,
					(on ? "켜짐" : "꺼짐") + " · 매일 " + req.hour() + "시 · " + req.keep() + "개 보관", ClientIp.of(request));
		}
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/backups")
	@ApiResponse(responseCode = "202", description = "만들기를 맡김. 끝났는지는 목록의 state 로 본다. 작업 로그 backup.create")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·superuser 아님·재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "다른 백업을 만드는 중", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<BackupCreated> backupCreate(@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		superuser(actor);
		reauth.require(request);
		String id = backups.start().orElseThrow(() -> new Refused(HttpStatus.CONFLICT, BUSY));
		operationLog.record(actor, Action.BACKUP_CREATE, id, "", ClientIp.of(request));
		return ResponseEntity.accepted().body(new BackupCreated(id));
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/backups/{id}/download")
	@ApiResponse(responseCode = "204", description = "내려받기 허락. 세션에 이 id·사용자·지금 재인증 시각을 찍는다 — 같은 재인증 창 안에서 이어서 GET /api/admin/backups/{id} 로 받는다. 작업 로그 backup.download", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·superuser 아님·재인증 필요(type urn:ondolithj:problem:reauth-required)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "꼴이 아닌 id·없는 묶음(모두 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> backupAllow(@PathVariable String id, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		superuser(actor);
		reauth.require(request);
		file(id);
		operationLog.record(actor, Action.BACKUP_DOWNLOAD, id, "", ClientIp.of(request));
		HttpSession session = request.getSession(false);
		session.setAttribute(TICKET, ticket(id, actor, session));
		return ResponseEntity.noContent().build();
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@GetMapping("/api/admin/backups/{id}")
	@ApiResponse(responseCode = "200", description = "묶음 zip(db.dump + uploads/). Content-Disposition: attachment, nosniff·no-store. 기록하지 않는다(허락이 남겼다)", content = @Content(mediaType = "application/zip", schema = @Schema(type = "string", format = "binary")))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·superuser 아님·재인증 필요(type urn:ondolithj:problem:reauth-required)·이 id 의 내려받기 허락 없음(다른 사용자·그 뒤 다시 재인증함 포함)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "꼴이 아닌 id·없는 묶음(모두 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Resource> backupFile(@PathVariable String id, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		superuser(actor);
		reauth.require(request);
		Path file = file(id);
		HttpSession session = request.getSession(false);
		if (session == null || !ticket(id, actor, session).equals(session.getAttribute(TICKET))) {
			throw new Refused(HttpStatus.FORBIDDEN, NOT_ALLOWED);
		}
		// nosniff·no-store 는 보안 체인 기본이다. 이름은 id 꼴을 지난 글자뿐이다
		return ResponseEntity.ok()
			.contentType(MediaType.parseMediaType("application/zip"))
			.header(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(file.getFileName().toString()).build().toString())
			.body(new FileSystemResource(file));
	}

	private static String ticket(String id, Actor actor, HttpSession session) {
		return id + " " + actor.id() + " " + session.getAttribute(Reauth.AT);
	}

	private static void superuser(Actor actor) {
		if (!actor.superuser()) {
			throw new Refused(HttpStatus.FORBIDDEN, SUPERUSER_ONLY);
		}
	}

	private Path file(String id) {
		return backups.file(id).orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, GONE));
	}
}
