package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.Permission;
import org.junit.jupiter.api.Test;

/** 프리셋 셋(Phase 2 스펙 2.3, 원문 D15 2.4). 행 구성 자체는 BoardsApiTest 가 원문 표의 글자로 본다. */
class PresetTest {

	@Test
	void 프리셋_키는_모두_범위_가능이고_합집합은_다섯() {
		for (Preset p : Preset.values()) {
			assertThat(p.rows()).as(p.key()).isNotEmpty();
			for (Preset.Row r : p.rows()) {
				assertThat(r.permission().scoped()).as("%s %s", p.key(), r).isTrue();
			}
		}
		assertThat(Preset.KEYS).containsExactlyInAnyOrder(Permission.POST_READ, Permission.POST_WRITE,
				Permission.COMMENT_WRITE, Permission.POST_MODERATE, Permission.COMMENT_MODERATE);
		assertThat(Preset.ofKey("public")).contains(Preset.PUBLIC);
		assertThat(Preset.ofKey("members")).contains(Preset.MEMBERS);
		assertThat(Preset.ofKey("private")).contains(Preset.PRIVATE);
		assertThat(Preset.ofKey("PUBLIC")).isEmpty();
		assertThat(Preset.ofKey(null)).isEmpty();
	}
}
