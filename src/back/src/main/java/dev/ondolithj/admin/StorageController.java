package dev.ondolithj.admin;

import static dev.ondolithj.shared.FileStorage.ACCESS_KEY;
import static dev.ondolithj.shared.FileStorage.BACKEND;
import static dev.ondolithj.shared.FileStorage.BUCKET;
import static dev.ondolithj.shared.FileStorage.ENDPOINT;
import static dev.ondolithj.shared.FileStorage.PATH_STYLE;
import static dev.ondolithj.shared.FileStorage.REGION;
import static dev.ondolithj.shared.FileStorage.SECRET_KEY;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.FileStorage;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.S3Storage;
import dev.ondolithj.shared.Seal;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * A-210 파일 저장소 설정(6-F2). 조회는 settings.update, 저장·연결 확인은 superuser + 재인증이다(원문 차례: superuser → 재인증, 거절은 기록하지
 * 않는다). 칸 검사는 본문에서 한다 — @Valid 면 superuser·재인증 앞에 422 가 난다. 연결 확인은 폼의 값으로(빈 시크릿 칸은 저장된 값) 시험 객체를 쓰고
 * 읽고 지운다. S3 로 저장하면 그 확인을 지나야 저장한다. 실패 응답은 서비스의 오류 코드뿐이다 — 서버 문장·주소를 싣지 않는다.
 */
@RestController
class StorageController {

	private static final String PROBLEM = "application/problem+json";

	static final String SUPERUSER_ONLY = "파일 저장소 설정은 최고 관리자만 바꿀 수 있습니다";

	static final String UNREACHABLE = "저장소에 닿지 못했습니다. 엔드포인트 주소와 네트워크를 확인하세요. 저장하지 않았습니다.";

	static final String NOT_S3 = "먼저 S3 로 저장하세요 — 옮길 곳이 없습니다.";

	static final String MIGRATING = "다른 옮기기가 진행 중입니다. 끝난 뒤 다시 누르세요.";

	static final String ABORTED = "업로드 폴더나 저장소 설정을 읽지 못해 옮기지 못했습니다. 서버 로그를 확인하세요.";

	private static final Logger log = LoggerFactory.getLogger(StorageController.class);

	private static final Pattern REGION_FORMAT = Pattern.compile("[a-z0-9-]{1,40}");

	private static final Pattern BUCKET_FORMAT = Pattern.compile("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]");

	private static final Pattern SPACE = Pattern.compile("\\s");

	private static final String UPSERT = """
			INSERT INTO settings (key, value) VALUES (?, ?)
			ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
			""";

	/** 시크릿은 싣지 않는다 — 행이 있는지와 열리는지만. */
	record StorageView(@Schema(allowableValues = { "local", "s3" }) String backend, String endpoint, String region, String bucket,
			String accessKey, boolean secretKeySet, boolean secretKeyUnreadable, boolean pathStyle, boolean canManage) {
	}

	/** 빈 secret_key 는 저장된 값을 쓴다. */
	record StorageInput(@Schema(allowableValues = { "local", "s3" }) String backend, String endpoint, String region,
			String bucket, String accessKey, String secretKey, Boolean pathStyle) {

		/** 시크릿이 로그(DEBUG 의 요청 본문 등)에 새지 않게 가린다. */
		@Override
		public String toString() {
			return "StorageInput[backend=" + backend + ", endpoint=" + endpoint + ", region=" + region + ", bucket=" + bucket
					+ ", pathStyle=" + pathStyle + "]";
		}
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final Seal seal;

	private final FileStorage files;

	StorageController(JdbcClient jdbc, TransactionTemplate tx, OperationLog operationLog, Reauth reauth, Seal seal,
			FileStorage files) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.operationLog = operationLog;
		this.reauth = reauth;
		this.seal = seal;
		this.files = files;
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@GetMapping("/api/admin/storage")
	@ApiResponse(responseCode = "200", description = "저장된 값. 행이 없으면 로컬. 시크릿은 secret_key_set·secret_key_unreadable 뿐. can_manage 는 저장·연결 확인을 할 수 있는가(superuser)")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	StorageView view(@AuthenticationPrincipal Actor actor) {
		Map<String, String> v = files.read();
		String sealed = v.get(SECRET_KEY);
		return new StorageView("s3".equals(v.get(BACKEND)) ? "s3" : "local", v.getOrDefault(ENDPOINT, ""),
				v.getOrDefault(REGION, ""), v.getOrDefault(BUCKET, ""), v.getOrDefault(ACCESS_KEY, ""), sealed != null,
				sealed != null && seal.open(SECRET_KEY, sealed).isEmpty(), v.containsKey(PATH_STYLE), actor.superuser());
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/storage")
	@ApiResponse(responseCode = "204", description = "저장됨. S3 면 연결 확인을 지난 뒤다. 작업 로그에 저장 위치·버킷·엔드포인트(키 값 없음)", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·superuser 아님·재인증 필요·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류(errors.backend·endpoint·region·bucket·access_key·secret_key) 또는 연결 확인 거부(code 에 서비스의 오류 코드). 저장하지 않음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "502", description = "연결 확인이 저장소에 닿지 못함(메타데이터 대역 포함). 저장하지 않음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> save(@RequestBody StorageInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		return handle(in, actor, request, false);
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/storage/verify")
	@ApiResponse(responseCode = "204", description = "폼의 값으로 시험 객체를 쓰고 읽고 지웠다. 저장하지 않는다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·superuser 아님·재인증 필요·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류(errors.*) 또는 연결 확인 거부(code)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "502", description = "저장소에 닿지 못함(메타데이터 대역 포함)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> verify(@RequestBody StorageInput in, @AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		return handle(in, actor, request, true);
	}

	/** 옮기기 성공(200). left 는 시한에 걸려 다음 번으로 남은 수다. */
	record MigrateResult(int moved, int left) {
	}

	@AdminPermission(Permission.SETTINGS_UPDATE)
	@PostMapping("/api/admin/storage/migrate")
	@ApiResponse(responseCode = "200", description = "업로드 폴더의 파일을 버킷으로 옮겼다(시한 40초). left 가 있으면 다시 누른다. 작업 로그에 옮김·실패·남음 수")
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "settings.update 권한 없음·superuser 아님·재인증 필요·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "409", description = "다른 옮기기가 진행 중", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "저장 위치가 S3 가 아님", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "관리자 경로 요청이 너무 많음. Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "500", description = "읽지 못한 업로드 폴더가 있음(옮긴 수·폴더 수), 또는 업로드 폴더·버킷 설정을 읽지 못해 중단됨", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "502", description = "일부 파일을 버킷에 올리지 못함(옮긴 수·실패 수). 그 파일은 로컬에 남는다", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	MigrateResult migrate(@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		if (!actor.superuser()) {
			throw new Refused(HttpStatus.FORBIDDEN, SUPERUSER_ONLY);
		}
		reauth.require(request);
		if (!"s3".equals(files.read().get(BACKEND))) {
			throw new Refused(HttpStatus.UNPROCESSABLE_CONTENT, NOT_S3);
		}
		String ip = ClientIp.of(request);
		Optional<FileStorage.Migrated> ran;
		try {
			ran = files.migrate();
		}
		// 런타임 예외도(깨진 설정 행 등) 「중단됨」 — 작업 로그 없이 일반 500 으로 끝내지 않는다
		catch (IOException | RuntimeException e) {
			log.warn("파일 저장소 옮기기 중단", e);
			operationLog.record(actor, Action.SETTINGS_UPDATE, "storage", "파일 저장소 옮기기: 0개 옮김, 0개 실패, 0개 남음 — 중단됨", ip);
			throw new Refused(HttpStatus.INTERNAL_SERVER_ERROR, ABORTED);
		}
		FileStorage.Migrated m = ran.orElseThrow(() -> new Refused(HttpStatus.CONFLICT, MIGRATING));
		String summary = "파일 저장소 옮기기: " + m.moved() + "개 옮김, " + m.failed() + "개 실패, " + m.left() + "개 남음";
		if (m.unreadable() > 0) {
			summary += ", 읽지 못한 폴더 " + m.unreadable() + "곳 — 끝나지 않았다";
		}
		operationLog.record(actor, Action.SETTINGS_UPDATE, "storage", summary, ip);
		// 「0개 실패」로 끝내면 운영자는 다 옮긴 줄 알고 업로드 폴더를 정리한다
		if (m.unreadable() > 0) {
			throw new Refused(HttpStatus.INTERNAL_SERVER_ERROR, m.moved() + "개를 옮겼지만 업로드 폴더 중 " + m.unreadable()
					+ "곳을 읽지 못해 그 안의 파일은 옮기지 않았습니다. 서버 로그에서 폴더를 확인해 권한을 고친 뒤 다시 누르세요.");
		}
		if (m.failed() > 0) {
			throw new Refused(HttpStatus.BAD_GATEWAY, m.moved() + "개를 옮겼고 " + m.failed()
					+ "개는 옮기지 못했습니다 — 옮기지 못한 파일은 로컬에 남아 그대로 보입니다. 잠시 후 다시 누르세요.");
		}
		return new MigrateResult(m.moved(), m.left());
	}

	private ResponseEntity<?> handle(StorageInput in, Actor actor, HttpServletRequest request, boolean verifyOnly) {
		if (!actor.superuser()) {
			throw new Refused(HttpStatus.FORBIDDEN, SUPERUSER_ONLY);
		}
		reauth.require(request);
		Map<String, String> form = form(in);
		Map<String, String> saved = files.read();
		String secret = form.get(SECRET_KEY);
		if (secret.isEmpty()) {
			// 열리지 않는 저장 시크릿은 없는 것으로 읽는다 — 다시 입력해 저장하는 길이 막히지 않게
			secret = Optional.ofNullable(saved.get(SECRET_KEY)).flatMap(s -> seal.open(SECRET_KEY, s)).orElse("");
		}
		boolean s3 = form.get(BACKEND).equals("s3");
		String ip = ClientIp.of(request);
		if (verifyOnly || s3) {
			Map<String, String> missing = new LinkedHashMap<>();
			for (String[] f : new String[][] { { REGION, "region", "리전" }, { BUCKET, "bucket", "버킷" },
					{ ACCESS_KEY, "access_key", "액세스 키" } }) {
				if (form.get(f[0]).isEmpty()) {
					missing.put(f[1], f[2] + "을(를) 입력하세요 — S3 에 필요합니다");
				}
			}
			if (secret.isEmpty()) {
				missing.put("secret_key", "시크릿 키를 입력하세요 — S3 에 필요합니다");
			}
			if (!missing.isEmpty()) {
				throw new FieldErrors(missing);
			}
			Optional<ResponseEntity<ProblemDetail>> failed = check(new S3Storage.Config(form.get(ENDPOINT), form.get(REGION),
					form.get(BUCKET), form.get(ACCESS_KEY), secret, !form.get(PATH_STYLE).isEmpty()), actor, ip);
			if (failed.isPresent()) {
				return failed.get();
			}
			if (verifyOnly) {
				return ResponseEntity.noContent().build();
			}
		}
		String sealed = form.get(SECRET_KEY).isEmpty() ? null : seal.seal(SECRET_KEY, form.get(SECRET_KEY));
		tx.executeWithoutResult(status -> {
			form.forEach((k, v) -> {
				if (!k.equals(SECRET_KEY)) {
					put(k, v);
				}
			});
			if (sealed != null) {
				put(SECRET_KEY, sealed);
			}
		});
		// 행선지가 바뀐 것은 이전·새 값으로 남긴다 — 버킷을 바꾸면 그 전 버킷의 파일이 보이지 않게 된다. 키는 남기지 않는다(원문 D15 7절)
		StringBuilder summary = new StringBuilder("파일 저장소 설정 변경: 저장 위치 ").append(name(saved.get(BACKEND))).append(" → ")
			.append(name(form.get(BACKEND)));
		for (String[] f : new String[][] { { BUCKET, "버킷" }, { ENDPOINT, "엔드포인트" } }) {
			String before = saved.getOrDefault(f[0], "");
			if (!before.equals(form.get(f[0]))) {
				summary.append(", ").append(f[1]).append(' ').append(orNone(before)).append(" → ").append(orNone(form.get(f[0])));
			}
		}
		operationLog.record(actor, Action.SETTINGS_UPDATE, "storage", summary.toString(), ip);
		return ResponseEntity.noContent().build();
	}

	/** 칸을 다듬고 형식을 본다(빈 값은 여기서 보지 않는다). 저장할 꼴: 로컬은 빈 backend, path_style 은 "1" 또는 빈 값. */
	private static Map<String, String> form(StorageInput in) {
		Map<String, String> v = new LinkedHashMap<>();
		String backend = strip(in.backend());
		v.put(BACKEND, backend.equals("s3") ? "s3" : "");
		v.put(ENDPOINT, strip(in.endpoint()));
		v.put(REGION, strip(in.region()));
		v.put(BUCKET, strip(in.bucket()));
		v.put(ACCESS_KEY, strip(in.accessKey()));
		v.put(SECRET_KEY, strip(in.secretKey()));
		v.put(PATH_STYLE, Boolean.TRUE.equals(in.pathStyle()) ? "1" : "");
		Map<String, String> errors = new LinkedHashMap<>();
		if (!backend.isEmpty() && !backend.equals("local") && !backend.equals("s3")) {
			errors.put("backend", "고를 수 있는 값이 아닙니다");
		}
		// 화면 차례대로 — 첫 오류 칸에 초점이 간다
		for (String[] f : new String[][] { { ENDPOINT, "endpoint" }, { REGION, "region" }, { BUCKET, "bucket" },
				{ ACCESS_KEY, "access_key" }, { SECRET_KEY, "secret_key" } }) {
			if (v.get(f[0]).length() > 200) {
				errors.put(f[1], "200자 이하");
			}
		}
		String endpoint = v.get(ENDPOINT);
		if (!endpoint.isEmpty() && !errors.containsKey("endpoint")) {
			Optional<String> origin = origin(endpoint);
			if (origin.isEmpty()) {
				errors.put("endpoint", "http(s)://호스트[:포트] 꼴이어야 합니다 — 경로·질의·사용자 정보 없이");
			}
			else {
				v.put(ENDPOINT, origin.get());
			}
		}
		if (!v.get(REGION).isEmpty() && !errors.containsKey("region") && !REGION_FORMAT.matcher(v.get(REGION)).matches()) {
			errors.put("region", "소문자·숫자·하이픈입니다 (예: ap-northeast-2, auto)");
		}
		if (!v.get(BUCKET).isEmpty() && !errors.containsKey("bucket") && !BUCKET_FORMAT.matcher(v.get(BUCKET)).matches()) {
			errors.put("bucket", "3~63자의 소문자·숫자·점·하이픈이고, 처음과 끝은 소문자나 숫자입니다");
		}
		if (!errors.containsKey("access_key") && SPACE.matcher(v.get(ACCESS_KEY)).find()) {
			errors.put("access_key", "공백이 있습니다");
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		return v;
	}

	/** scheme://호스트[:포트] 만(끝 / 하나는 뗀다). 경로·질의·조각·사용자 정보가 있거나 http(s) 가 아니면 빈 값. */
	private static Optional<String> origin(String endpoint) {
		try {
			URI u = new URI(endpoint);
			boolean ok = ("http".equals(u.getScheme()) || "https".equals(u.getScheme())) && u.getHost() != null
					&& u.getRawUserInfo() == null && (u.getRawPath() == null || u.getRawPath().isEmpty() || u.getRawPath().equals("/"))
					&& u.getRawQuery() == null && u.getRawFragment() == null;
			return ok ? Optional.of(u.getScheme() + "://" + u.getRawAuthority()) : Optional.empty();
		}
		catch (URISyntaxException e) {
			return Optional.empty();
		}
	}

	/** 연결 확인. 통과면 빈 값, 아니면 보낼 문제 응답. 결과는 작업 로그에 남긴다(코드만). */
	private Optional<ResponseEntity<ProblemDetail>> check(S3Storage.Config c, Actor actor, String ip) {
		Optional<String> code;
		try (S3Storage s = new S3Storage(c)) {
			code = s.check();
		}
		catch (IOException e) {
			operationLog.record(actor, Action.SETTINGS_UPDATE, "storage", "파일 저장소 연결 확인: 닿지 못함", ip);
			return Optional.of(ResponseEntity.status(HttpStatus.BAD_GATEWAY)
				.body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, UNREACHABLE)));
		}
		if (code.isEmpty()) {
			operationLog.record(actor, Action.SETTINGS_UPDATE, "storage", "파일 저장소 연결 확인: 성공", ip);
			return Optional.empty();
		}
		operationLog.record(actor, Action.SETTINGS_UPDATE, "storage", "파일 저장소 연결 확인: 거부 " + code.get(), ip);
		ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT,
				"저장소가 거부했습니다 (" + code.get() + "). " + hint(code.get()) + " 저장하지 않았습니다.");
		p.setProperty("code", code.get());
		return Optional.of(ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(p));
	}

	/** 거부 코드마다 운영자가 볼 곳(원문 storageRefusalHint). */
	private static String hint(String code) {
		return switch (code) {
			case "NoSuchBucket" -> "버킷이 없습니다 — 이름과 리전을 확인하세요.";
			case "InvalidAccessKeyId" -> "액세스 키를 저장소가 모릅니다.";
			case "SignatureDoesNotMatch" -> "시크릿 키가 액세스 키와 맞지 않습니다.";
			case "AccessDenied" -> "이 키에 버킷의 읽기·쓰기·지우기 권한이 없습니다.";
			case "PermanentRedirect", "AuthorizationHeaderMalformed" -> "리전이 버킷의 리전과 다릅니다.";
			case S3Storage.LIST_BUCKET -> "없는 파일을 물으면 「없다」 대신 거부로 답합니다 — 키에 버킷의 목록 권한(s3:ListBucket)을 더하세요. "
					+ "이 권한이 없으면 지워진 파일이 「없음」(404) 대신 오류(500)로 보입니다.";
			default -> "엔드포인트·리전·버킷·키를 확인하세요.";
		};
	}

	/** 빈 값은 행을 지운다. */
	private void put(String key, String value) {
		if (value.isEmpty()) {
			jdbc.sql("DELETE FROM settings WHERE key = ?").param(key).update();
		}
		else {
			jdbc.sql(UPSERT).params(key, value).update();
		}
	}

	private static String name(String backend) {
		return "s3".equals(backend) ? "S3" : "로컬";
	}

	private static String orNone(String v) {
		return v.isEmpty() ? "(없음)" : v;
	}

	private static String strip(String v) {
		return v == null ? "" : v.strip();
	}
}
