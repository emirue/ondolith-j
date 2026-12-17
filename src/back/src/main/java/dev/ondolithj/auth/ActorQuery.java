package dev.ondolithj.auth;

import dev.ondolithj.site.SiteExtension;
import dev.ondolithj.site.SitePermission;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 사용자와 유효 권한을 쿼리 한 번으로 읽는다(ondolith D15 4.3-1). 권한은 세션에 담지 않으므로 회수가 다음 요청에 반영된다. */
@Component
public class ActorQuery {

	/**
	 * 「superuser 역할」 술어 하나(별칭 r = roles). 인증·R6 대상 판정·마지막 관리자 셈·A-403·A-405 가 이것만 쓴다 —
	 * 셈이 인증보다 넓으면 인증이 인정하지 않는 보유자가 세어진다(스펙 5절). R9: 모두가 갖는 역할의 표시는 세지 않는다.
	 */
	public static final String SUPERUSER_ROLE = "(r.is_superuser AND r.key NOT IN ('anonymous', 'member'))";

	/** 사용자 u(별칭 u = users)가 superuser 역할을 user_roles 로 갖는다. */
	public static final String HOLDS_SUPERUSER = "EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id = ur.role_id "
			+ "WHERE ur.user_id = u.id AND " + SUPERUSER_ROLE + ")";

	/** 방문자 권한 키(R9). 코드의 enum 에서 오므로(형식이 고정된 상수) SQL 에 그대로 넣는다. 게시판 읽기 술어(BoardAccess)도 쓴다. */
	public static final String VISITOR_KEYS = Arrays.stream(Permission.values()).filter(Permission::visitor)
		.map(p -> "'" + p.key() + "'").collect(Collectors.joining(", ", "ARRAY[", "]::text[]"));

	// 유효 역할 = {anonymous, member} ∪ user_roles (D15 1.1).
	// R9: anonymous·member 의 부여는 방문자 권한만 센다 — 이 규칙 전에 들어간 부여까지 효력이 없다
	// 집계 셋(Phase 2 스펙 1.3): perms 전역만(authority), any_board 전역 ∪ 범위(/api/me), held 전역 + 사용자 역할의 범위 행(활성화 R2 의 대상 쪽).
	// 테마 화면 범위(theme_screen, 6-J1)도 범위다 — perms 에 들면 화면 하나만 받은 역할이 모든 화면을 연다
	// COALESCE 를 빼지 않는다 — FILTER 가 행을 모두 거르면 array_agg 는 빈 배열이 아니라 NULL 이고, 공개 프리셋 게시판이 있으면 역할 없는
	// 회원의 행은 모두 범위 행이라 그 회원의 모든 요청이 500 이 된다(P2A-9)
	private static final String SQL = """
			SELECT u.email, u.display_name, u.is_active, u.sessions_valid_from,
			       COALESCE(bool_or(%s), false) AS superuser,
			       COALESCE(array_remove(array_agg(DISTINCT p.key) FILTER (WHERE rp.board_id IS NULL AND rp.theme_screen IS NULL), NULL), '{}') AS perms,
			       COALESCE(array_remove(array_agg(DISTINCT p.key), NULL), '{}') AS any_board,
			       COALESCE(array_remove(array_agg(DISTINCT p.key)
			           FILTER (WHERE rp.board_id IS NULL OR r.key NOT IN ('anonymous', 'member')), NULL), '{}') AS held
			FROM users u
			LEFT JOIN roles r ON r.key IN ('anonymous', 'member')
			    OR r.id IN (SELECT ur.role_id FROM user_roles ur WHERE ur.user_id = u.id)
			LEFT JOIN role_permissions rp ON rp.role_id = r.id
			LEFT JOIN permissions p ON p.id = rp.permission_id
			    AND (r.key NOT IN ('anonymous', 'member') OR p.key = ANY(%s))
			WHERE u.id = ?
			GROUP BY u.id
			""".formatted(SUPERUSER_ROLE, VISITOR_KEYS);

	private final JdbcClient jdbc;

	/** 이 실행 파일에 등록된 사이트 키(사이트 확장 스펙 PR2). 코어만이면 비었다 — DB 에 남은 site.* 는 건너뛴다. */
	private final Set<String> siteKeys;

	ActorQuery(JdbcClient jdbc, ObjectProvider<SiteExtension> site) {
		this.jdbc = jdbc;
		this.siteKeys = site.stream().flatMap(e -> e.permissions().stream()).map(SitePermission::key).collect(Collectors.toUnmodifiableSet());
	}

	/** 없음·비활성·기준 시각 이전 로그인(authAt < sessions_valid_from)이면 빈 값. 같으면 유효하다. */
	public Optional<Actor> load(UUID id, Instant authAt) {
		return jdbc.sql(SQL).param(id).query((rs, n) -> {
			if (!rs.getBoolean("is_active")) {
				return null;
			}
			Instant validFrom = rs.getObject("sessions_valid_from", OffsetDateTime.class).toInstant();
			if (authAt.isBefore(validFrom)) {
				return null;
			}
			return new Actor(id, rs.getString("email"), rs.getString("display_name"), authAt, rs.getBoolean("superuser"),
					permissions(rs, "perms"), permissions(rs, "any_board"), sitePermissions(rs));
		}).optional();
	}

	/**
	 * 활성 여부·기준 시각을 보지 않은, Q20 활성화 R2 의 대상 쪽 권한(held): 전역 부여 전부 + 그 계정의 역할(user_roles)이 가진 범위 부여의 키.
	 * anonymous·member 의 범위 부여(프리셋의 방문자 부여)는 세지 않는다 — 세면 방문자 키를 전역으로 갖지 않은 요청자가 아무 회원도 다시 열지
	 * 못한다(Phase 2 스펙 1.3, 검토 반영 3). load 와 같은 질의라 R9 가 한 곳에 남는다. 없으면 빈 값.
	 * 인증·요청자 판정에 쓰지 않는다 — 비활성 계정·회수된 세션의 권한도 그대로 돌려준다. 그런 판정은 load 를 쓴다.
	 */
	public Optional<Set<Permission>> permissions(UUID id) {
		return jdbc.sql(SQL).param(id).query((rs, n) -> permissions(rs, "held")).optional();
	}

	/**
	 * permissions(id) 의 사이트 키 쪽(Q20 활성화 R2, 사이트 확장 스펙 PR2). held 의 site.* 를 등록 여부와 관계없이 센다 — 닫힌 쪽이다(등록되지 않은 키는
	 * superuser 만 덮는다). superuser 면 등록된 키 전부.
	 */
	public Optional<Set<String>> sitePermissions(UUID id) {
		return jdbc.sql(SQL).param(id).query((rs, n) -> rs.getBoolean("superuser") ? siteKeys
				: Arrays.stream((Object[]) rs.getArray("held").getArray()).map(String.class::cast)
					.filter(k -> SitePermission.KEY.matcher(k).matches()).collect(Collectors.toUnmodifiableSet()))
			.optional();
	}

	/** 집계 칸 하나의 권한. superuser 면 코드의 권한 전부. */
	private static Set<Permission> permissions(ResultSet rs, String column) throws SQLException {
		if (rs.getBoolean("superuser")) {
			return Set.copyOf(EnumSet.allOf(Permission.class));
		}
		Set<Permission> perms = EnumSet.noneOf(Permission.class);
		Array keys = rs.getArray(column);
		for (Object k : (Object[]) keys.getArray()) {
			Permission.ofKey((String) k).ifPresent(perms::add);
		}
		return Set.copyOf(perms);
	}

	/** 전역 부여(perms) 가운데 등록된 사이트 키. superuser 면 등록된 키 전부 — 코어 권한과 같은 분기다. 사이트 키는 범위로 줄 수 없어 전역만 본다. */
	private Set<String> sitePermissions(ResultSet rs) throws SQLException {
		if (rs.getBoolean("superuser")) {
			return siteKeys;
		}
		return Arrays.stream((Object[]) rs.getArray("perms").getArray()).map(String.class::cast).filter(siteKeys::contains)
			.collect(Collectors.toUnmodifiableSet());
	}
}
