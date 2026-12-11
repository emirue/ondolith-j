package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.shared.Tree.Problem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** 트리 상위 지정 판정(3-A1 스펙 A1-10). 메뉴·카테고리가 같은 함수를 쓰고 문구는 부르는 쪽이 정한다. */
class TreeTest {

	/** 뿌리부터 n 단계 사슬을 더하고 단계 순서의 id 를 돌려준다(0 번이 1단계). */
	static List<UUID> chain(Map<UUID, UUID> parentOf, int n) {
		List<UUID> out = new ArrayList<>();
		UUID parent = null;
		for (int i = 0; i < n; i++) {
			UUID id = UUID.randomUUID();
			parentOf.put(id, parent);
			out.add(id);
			parent = id;
		}
		return out;
	}

	@Test
	void 자기_자신과_자손을_상위로_하면_CYCLE() {
		Map<UUID, UUID> parentOf = new HashMap<>();
		List<UUID> c = chain(parentOf, 3);
		assertThat(Tree.parentError(parentOf, c.get(0), c.get(0))).isEqualTo(Problem.CYCLE);
		assertThat(Tree.parentError(parentOf, c.get(0), c.get(2))).isEqualTo(Problem.CYCLE);
		assertThat(Tree.parentError(parentOf, c.get(2), c.get(0))).isNull();
	}

	@Test
	void 뿌리부터_10단계는_null_이고_11단계는_DEPTH() {
		Map<UUID, UUID> parentOf = new HashMap<>();
		List<UUID> c = chain(parentOf, 10);
		assertThat(Tree.parentError(parentOf, null, c.get(8))).isNull();
		assertThat(Tree.parentError(parentOf, null, c.get(9))).isEqualTo(Problem.DEPTH);
		UUID leaf = UUID.randomUUID();
		parentOf.put(leaf, null);
		assertThat(Tree.parentError(parentOf, leaf, c.get(8))).isNull();
		assertThat(Tree.parentError(parentOf, leaf, c.get(9))).isEqualTo(Problem.DEPTH);
	}

	@Test
	void 높이_3_서브트리를_깊이_8_아래로_옮기면_DEPTH() {
		Map<UUID, UUID> parentOf = new HashMap<>();
		List<UUID> c = chain(parentOf, 8);
		List<UUID> sub = chain(parentOf, 3);
		assertThat(Tree.parentError(parentOf, sub.get(0), c.get(7))).isEqualTo(Problem.DEPTH);
		assertThat(Tree.parentError(parentOf, sub.get(0), c.get(6))).isNull();
	}

	@Test
	@Timeout(5)
	void DB_에_이미_있는_고리에서_멈추고_무관한_항목은_문제없다() {
		Map<UUID, UUID> parentOf = new HashMap<>();
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		parentOf.put(a, b);
		parentOf.put(b, a);
		parentOf.put(c, null);
		assertThat(Tree.parentError(parentOf, c, null)).isNull();
		assertThat(Tree.parentError(parentOf, c, a)).isEqualTo(Problem.DEPTH);
	}
}
