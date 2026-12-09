package dev.ondolithj.auth;

/**
 * 게시판 읽기 술어 조각(Phase 2 스펙 1.2, BQ11). 공개 읽기·쓰기 질의와 조정 질의는 모두 이 조각을 WHERE 에 넣는다 — 읽은 뒤 Java 에서
 * 거르지 않는다(거르면 건수로 존재가 샌다). 그래서 없는 게시판과 못 읽는 게시판은 같은 404 다.
 */
public final class BoardAccess {

	/**
	 * 머리 CTE. 바인드는 늘 이 둘이 먼저다: uid(익명이면 null), superuser(Actor.superuser(), 익명이면 false). 본 질의는
	 * CROSS JOIN actor a 로 읽는다. MATERIALIZED 는 바인드 값을 상수로 접지 않게 한다(OperationLog 와 같은 이유).
	 */
	public static final String ACTOR = "WITH actor AS MATERIALIZED (SELECT ?::uuid AS uid, ?::boolean AS su)";

	private BoardAccess() {
	}

	/** 머리 CTE 의 바인드: [uid(익명 null), superuser, rest…]. 호출처가 앞 값에 덧붙이는 params 동작에 기대지 않게 배열 하나로 준다. */
	public static Object[] binds(Actor actor, Object... rest) {
		Object[] out = new Object[rest.length + 2];
		out[0] = actor == null ? null : actor.id();
		out[1] = actor != null && actor.superuser();
		System.arraycopy(rest, 0, out, 2, rest.length);
		return out;
	}

	/**
	 * 요청자 a 가 게시판 boardId 에서 p 를 갖는가(원문 D15 2.4 CanOn). 부여는 전역(board_id NULL)이거나 그 게시판 것이다. 유효 역할은 익명
	 * {anonymous}, 로그인 {anonymous, member} ∪ user_roles 이고, R9 로 anonymous·member 의 부여는 방문자 키만 센다(ActorQuery 와 같은
	 * 상수). boardId 는 SQL 식(예: b.id)이다 — 요청 값을 넣지 않는다. 키는 enum 에서 오므로 SQL 에 그대로 넣는다.
	 */
	public static String canOn(Permission p, String boardId) {
		if (!p.scoped()) {
			throw new IllegalArgumentException("게시판 범위 판정은 범위 가능 권한만 된다: " + p.key());
		}
		return """
				(a.su OR EXISTS (
				   SELECT 1 FROM role_permissions rp
				   JOIN roles r ON r.id = rp.role_id
				   JOIN permissions pm ON pm.id = rp.permission_id
				   WHERE pm.key = '%s'
				     AND (rp.board_id IS NULL OR rp.board_id = %s)
				     AND (r.key = 'anonymous'
				          OR (a.uid IS NOT NULL AND (r.key = 'member'
				              OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = a.uid))))
				     AND (r.key NOT IN ('anonymous', 'member') OR pm.key = ANY(%s))))""".formatted(p.key(), boardId,
				ActorQuery.VISITOR_KEYS);
	}

	/**
	 * 「읽을 수 있는 게시판」 CTE bd(Phase 2 스펙 1.2). ACTOR 뒤에 붙는다. boardWhere 가 게시판 하나를 고르는 조건(바인드 하나)이고, 게시판 읽기로
	 * 거른 뒤 비밀 판정 read_secret 을 게시판마다 한 번 칸으로 계산한다 — 글 행마다 canOn 을 돌리지 않는다(S-19). 슬러그 경로와 댓글 id 경로가
	 * 같은 bd·postVisible 을 쓴다(2-D 계획 해석 4).
	 */
	public static String readable(String boardWhere) {
		return ", bd AS MATERIALIZED (SELECT b.id, b.per_page, b.allow_secret, b.allow_comments, "
				+ canOn(Permission.POST_READ_SECRET, "b.id") + " AS read_secret FROM boards b CROSS JOIN actor a WHERE " + boardWhere
				+ " AND " + canOn(Permission.POST_READ, "b.id") + ")";
	}

	/**
	 * 「슬러그의 읽을 수 있는 게시판」 bd. 바인드는 binds(actor, slug, …) 순서다. 글을 bd 와 잇는 것 자체가 주소 묶음이다: 다른 게시판의 슬러그·
	 * 옮긴 글의 옛 슬러그로 오면 행이 없다.
	 */
	public static final String READABLE = readable("b.slug = ?");

	/**
	 * ① 공개 모드 글(스펙 1.2): 발행 ∧ (비밀 아님 ∨ 작성자 ∨ 이 게시판의 post.read_secret). 본 질의에 별칭 bd(READABLE)·a(actor)가 있어야
	 * 한다. superuser 도 숨긴 글은 보지 않는다(관리 화면 몫). 목록·건수·단건이 이 조각 하나를 쓴다.
	 */
	public static String postVisible(String p) {
		return "%1$s.status = 'published' AND (NOT %1$s.is_secret OR %1$s.author_id = a.uid OR bd.read_secret)".formatted(p);
	}
}
