package dev.ondolithj.board;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 읽기 시험 표(Phase 2 스펙 1.6)의 독립 판정 함수. 구현의 SQL 조각을 부르지 않고 Java 로 계산한다 — 같은 조각으로 기대값을 내면 항진
 * 시험이다. 입력은 모두 이 파일 안의 글자다: 원문 D15 5.1 R9 의 방문자 키, 2.5 시드의 게시판 키, 2.4 「프리셋의 정확한 구성」 표,
 * 스펙 1.6 의 시험 역할·R9 행. 구현의 권한 enum·프리셋 코드·DB 의 부여 표를 읽지 않는다(BoardReadMatrixTest 가 이 소스를 검사한다).
 * 이 함수가 맞는지는 손으로 쓴 표 넷이 따로 단언한다. can.write 는 로그인 ∧ post.write 다(S-25 — 비회원 쓰기는 범위 밖).
 */
final class Expect {

	/** 게시판 상태. Z 는 O 의 표 밖 게시판, MISSING 은 없는 슬러그. */
	enum Board {
		PUBLIC, MEMBERS, PRIVATE, NONE, MISSING, Z
	}

	/** 글 상태. SECRET 은 작성자 W 의 발행된 비밀글, DELETED 는 지운(없는) id. */
	enum Post {
		PUBLISHED, HIDDEN, SECRET, DELETED
	}

	/** 요청자(스펙 1.6). I 는 비활성 계정의 세션이라 N 과 같다. */
	enum Who {
		N, M, W, O, S, C, E, P, A, I
	}

	/** 관리 동작의 판정(스펙 1.7 ⓐⓑⓒ). NOT_FOUND 는 보이지 않는 대상과 없는 대상 둘 다다(행을 남기는지는 대상이 있는지로 갈린다). */
	enum Act {
		PASS, FORBIDDEN, NOT_FOUND
	}

	/** 부여 행. board 가 null 이면 전역. */
	record Grant(String role, String key, Board board) {
	}

	/** 원문 D15 5.1 R9: 모두가 갖는 역할에서 효력이 있는 키(방문자 권한). */
	private static final Set<String> VISITOR = Set.of("post.read", "post.write", "comment.write");

	private static final Set<String> EVERYONE = Set.of("anonymous", "member");

	/** 원문 D15 2.5 시드의 게시판 키 ● 칸(전역). 마이그레이션이 넣으므로 고정 데이터 SQL 은 넣지 않는다. */
	private static final List<Grant> SEED = List.of(new Grant("editor", "board.view", null),
			new Grant("editor", "post.read", null), new Grant("editor", "post.write", null),
			new Grant("editor", "post.moderate", null), new Grant("editor", "post.read_secret", null),
			new Grant("editor", "comment.write", null), new Grant("editor", "comment.moderate", null),
			new Grant("operator", "board.view", null), new Grant("operator", "board.manage", null),
			new Grant("operator", "post.read", null), new Grant("operator", "post.write", null),
			new Grant("operator", "post.moderate", null), new Grant("operator", "post.read_secret", null),
			new Grant("operator", "comment.write", null), new Grant("operator", "comment.moderate", null));

	private Expect() {
	}

	/** 고정 데이터가 넣는 행(데이터이지 판정이 아니다). 역할은 key 로 찾는다. */
	static List<Grant> grants() {
		return List.of(
				// 원문 D15 2.4 공개
				new Grant("anonymous", "post.read", Board.PUBLIC), new Grant("member", "post.read", Board.PUBLIC),
				new Grant("member", "post.write", Board.PUBLIC), new Grant("member", "comment.write", Board.PUBLIC),
				new Grant("operator", "post.moderate", Board.PUBLIC),
				new Grant("operator", "comment.moderate", Board.PUBLIC),
				// 회원전용
				new Grant("member", "post.read", Board.MEMBERS), new Grant("member", "post.write", Board.MEMBERS),
				new Grant("member", "comment.write", Board.MEMBERS), new Grant("operator", "post.moderate", Board.MEMBERS),
				new Grant("operator", "comment.moderate", Board.MEMBERS),
				// 비공개
				new Grant("editor", "post.read", Board.PRIVATE), new Grant("editor", "post.write", Board.PRIVATE),
				new Grant("editor", "comment.write", Board.PRIVATE), new Grant("operator", "post.read", Board.PRIVATE),
				new Grant("operator", "post.moderate", Board.PRIVATE),
				new Grant("operator", "comment.moderate", Board.PRIVATE),
				// 시험 역할(스펙 1.6): O 는 표 밖 Z, S 는 비공개 범위 읽기·비밀, C 는 전역 admin.access + 비공개 범위 조정만
				new Grant("mx_o", "post.read", Board.Z), new Grant("mx_s", "post.read", Board.PRIVATE),
				new Grant("mx_s", "post.read_secret", Board.PRIVATE), new Grant("mx_c", "admin.access", null),
				new Grant("mx_c", "post.moderate", Board.PRIVATE), new Grant("mx_c", "comment.moderate", Board.PRIVATE),
				// R9 로 효력이 없어야 할 행(스펙 1.6, 검토 반영 12)
				new Grant("member", "post.read_secret", Board.PUBLIC), new Grant("member", "post.moderate", Board.MEMBERS),
				new Grant("member", "comment.moderate", Board.MEMBERS),
				new Grant("anonymous", "post.read_secret", Board.PRIVATE),
				// S-25: 방문자 키라 R9 를 지나 조각은 익명에게 참이다 — 이 행이 없으면 can.write 의 로그인 조건이 아무 일도 하지 않는다
				new Grant("anonymous", "post.write", Board.PUBLIC),
				// 2-D 계획 해석 18: 위와 같은 이유로 can.comment 의 로그인 조건을 지키는 행, 그리고 S·비공개 칸에서 can.comment 를 can.write 와
				// 가르는 행(없으면 comment.write 를 post.write 로 바꾼 구현이 모든 칸에서 같다)
				new Grant("anonymous", "comment.write", Board.PUBLIC), new Grant("mx_s", "comment.write", Board.PRIVATE));
	}

	/** 유효 역할(원문 D15 1.1): 익명 {anonymous}, 로그인 {anonymous, member} ∪ 시험 역할. */
	private static Set<String> roles(Who w) {
		return switch (w) {
			case N, I -> Set.of("anonymous");
			case M, W -> Set.of("anonymous", "member");
			case O -> Set.of("anonymous", "member", "mx_o");
			case S -> Set.of("anonymous", "member", "mx_s");
			case C -> Set.of("anonymous", "member", "mx_c");
			case E -> Set.of("anonymous", "member", "editor");
			case P -> Set.of("anonymous", "member", "operator");
			case A -> Set.of("anonymous", "member", "admin");
		};
	}

	/** 원문 D15 2.4 CanOn: 유효 역할의 그 키 부여가 전역이거나 그 게시판 것이다. R9, superuser 는 참. 없는 게시판은 거짓. */
	static boolean canOn(Who w, String key, Board b) {
		if (b == Board.MISSING) {
			return false;
		}
		if (w == Who.A) {
			return true;
		}
		Set<String> roles = roles(w);
		return Stream.concat(SEED.stream(), grants().stream())
			.anyMatch(g -> roles.contains(g.role()) && g.key().equals(key) && (g.board() == null || g.board() == b)
					&& (!EVERYONE.contains(g.role()) || VISITOR.contains(key)));
	}

	static boolean boardRead(Who w, Board b) {
		return canOn(w, "post.read", b);
	}

	/** 비밀 조건: 비밀글이 아니거나, 작성자(W)이거나, 그 게시판의 post.read_secret. */
	private static boolean secretOk(Who w, Board b, Post p) {
		return p != Post.SECRET || w == Who.W || canOn(w, "post.read_secret", b);
	}

	/** ① 공개 모드 글(스펙 1.2): 게시판 읽기 ∧ 발행(숨김·지움 아님) ∧ 비밀 조건. superuser 도 숨긴 글은 보지 않는다. */
	static boolean publicPost(Who w, Board b, Post p) {
		return (p == Post.PUBLISHED || p == Post.SECRET) && boardRead(w, b) && secretOk(w, b, p);
	}

	/** 고정 데이터는 게시판마다 발행·숨김·비밀 글을 하나씩 둔다 — 그 가운데 공개 모드로 보이는 수가 「전체 N건」이다. */
	static long listed(Who w, Board b) {
		return Stream.of(Post.PUBLISHED, Post.HIDDEN, Post.SECRET).filter(p -> publicPost(w, b, p)).count();
	}

	/** can.write(스펙 3.4, S-25): 로그인 ∧ 그 게시판의 post.write. 익명(N)과 비활성 세션(I)은 키가 있어도 거짓이다. */
	static boolean canWrite(Who w, Board b) {
		return w != Who.N && w != Who.I && canOn(w, "post.write", b);
	}

	/**
	 * can.comment(스펙 5.4): 로그인 ∧ 그 게시판의 comment.write ∧ allow_comments. 고정 게시판은 모두 allow_comments 참이다. 익명(N)과 비활성
	 * 세션(I)은 키가 있어도 거짓이다.
	 */
	static boolean canComment(Who w, Board b) {
		return w != Who.N && w != Who.I && canOn(w, "comment.write", b);
	}

	/** ② 조정 모드 글(스펙 1.2): 그 게시판의 조정 키 ∧ 비밀 조건. 상태를 거르지 않는다(지운 글은 없다). */
	static boolean moderateList(Who w, Board b, Post p, String key) {
		return p != Post.DELETED && canOn(w, key, b) && secretOk(w, b, p);
	}

	/**
	 * 관리 동작(스펙 1.7): ⓐ 조정 술어를 지나면 통과, ⓑ 못 지나도 공개 모드로 보이면 403, ⓒ 보이지 않거나 없으면 404. 관리 경로에 닿는
	 * C·E·P·A 만 — N 은 401, M·W·O·S 는 admin.access 가 없어 403 이다(표 밖).
	 */
	static Act moderate(Who w, Board b, Post p, String key) {
		if (!Set.of(Who.C, Who.E, Who.P, Who.A).contains(w)) {
			throw new IllegalArgumentException("관리 경로의 표는 C·E·P·A 만: " + w);
		}
		if (moderateList(w, b, p, key)) {
			return Act.PASS;
		}
		return publicPost(w, b, p) ? Act.FORBIDDEN : Act.NOT_FOUND;
	}

	/**
	 * A-307 이동 대상 게시판(스펙 1.7·S-32): 그 게시판의 post.moderate 면 통과, 아니고 읽을 수 있으면 403, 읽지도 못하면(없는 게시판 포함) 404.
	 * 원래 게시판 쪽은 글의 판정(moderate)이 따로 본다.
	 */
	static Act moveTarget(Who w, Board b) {
		if (canOn(w, "post.moderate", b)) {
			return Act.PASS;
		}
		return boardRead(w, b) ? Act.FORBIDDEN : Act.NOT_FOUND;
	}
}
