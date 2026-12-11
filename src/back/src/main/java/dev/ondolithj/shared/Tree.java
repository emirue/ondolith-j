package dev.ondolithj.shared;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 자기 참조 트리의 상위 지정 판정(1-C4 메뉴에서 옮김 — 3-A1 스펙 A1-10). 메뉴·카테고리가 같이 쓰고 문구는 부르는 쪽이 정한다. */
public final class Tree {

	/** 깊이 상한. 뿌리가 1단계다. */
	public static final int MAX_DEPTH = 10;

	public enum Problem {
		CYCLE, DEPTH
	}

	private Tree() {
	}

	/**
	 * 새 부모 아래로 두어도 되는지 본다(1-C4 스펙 4.3 의 4~6). 문제 또는 null. id 는 추가면 null. 바꾸는 항목 주변만 본다 — DB 를
	 * 직접 고쳐 생긴 순환이 다른 항목의 쓰기를 막지 않게 방문 집합으로 끊는다.
	 */
	public static Problem parentError(Map<UUID, UUID> parentOf, UUID id, UUID parentId) {
		int d = 0; // 새 부모의 깊이(부모가 없으면 0)
		Set<UUID> seen = new HashSet<>();
		for (UUID p = parentId; p != null; p = parentOf.get(p)) {
			if (p.equals(id)) {
				return Problem.CYCLE;
			}
			if (!seen.add(p) || ++d > MAX_DEPTH) {
				return Problem.DEPTH;
			}
		}
		int h = 1; // 대상의 서브트리 높이 — 추가는 새 잎 하나
		if (id != null) {
			Map<UUID, List<UUID>> kids = new HashMap<>();
			parentOf.forEach((c, p) -> {
				if (p != null) {
					kids.computeIfAbsent(p, k -> new ArrayList<>()).add(c);
				}
			});
			h = 0;
			Set<UUID> below = new HashSet<>(Set.of(id));
			for (List<UUID> level = List.of(id); !level.isEmpty(); h++) {
				List<UUID> next = new ArrayList<>();
				for (UUID n : level) {
					for (UUID k : kids.getOrDefault(n, List.of())) {
						if (below.add(k)) {
							next.add(k);
						}
					}
				}
				level = next;
			}
		}
		return d + h > MAX_DEPTH ? Problem.DEPTH : null;
	}
}
