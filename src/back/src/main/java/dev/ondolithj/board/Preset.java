package dev.ondolithj.board;

import static dev.ondolithj.auth.Permission.COMMENT_MODERATE;
import static dev.ondolithj.auth.Permission.COMMENT_WRITE;
import static dev.ondolithj.auth.Permission.POST_MODERATE;
import static dev.ondolithj.auth.Permission.POST_READ;
import static dev.ondolithj.auth.Permission.POST_WRITE;

import dev.ondolithj.auth.Permission;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 게시판 만들기의 프리셋 셋(Phase 2 스펙 2.3, 원문 D15 2.4 「프리셋의 정확한 구성」 표 그대로). 이름은 게시판에 저장하지 않는다 — 생성
 * 시점의 출발점일 뿐이고 그 뒤로는 평범한 role_permissions 범위 행이다. 역할은 key 로 찾는다.
 */
enum Preset {

	PUBLIC("public", List.of(new Row("anonymous", POST_READ), new Row("member", POST_READ), new Row("member", POST_WRITE),
			new Row("member", COMMENT_WRITE), new Row("operator", POST_MODERATE), new Row("operator", COMMENT_MODERATE))),

	MEMBERS("members", List.of(new Row("member", POST_READ), new Row("member", POST_WRITE), new Row("member", COMMENT_WRITE),
			new Row("operator", POST_MODERATE), new Row("operator", COMMENT_MODERATE))),

	PRIVATE("private", List.of(new Row("editor", POST_READ), new Row("editor", POST_WRITE), new Row("editor", COMMENT_WRITE),
			new Row("operator", POST_READ), new Row("operator", POST_MODERATE), new Row("operator", COMMENT_MODERATE)));

	/** 프리셋 한 행. A-404 범위 부여와 같은 Permission.scoped() 를 지난다(원문 D15 2.4 「부여 처리기와 시드가 같은 함수」). */
	record Row(String role, Permission permission) {
		Row {
			if (!permission.scoped()) {
				throw new IllegalArgumentException("게시판 범위로 줄 수 없는 권한: " + permission.key());
			}
		}
	}

	/** 세 프리셋이 넣는 키의 합집합. 만들기의 R4(BQ14)가 요청자에게 전역으로 요구한다. */
	static final Set<Permission> KEYS = Collections.unmodifiableSet(Arrays.stream(values())
		.flatMap(p -> p.rows.stream())
		.map(Row::permission)
		.collect(Collectors.toCollection(() -> EnumSet.noneOf(Permission.class))));

	private final String key;

	private final List<Row> rows;

	Preset(String key, List<Row> rows) {
		this.key = key;
		this.rows = rows;
	}

	String key() {
		return key;
	}

	List<Row> rows() {
		return rows;
	}

	static Optional<Preset> ofKey(String key) {
		return Arrays.stream(values()).filter(p -> p.key.equals(key)).findFirst();
	}
}
