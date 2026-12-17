package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.Permission;
import dev.ondolithj.site.SitePermission;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** R2·R4 의 판정 함수(1-B2 스펙 6절). superuser 역할의 권한 집합은 「코드의 권한 전부」다 — 빈 집합으로 통과하면 안 된다. */
class CoversTest {

	static Actor actor(boolean superuser, Permission... perms) {
		Set<Permission> set = perms.length == 0 ? Set.of() : EnumSet.of(perms[0], perms);
		return new Actor(UUID.randomUUID(), "covers@ondolith.test", "", Instant.EPOCH, superuser, set, set, Set.of());
	}

	@Test
	void superuser_역할의_권한은_전부라_비superuser_는_덮지_못한다() {
		Actor a = actor(false, Permission.ADMIN_ACCESS, Permission.USER_VIEW);
		assertThat(RolesController.permissionsOf(true, List.of())).isEqualTo(EnumSet.allOf(Permission.class));
		assertThat(a.covers(RolesController.permissionsOf(true, List.of()))).isFalse();
	}

	@Test
	void superuser_요청자는_전부를_덮는다() {
		assertThat(actor(true).covers(RolesController.permissionsOf(true, List.of()))).isTrue();
	}

	@Test
	void 비superuser_는_가진_권한만_덮는다() {
		Actor a = actor(false, Permission.ADMIN_ACCESS, Permission.USER_VIEW);
		assertThat(a.covers(RolesController.permissionsOf(false, List.of("admin.access", "user.view"))))
			.isTrue();
		assertThat(a.covers(RolesController.permissionsOf(false, List.of("admin.access", "user.update"))))
			.isFalse();
	}

	@Test
	void 코드에_없는_키는_버리지_않고_던진다() {
		// 버리면 필요한 집합이 줄어 열린 쪽으로 실패한다
		assertThatThrownBy(() -> RolesController.permissionsOf(false, List.of("ghost.key")))
			.isInstanceOf(IllegalStateException.class);
	}

	/** 사이트 키(사이트 확장 스펙 PR2)는 enum 집합에 넣지 않고 coversSite 가 따로 센다. 꼴이 site.한마디가 아닌 키는 그대로 던진다. */
	@Test
	void 사이트_키는_coversSite_가_센다() {
		// 코어 키는 사이트 키 꼴에 맞지 않는다 — permissionsOf·ActorQuery·checkDb 가 꼴로 사이트 키를 가른다
		assertThat(EnumSet.allOf(Permission.class)).noneMatch(p -> SitePermission.KEY.matcher(p.key()).matches());
		assertThat(RolesController.permissionsOf(false, List.of("admin.access", "site.notes_view"))).containsExactly(Permission.ADMIN_ACCESS);
		assertThatThrownBy(() -> RolesController.permissionsOf(false, List.of("site.a.b"))).isInstanceOf(IllegalStateException.class);
		Actor a = new Actor(UUID.randomUUID(), "covers@ondolith.test", "", Instant.EPOCH, false, Set.of(), Set.of(), Set.of("site.a"));
		assertThat(a.coversSite(Set.of())).isTrue();
		assertThat(a.coversSite(Set.of("site.a"))).isTrue();
		assertThat(a.coversSite(Set.of("site.a", "site.b"))).isFalse();
		// superuser 는 등록되지 않은 키까지 덮는다 — 코어 covers 와 같은 분기
		assertThat(actor(true).coversSite(Set.of("site.zzz"))).isTrue();
	}
}
