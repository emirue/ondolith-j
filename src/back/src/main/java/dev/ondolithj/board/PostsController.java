package dev.ondolithj.board;

import com.fasterxml.jackson.annotation.JsonProperty;
import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.BoardAccess;
import dev.ondolithj.auth.BoardScope;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RateLimitProperties;
import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.auth.SignedIn;
import dev.ondolithj.shared.ApiErrors;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.CustomFields;
import dev.ondolithj.shared.FieldErrors;
import dev.ondolithj.shared.Honeypot;
import dev.ondolithj.shared.PhotoStore;
import dev.ondolithj.shared.Refused;
import dev.ondolithj.shared.RichText;
import dev.ondolithj.shared.SiteName;
import dev.ondolithj.shared.Turnstile;
import dev.ondolithj.shared.Unverified;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 공개 글 목록·보기·작성·수정·삭제(Phase 2 스펙 3.3·3.4). 글을 찾는 질의는 모두 ACTOR + READABLE(슬러그의 읽을 수 있는 게시판 bd)로 시작하고
 * 글을 bd 와 잇는다 — 게시판 읽기·주소 묶음·공개 모드(postVisible)·소유가 같은 WHERE 다. 읽은 뒤 Java 에서 거르지 않는다(건수로 존재가 샌다).
 * 없음·못 읽음·다른 게시판의 슬러그는 같은 404 이고, 403 은 작성의 관문뿐이다. 자기 글의 쓰기는 작업 로그를 남기지 않는다(스펙 1.8) — 문장 하나씩이다.
 * ponytail: 정의를 읽은 뒤 쓰기 전에 정의가 바뀌는 경쟁과 같은 글을 두 탭에서 고치는 경쟁은 받아들인다 — 제목·본문과 같은 「나중에 쓴 쪽」이다(2-B M-6, 2-C
 * 계획 해석 9). 잦으면 정의를 쓰기 문장의 부질의로 합친다.
 */
@RestController
class PostsController {

	/** 408(본문 읽기 시한)을 넘긴 올리기가 시간당 한도에서 차지하는 몫. */
	static final int SLOW_WEIGHT = 10;

	static final String NOT_FOUND = "글을 찾을 수 없습니다";

	private static final String PROBLEM = "application/problem+json";

	// V14 는 FK 에 이름을 달지 않았다 — 기본 이름(3-J 스펙 5절 3 실측)
	private static final String BOARD_FK = "posts_board_id_fkey";

	private static final String HEAD = BoardAccess.ACTOR + BoardAccess.READABLE;

	private static final String VISIBLE = " FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a WHERE "
			+ BoardAccess.postVisible("p");

	private static final String PER_PAGE = HEAD + " SELECT bd.per_page FROM bd";

	private static final String COUNT = HEAD + " SELECT count(*)" + VISIBLE;

	/**
	 * q 가 있을 때의 건수(스펙 7.3, 해석 4): 상한 + 1 에서 멈춘다. q 가 없는 문장(COUNT·Sort.sql)은 글자 그대로 둔다 — 「q 가 null 이면 참」으로
	 * 합치면 일반 계획이 GIN 을 버릴 수 있고 질의 수 시험의 like 셈이 바뀐다. 바인드는 binds(actor, slug, tsquery).
	 */
	static final String COUNT_Q = HEAD + " SELECT count(*) FROM (SELECT 1" + VISIBLE + " AND " + SearchTerms.MATCH + " LIMIT "
			+ (SearchTerms.CAP + 1) + ") k";

	/**
	 * 글 p 의 커스텀 필드 값 가운데 지금 정의된 키만(스펙 4.3·S-26) — and 는 필드 f 의 조건을 더한다. 값은 글과 같은 행의 부질의라 목록·건수·단건의
	 * 술어를 그대로 따른다(1.6, 해석 8). 키는 칸 값으로만 쓴다(바인드·SQL 글자에 넣지 않는다). jsonb ? 는 JDBC 자리표시자와 겹쳐 쓰지 않고,
	 * jsonb_object_agg 는 0행이면 NULL 이라 COALESCE 가 있어야 한다.
	 */
	private static String shown(String and) {
		return "COALESCE((SELECT jsonb_object_agg(f.key, p.custom_fields -> f.key) FROM board_fields f WHERE f.board_id = p.board_id"
				+ and + " AND p.custom_fields -> f.key IS NOT NULL), '{}')";
	}

	// 글쓴이 이름은 표시 이름이 비었거나 글쓴이가 지워졌으면 NULL 이다. 이메일은 읽지 않는다(BQ25)
	private static final String VIEW = HEAD + " SELECT p.id, p.title, p.body_html, NULLIF(u.display_name, '') AS author_name, "
			+ "p.created_at, p.updated_at, p.view_count, p.is_pinned, p.is_secret, COALESCE(p.author_id = a.uid, false) AS can_edit, "
			+ shown("") + " AS custom_fields, "
			// 첨부는 같은 문장의 부질의라 글의 술어를 따른다(2-E2 해석 13). jsonb_agg 는 0행이면 NULL 이라 COALESCE 가 있어야 한다
			+ "COALESCE((SELECT jsonb_agg(jsonb_build_object('id', t.id, 'name', t.original_name, 'size', t.byte_size) "
			+ "ORDER BY t.created_at, t.id) FROM attachments t WHERE t.post_id = p.id), '[]') AS attachments "
			+ "FROM posts p JOIN bd ON bd.id = p.board_id CROSS JOIN actor a LEFT JOIN users u ON u.id = p.author_id "
			+ "WHERE p.id = ? AND " + BoardAccess.postVisible("p");

	private static final Pattern DIGITS = Pattern.compile("[0-9]+");

	private static final String MEDIA_PREFIX = "/api/media/";

	/** 평문 body 의 상한(posts.body CHECK). Java 길이는 PostgreSQL 글자 수보다 작지 않아 CHECK 에 먼저 닿지 않는다. */
	static final int BODY_MAX = 50_000;

	// 작성: 슬러그 질의 하나가 게시판 읽기 ∧ 쓰기를 보고 id·allow_secret 을 돌려준다(스펙 3.4). 0행이면 없는 게시판과 같은 404
	private static final String WRITABLE = BoardAccess.ACTOR + " SELECT b.id, b.allow_secret FROM boards b CROSS JOIN actor a "
			+ "WHERE b.slug = ? AND " + BoardAccess.canOn(Permission.POST_READ, "b.id") + " AND "
			+ BoardAccess.canOn(Permission.POST_WRITE, "b.id");

	// 수정·삭제가 찾는 글: 주소의 게시판(bd)에서 읽을 수 있는 자기 발행 글(스펙 3.4, 1.7 소유는 SQL 술어). 세 문장이 이 꼬리 하나를 쓴다
	private static final String MINE = "p.board_id = bd.id AND p.id = ? AND p.author_id = a.uid AND " + BoardAccess.postVisible("p");

	// 비밀로 둘 수 있는가: 게시판이 받거나 이미 비밀인 글(해석 11 — 비밀글 허용을 끈 뒤 손대지 않은 저장이 422 이거나 비밀이 풀리지 않게)
	// 병합할 기존 값과 정의를 읽을 게시판 id 도 함께 돌려준다(2-C 계획 해석 9)
	private static final String FIND_MINE = HEAD + " SELECT bd.allow_secret OR p.is_secret AS secret_ok, bd.id AS board_id, "
			+ "p.custom_fields::text AS custom_fields FROM posts p, bd, actor a WHERE " + MINE;

	// 표지(스펙 6.5, 해석 12): 정화된 본문의 첫 사진 id 가 media 에 있을 때만 그 id, 아니면 NULL. 같은 문장의 부질의라 FK 23503 이 나지 않는다
	private static final String COVER = "(SELECT m.id FROM media m WHERE m.id = CAST(? AS uuid))";

	private static final String UPDATE = HEAD
			+ " UPDATE posts p SET title = ?, body = ?, body_html = ?, is_secret = COALESCE(CAST(? AS boolean), p.is_secret), "
			+ "custom_fields = CAST(? AS jsonb), cover_media_id = " + COVER + ", updated_at = now() FROM bd, actor a WHERE " + MINE;

	// 글 삭제는 글 행을 먼저 잠근다 — 그 글에 올리는 중인 첨부(⑪ 이 글 행을 기다리거나 쥠)도 뒤의 경로 모으기가 본다(2-E2 해석 10)
	private static final String LOCK_MINE = HEAD + " SELECT p.id FROM posts p, bd, actor a WHERE " + MINE + " FOR UPDATE OF p";

	/** 정렬 허용 목록. ORDER BY 조각은 이 상수에서만 온다 — 요청 문자열을 SQL 에 넣지 않는다. 고정 글이 맨 앞이다. */
	enum Sort {

		LATEST("p.created_at DESC, p.id DESC"), VIEWS("p.view_count DESC, p.id DESC"), TITLE("p.title, p.id");

		private final String key;

		// 지연 조인(스펙 3.4): 안쪽이 부분 인덱스만 읽어 id 를 고르고, 바깥이 posts·users 를 잇는다. 바인드는 binds(actor, slug, limit, offset).
		// 댓글 수는 바깥의 부질의다 — 문장 수가 늘지 않는다(스펙 5.4, P2D-8). 툼스톤은 세지 않는다. 표지는 바깥의 LEFT JOIN media 라 글 행과 같은
		// 술어를 따르고(읽을 수 없는 글은 행째 없다) 문장 수가 늘지 않는다(스펙 6.3·P2E-6). 썸네일 없는 옛 사진은 NULL. 첨부 유무도 바깥의
		// 부질의다(P2E-19)
		private final String sql;

		// 게시판 안 q(해석 4): 안쪽에 검색 술어만 더한 같은 문장. 정렬은 2-B 키 그대로이고 고정 글이 먼저다. 바인드는 binds(actor, slug, tsquery,
		// limit, offset)
		final String searched;

		Sort(String key) {
			this.key = key;
			this.sql = select("");
			this.searched = select(" AND " + SearchTerms.MATCH);
		}

		private String select(String and) {
			return HEAD + " SELECT p.id, p.title, NULLIF(u.display_name, '') AS author_name, p.created_at, p.view_count, "
					+ "p.is_pinned, p.is_secret, " + shown(" AND f.show_in_list") + " AS fields, "
					+ "(SELECT count(*) FROM comments c WHERE c.post_id = p.id AND c.deleted_at IS NULL) AS comment_count, "
					+ "CASE WHEN m.thumb_mime IS NOT NULL THEN m.id END AS cover, "
					+ "EXISTS (SELECT 1 FROM attachments t WHERE t.post_id = p.id) AS has_attachments FROM (SELECT p.id" + VISIBLE
					+ and + " ORDER BY " + orderBy() + " LIMIT ? OFFSET ?) k "
					+ "JOIN posts p ON p.id = k.id LEFT JOIN users u ON u.id = p.author_id LEFT JOIN media m ON m.id = p.cover_media_id "
					+ "ORDER BY " + orderBy();
		}

		String orderBy() {
			return "p.is_pinned DESC, " + key;
		}

		/** latest·views·title 이 아니면(대소문자 포함) 최신순이다 — 오류가 아니라 고쳐 받는다. */
		static Sort of(String raw) {
			return switch (raw) {
				case "views" -> VIEWS;
				case "title" -> TITLE;
				case null, default -> LATEST;
			};
		}
	}

	/**
	 * 쪽은 고쳐 받는다(S-9): ASCII 숫자만 수로 읽고 [1, lastPage] 로 자른다. 19자리 이상은 long 밖일 수 있어 마지막 쪽이다. 그 밖(빈 값·+2·-1·
	 * 1.5·1e3·전각 숫자)은 1쪽 — Long.parseLong 은 +2 와 전각 숫자를 받아 주므로 먼저 꼴을 본다.
	 */
	static long page(String raw, long lastPage) {
		if (raw == null || !DIGITS.matcher(raw).matches()) {
			return 1;
		}
		return raw.length() > 18 ? lastPage : Math.clamp(Long.parseLong(raw), 1, lastPage);
	}

	/**
	 * fields 는 목록 표시 필드의 지금 값(키 → JSON 값). commentCount 는 툼스톤을 뺀 댓글 수다. cover 는 표지 썸네일 주소이고 표지가 없거나 썸네일
	 * 없는 옛 사진이면 null 이다 — 게시판의 목록 모양과 무관하게 늘 있다(해석 13). hasAttachments 는 첨부가 하나라도 있는가다(2-E2).
	 */
	record PostItem(UUID id, String title, @Schema(nullable = true) String authorName, Instant createdAt, int viewCount,
			boolean pinned, boolean secret, Map<String, Object> fields, long commentCount, @Schema(nullable = true) String cover,
			boolean hasAttachments) {
	}

	/** capped 는 q 의 건수가 상한(10,000)을 넘어 total 이 상한일 때만 참이다. q 가 없으면 늘 거짓이다(BQ20 — 상한 없는 건수). */
	record PostList(List<PostItem> items, long total, boolean capped, long page, long lastPage) {
	}

	/** 작성자만 참이다 — superuser 도 남의 글은 공개 화면에서 고치지 않는다(A-307 몫). */
	record PostCan(boolean edit) {
	}

	record PostDetail(UUID id, String title, String bodyHtml, @Schema(nullable = true) String authorName, Instant createdAt,
			Instant updatedAt, int viewCount, boolean pinned, boolean secret, Map<String, Object> customFields,
			List<AttachmentsController.AttachmentItem> attachments, PostCan can) {
	}

	/**
	 * 작성·수정 본문 — 받을 칸만(스펙 1.7). board_id·author_id·status·is_pinned·view_count 는 보내도 읽지 않는다. secret 의 null 은 작성에서 거짓, 수정에서는 기존 값 그대로다(2-B 최종 검토 — 빠뜨린 요청이 비밀글을 말없이 공개하지 않게).
	 * customFields 도 같다: 빠지거나 null 이면 빈 입력이다 — 작성은 {}, 수정은 그대로(2-C 계획 해석 3). 보낸 키만 덮고 보내지 않은 키는 남는다(BQ18).
	 * websiteUrl 은 숨은 칸(6-C), turnstile 은 위젯 토큰(6-G)이다. 원문(P-205)대로 둘 다 작성만 보고 수정은 읽지 않는다.
	 */
	record PostInput(String title, String bodyHtml, Boolean secret,
			@Schema(implementation = Map.class) JsonNode customFields,
			@JsonProperty(Honeypot.FIELD) @Schema(description = "숨은 칸 — 사람은 비워 둔다. 작성에서 채우면 422(수정은 읽지 않는다)") String websiteUrl,
			@JsonProperty(Turnstile.FIELD) @Schema(description = "Turnstile 위젯 토큰(켜져 있을 때 작성만 본다)") String turnstile) {
	}

	record PostCreated(UUID id) {
	}

	private record Writable(UUID id, boolean allowSecret) {
	}

	/** 수정이 찾은 자기 글: 비밀로 둘 수 있는가, 게시판 id, 기존 값(jsonb 글자). */
	private record Mine(boolean secretOk, UUID boardId, String customFields) {
	}

	/** 칸 검사를 거친 저장값. body 는 정화한 HTML 의 jsoup 평문이다(BQ6). customFields 는 병합 결과 JSON 이다. cover 는 정화한 HTML 의 첫 사진 id(없으면 null). */
	private record Saved(String title, String body, String html, boolean secret, String customFields, UUID cover) {
	}

	private final JdbcClient jdbc;

	private final Views views;

	// 앱의 매퍼 — 값 칸(jsonb 글자)을 Map 으로 읽는다
	private final JsonMapper json;

	private final PhotoStore photos;

	// 회원 사진 올리기 한도 전용(2-E1 해석 4) — 가입·재설정의 hourlyLimiter 가 아니다
	private final RateLimiter uploads;

	private final RateLimiter uploadIps;

	// 상한이 없는 분당 제한기(@Primary) — 목록 read-ip·작성 post-ip(4-B 스펙 PB-3·4·7)
	private final RateLimiter limiter;

	private final RateLimitProperties limits;

	private final TransactionTemplate tx;

	private final AttachmentFiles files;

	private final Turnstile turnstile;

	PostsController(JdbcClient jdbc, Views views, JsonMapper json, PhotoStore photos,
			@Qualifier("uploadLimiter") RateLimiter uploads, @Qualifier("uploadIpLimiter") RateLimiter uploadIps, RateLimiter limiter, RateLimitProperties limits,
			TransactionTemplate tx, AttachmentFiles files, Turnstile turnstile) {
		this.jdbc = jdbc;
		this.turnstile = turnstile;
		this.tx = tx;
		this.files = files;
		this.views = views;
		this.json = json;
		this.photos = photos;
		this.uploads = uploads;
		this.uploadIps = uploadIps;
		this.limiter = limiter;
		this.limits = limits;
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> map(ResultSet rs, String column) throws SQLException {
		return json.readValue(rs.getString(column), Map.class);
	}

	/** 게시판의 필드 정의(해석 9). 작성은 WRITABLE 뒤, 수정은 FIND_MINE 뒤에 부른다 — 쓰기 질의 수는 NFR-105 대상이 아니다. */
	private List<CustomFields.Def> defs(UUID boardId) {
		return jdbc.sql("SELECT key, field_type, is_required, options::text FROM board_fields WHERE board_id = ?").param(boardId)
			.query((rs, n) -> new CustomFields.Def(rs.getString("key"), rs.getString("field_type"), rs.getBoolean("is_required"),
					List.of(json.readValue(rs.getString("options"), String[].class))))
			.list();
	}

	/** 총량 CHECK(posts_custom_fields_shape)는 PG 가 잰 jsonb 텍스트 바이트다 — 그 위반만 422 로 바꾼다(해석 5). */
	private static void tooBig(DataIntegrityViolationException e) {
		if (CustomFields.violates(e, "posts_custom_fields_shape")) {
			throw new FieldErrors(Map.of("custom_fields", "16,384바이트 이하"));
		}
	}

	private static String thumb(UUID cover) {
		return cover == null ? null : MEDIA_PREFIX + cover + "/thumb";
	}

	private static Instant instant(ResultSet rs, String column) throws SQLException {
		return rs.getObject(column, OffsetDateTime.class).toInstant();
	}

	/**
	 * 칸 검사를 한 번에 모은다(해석 14). secretOk 가 거짓이면 secret 참은 422 다 — 작성은 allow_secret, 수정은 그것 ∨ 이미 비밀. custom_fields 는
	 * CustomFields.merge 하나로만 쓴다(BQ18) — 그 오류도 같은 422 맵에 모은다.
	 */
	private static Saved checked(PostInput in, boolean secretOk, List<CustomFields.Def> defs, ObjectNode existing) {
		Map<String, String> errors = new HashMap<>();
		SiteName.error(in.title(), 200).ifPresent(m -> errors.put("title", m));
		String html = null;
		String body = null;
		UUID cover = null;
		switch (RichText.forSave(in.bodyHtml())) {
			case RichText.Bad bad -> errors.put("body_html", bad.message());
			case RichText.Ok ok -> {
				html = ok.html();
				Document doc = Jsoup.parseBodyFragment(html);
				body = doc.body().text();
				// 정화가 /api/media/<uuid> 꼴 밖의 img 를 지웠다 — 첫 img 의 src 꼬리가 uuid 다. 첫 img 만 본다(해석 12)
				Element img = doc.selectFirst("img[src]");
				cover = img == null ? null : UUID.fromString(img.attr("src").substring(MEDIA_PREFIX.length()));
				if (body.length() > BODY_MAX) {
					errors.put("body_html", "50,000자 이하");
				}
			}
		}
		boolean secret = Boolean.TRUE.equals(in.secret());
		if (secret && !secretOk) {
			errors.put("secret", "비밀글을 받지 않는 게시판입니다");
		}
		String customFields = null;
		try {
			customFields = CustomFields.merge(defs, in.customFields(), existing, false).toString();
		}
		catch (FieldErrors e) {
			errors.putAll(e.errors());
		}
		if (!errors.isEmpty()) {
			throw new FieldErrors(errors);
		}
		return new Saved(SiteName.strip(in.title()), body, html, secret, customFields, cover);
	}

	@PublicApi
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@GetMapping("/api/boards/{slug}/posts")
	@ApiResponse(responseCode = "200", description = "공개 모드 글 한 쪽. 고정 글이 먼저다. sort 는 latest·views·title(밖이면 latest), page 는 고쳐 받는다(1 미만·정수가 아니면 1, 마지막 너머면 마지막). q 는 제목·본문 낱말 검색(글자·숫자 낱말 10개까지 접두 & — 낱말이 없으면 q 가 없는 것과 같다)이고 건수는 10,000 에서 멈춘다(capped)")
	@ApiResponse(responseCode = "404", description = "없는 게시판·읽을 수 없는 게시판·형식이 틀린 슬러그(모두 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "IP 의 분당 공개 읽기 한도(검색·글 목록·상품 목록 합산, 404 보다 앞). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	PostList list(@PathVariable String slug, @RequestParam(required = false) String page,
			@RequestParam(required = false) String sort, @RequestParam(required = false) String q,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		ApiErrors.within(limiter.hit("read-ip:" + ClientIp.key(request), limits.publicReadIp()));
		if (BoardController.badSlug(slug)) {
			throw new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND);
		}
		// 질의 셋(게시판·건수·쪽)이고 글 수와 무관하다(NFR-105). 게시판 질의가 먼저라 읽을 수 없는 게시판의 q 도 q 없을 때와 같은 404 다.
		// ponytail: 건수는 요청마다 센다(BQ20) — 큰 게시판에서 느리면 게시판별로 기억한다
		int perPage = jdbc.sql(PER_PAGE).params(BoardAccess.binds(actor, slug)).query(Integer.class).optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND));
		String terms = SearchTerms.tsquery(q).orElse(null);
		long total;
		boolean capped = false;
		if (terms == null) {
			total = jdbc.sql(COUNT).params(BoardAccess.binds(actor, slug)).query(Long.class).single();
		}
		else {
			long n = jdbc.sql(COUNT_Q).params(BoardAccess.binds(actor, slug, terms)).query(Long.class).single();
			capped = n > SearchTerms.CAP;
			total = Math.min(n, SearchTerms.CAP);
		}
		long lastPage = Math.max(1, (total + perPage - 1) / perPage);
		long current = page(page, lastPage);
		Sort s = Sort.of(sort);
		long offset = (current - 1) * perPage;
		List<PostItem> items = jdbc.sql(terms == null ? s.sql : s.searched)
			.params(terms == null ? BoardAccess.binds(actor, slug, perPage, offset)
					: BoardAccess.binds(actor, slug, terms, perPage, offset))
			.query((rs, n) -> new PostItem(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("author_name"),
					instant(rs, "created_at"), rs.getInt("view_count"), rs.getBoolean("is_pinned"), rs.getBoolean("is_secret"),
					map(rs, "fields"), rs.getLong("comment_count"), thumb(rs.getObject("cover", UUID.class)),
					rs.getBoolean("has_attachments")))
			.list();
		return new PostList(items, total, capped, current, lastPage);
	}

	@PublicApi
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@GetMapping("/api/boards/{slug}/posts/{id}")
	@ApiResponse(responseCode = "200", description = "글 하나. body_html 은 내보낼 때 다시 정화한다. can.edit 은 작성자만. view_count 는 DB 값이다(최대 30초 늦다)")
	@ApiResponse(responseCode = "404", description = "없는 글·숨긴 글·읽을 수 없는 비밀글·다른 게시판의 슬러그·읽을 수 없는 게시판·UUID 가 아닌 경로(존재를 가르지 않는다)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	PostDetail view(@PathVariable String slug, @PathVariable UUID id, @AuthenticationPrincipal Actor actor,
			HttpServletRequest request) {
		if (BoardController.badSlug(slug)) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		PostDetail post = jdbc.sql(VIEW).params(BoardAccess.binds(actor, slug, id))
			.query((rs, n) -> new PostDetail(rs.getObject("id", UUID.class), rs.getString("title"),
					RichText.clean(rs.getString("body_html")), rs.getString("author_name"), instant(rs, "created_at"),
					instant(rs, "updated_at"), rs.getInt("view_count"), rs.getBoolean("is_pinned"), rs.getBoolean("is_secret"),
					map(rs, "custom_fields"),
					List.of(json.readValue(rs.getString("attachments"), AttachmentsController.AttachmentItem[].class)),
					new PostCan(rs.getBoolean("can_edit"))))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		// 읽을 수 있는 글을 돌려줄 때만 센다 — 404 는 세지도 제한기 키를 쓰지도 않는다(BQ21)
		views.hit(ClientIp.key(request), post.id());
		return post;
	}

	@SignedIn
	@BoardScope({ Permission.POST_READ, Permission.POST_WRITE })
	@PostMapping("/api/boards/{slug}/posts")
	@ApiResponse(responseCode = "201", description = "씀. 본문은 정화해 저장하고 평문을 함께 둔다")
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "이메일 인증 전 계정(인증 필수 켬)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 게시판·읽거나 쓸 수 없는 게시판·형식이 틀린 슬러그(모두 같은 몸, 관문·입력 검사보다 앞)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.title·errors.body_html·errors.secret·errors.custom_fields(객체가 아님·키 꼴이 아님·16,384바이트 초과)·errors['custom_fields.<키>'](모르는 키·값 형식·필수)·숨은 칸을 채움·Turnstile 토큰 없음·거부(detail 만, errors 없음 — 칸 검사 뒤)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "502", description = "Turnstile 을 확인할 수 없음(Cloudflare 불통·비밀 키 오류) — 저장하지 않는다", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "IP 의 분당 글 작성 한도(계정과 무관, 입력 검사보다 앞이라 422 도 센다). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<PostCreated> create(@PathVariable String slug, @RequestBody PostInput in,
			@AuthenticationPrincipal Actor actor, HttpServletRequest request) {
		// 판정 순서(스펙 1.10, 4-B 스펙 PB-4): 존재 404 → 관문 403 → IP 한도 429 → 입력 422
		if (BoardController.badSlug(slug)) {
			throw new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND);
		}
		Writable board = jdbc.sql(WRITABLE).params(BoardAccess.binds(actor, slug))
			.query((rs, n) -> new Writable(rs.getObject("id", UUID.class), rs.getBoolean("allow_secret")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND));
		if (Unverified.blocks(jdbc, actor.id())) {
			throw new Refused(HttpStatus.FORBIDDEN, Unverified.MESSAGE);
		}
		ApiErrors.within(limiter.hit("post-ip:" + ClientIp.key(request), limits.postIp()));
		Saved s = checked(in, board.allowSecret(), defs(board.id()), JsonNodeFactory.instance.objectNode());
		// 숨은 칸(6-C): 한도·칸 검사 뒤, INSERT 앞(원문 P-205 「다른 검증을 다 지난 뒤」). 가짜 id 를 만들 수 없어 원문대로 422 다
		if (Honeypot.filled(in.websiteUrl())) {
			throw new Refused(HttpStatus.UNPROCESSABLE_ENTITY, Honeypot.REJECTED);
		}
		// Turnstile(6-G): 숨은 칸 뒤, INSERT 앞 — 바깥 호출과 1회용 토큰을 어차피 거부될 제출에 쓰지 않는다(원문 60-security)
		turnstile.check(in.turnstile());
		try {
			UUID id = jdbc.sql("INSERT INTO posts (board_id, author_id, title, body, body_html, is_secret, custom_fields, cover_media_id) "
					+ "VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), " + COVER + ") RETURNING id")
				.params(board.id(), actor.id(), s.title(), s.body(), s.html(), s.secret(), s.customFields(), s.cover())
				.query(UUID.class)
				.single();
			return ResponseEntity.status(HttpStatus.CREATED).body(new PostCreated(id));
		}
		catch (DataIntegrityViolationException e) {
			tooBig(e);
			// 존재 확인 뒤 게시판이 지워졌다(FK 위반, 해석 13) — 없는 게시판의 404. 다른 무결성 오류는 500 그대로.
			// 게시판 FK 만 — 작성자 FK(계정 삭제)는 500 그대로(3-J PJ-9)
			if (e.getMostSpecificCause() instanceof PSQLException x && "23503".equals(x.getSQLState())
					&& x.getServerErrorMessage() != null && BOARD_FK.equals(x.getServerErrorMessage().getConstraint())) {
				throw new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND);
			}
			throw e;
		}
	}

	@SignedIn
	@BoardScope({ Permission.POST_READ, Permission.POST_WRITE })
	@PostMapping("/api/boards/{slug}/media")
	@io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, description = "파일 바이트 그대로. 이름·크기·화질은 받지 않는다", content = {
			@Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary")),
			@Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")) })
	@ApiResponse(responseCode = "201", description = "긴 변 1920 이하로 다시 인코딩하고 긴 변 480 썸네일을 함께 저장함. url 은 본문 img 의 src. 사진은 uuid 를 아는 누구에게나 보인다 — 비밀글·비공개 게시판의 본문에 넣어도 같다", content = @Content(mediaType = "*/*", schema = @Schema(implementation = PhotoStore.MediaCreated.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "이메일 인증 전 계정(인증 필수 켬)·CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "없는 게시판·읽거나 쓸 수 없는 게시판·형식이 틀린 슬러그(모두 같은 몸, 관문·한도·본문 읽기보다 앞)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "408", description = "사진을 받는 데 시간이 너무 걸림(본문 읽기 시한)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "413", description = "본문이 10 MiB 를 넘음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "415", description = "Content-Type 이 정확히 image/jpeg·image/png 가 아님(한도 뒤)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "형식이 선언과 다름·화소가 너무 많음·메모리가 모자람·읽을 수 없음(detail 만, 칸 오류 없음)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "429", description = "계정·IP 의 시간당 올리기 한도(첨부와 합산, 형식 검사보다 앞이라 거절된 시도도 센다). Retry-After", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "503", description = "처리 중인 사진이 있음(관리자 올리기와 같은 자리)·서버 저장 공간이 모자람", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<?> photo(@PathVariable String slug,
			// 문서에 머리 매개변수로 내지 않는다 — 형식은 requestBody 의 두 미디어 형이 말한다(A-310 과 같다)
			@Parameter(hidden = true) @RequestHeader(value = "Content-Type", required = false) String type,
			@Parameter(hidden = true) InputStream body, @AuthenticationPrincipal Actor actor, HttpServletRequest request)
			throws IOException, InterruptedException {
		// 판정 순서(스펙 1.10·6.5, 해석 3): 존재 404 → 관문 403 → 한도 429 → PhotoStore(415 → 503 → 413·408 → 422). 본문은 PhotoStore
		// 만 읽는다. consumes 를 쓰지 않는다 — 그러면 핸들러 고르기에서 415 가 나 권한보다 앞이 된다(1-C3 2.3)
		if (BoardController.badSlug(slug)) {
			throw new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND);
		}
		jdbc.sql(WRITABLE).params(BoardAccess.binds(actor, slug)).query((rs, n) -> rs.getObject("id", UUID.class)).optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, BoardController.NOT_FOUND));
		if (Unverified.blocks(jdbc, actor.id())) {
			throw new Refused(HttpStatus.FORBIDDEN, Unverified.MESSAGE);
		}
		RateLimiter.Decision d = uploads.hit("upload:" + actor.id(), limits.uploadPerHour());
		if (!d.allowed()) {
			return ApiErrors.tooMany(d.retryAfterSeconds());
		}
		String ip = "upload-ip:" + ClientIp.key(request);
		ApiErrors.within(uploadIps.hit(ip, limits.uploadIpPerHour()));
		try {
			return ResponseEntity.status(HttpStatus.CREATED).body(photos.store(type, body, actor.id()));
		}
		catch (Refused r) {
			// 본문을 느리게 보내 처리 자리를 시한(60초)까지 쥔 시도는 열 번으로 센다 — 안 그러면 한 계정이 시간당 60번 × 60초로 한 시간 내내
			// 사이트의 모든 올리기를 막는다(2-E1 최종 검토 I-1). IP 키도 같은 몫이라 계정을 여럿 써도 IP 하나의 몫이다(4-B 스펙 PB-5)
			if (r.status() == HttpStatus.REQUEST_TIMEOUT) {
				for (int i = 1; i < SLOW_WEIGHT; i++) {
					uploads.hit("upload:" + actor.id(), limits.uploadPerHour());
					uploadIps.hit(ip, limits.uploadIpPerHour());
				}
			}
			throw r;
		}
	}

	@SignedIn
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@PostMapping("/api/boards/{slug}/posts/{id}")
	@ApiResponse(responseCode = "204", description = "고침. updated_at 이 바뀐다", content = @Content)
	@ApiResponse(responseCode = "400", description = "본문이 JSON 이 아님·칸의 형이 다름", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "남의 글·없는 글·숨긴 글·다른 게시판의 슬러그·읽을 수 없는 게시판·UUID 가 아닌 경로(모두 같은 몸, 입력 검사보다 앞)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "422", description = "입력 오류. errors.title·errors.body_html·errors.secret(비밀글을 받지 않는 게시판에서 비밀이 아닌 글을 비밀로)·errors.custom_fields·errors['custom_fields.<키>'](보내지 않은 키는 그대로)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> update(@PathVariable String slug, @PathVariable UUID id, @RequestBody PostInput in,
			@AuthenticationPrincipal Actor actor) {
		// 존재 404 → 입력 422. 관문은 부르지 않는다(BQ26 — 작성만)
		if (BoardController.badSlug(slug)) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		Mine mine = jdbc.sql(FIND_MINE).params(BoardAccess.binds(actor, slug, id))
			.query((rs, n) -> new Mine(rs.getBoolean("secret_ok"), rs.getObject("board_id", UUID.class), rs.getString("custom_fields")))
			.optional()
			.orElseThrow(() -> new Refused(HttpStatus.NOT_FOUND, NOT_FOUND));
		Saved s = checked(in, mine.secretOk(), defs(mine.boardId()), (ObjectNode) json.readTree(mine.customFields()));
		int updated;
		try {
			updated = jdbc.sql(UPDATE)
				.params(BoardAccess.binds(actor, slug, s.title(), s.body(), s.html(), in.secret(), s.customFields(), s.cover(), id))
				.update();
		}
		catch (DataIntegrityViolationException e) {
			tooBig(e);
			throw e;
		}
		// 0행이면 읽은 뒤 그사이 지워지거나 숨겨졌다 — 같은 404
		if (updated == 0) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		return ResponseEntity.noContent().build();
	}

	@SignedIn
	@BoardScope({ Permission.POST_READ, Permission.POST_READ_SECRET })
	@PostMapping("/api/boards/{slug}/posts/{id}/delete")
	@ApiResponse(responseCode = "204", description = "지움. 첨부 파일 실물은 커밋 뒤 지운다(실패하면 WARN 만)", content = @Content)
	@ApiResponse(responseCode = "401", description = "로그인이 필요함", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "403", description = "CSRF 토큰 없음", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "남의 글·없는 글·숨긴 글·다른 게시판의 슬러그·읽을 수 없는 게시판·UUID 가 아닌 경로(모두 같은 몸)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemDetail.class)))
	ResponseEntity<Void> delete(@PathVariable String slug, @PathVariable UUID id, @AuthenticationPrincipal Actor actor) {
		if (BoardController.badSlug(slug)) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		// 잠금 → 첨부 경로 모으기 → 삭제(첨부·댓글은 CASCADE)를 한 트랜잭션으로, 파일 실물은 커밋 뒤(스펙 6.5, BQ24)
		List<String> stored = tx.execute(s -> {
			if (jdbc.sql(LOCK_MINE).params(BoardAccess.binds(actor, slug, id)).query(UUID.class).optional().isEmpty()) {
				return null;
			}
			List<String> paths = jdbc.sql("SELECT stored_path FROM attachments WHERE post_id = ?").param(id).query(String.class).list();
			jdbc.sql("DELETE FROM posts WHERE id = ?").param(id).update();
			return paths;
		});
		if (stored == null) {
			throw new Refused(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		files.remove(stored);
		return ResponseEntity.noContent().build();
	}
}
