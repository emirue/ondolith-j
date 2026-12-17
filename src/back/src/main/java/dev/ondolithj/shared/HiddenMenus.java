package dev.ondolithj.shared;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.stream.Stream;

/**
 * 관리자 메뉴 숨김(FR-720, 6-A). 키는 SPA 관리자 화면 표(ADMIN_SCREENS)의 path 이고 저장값은 쉼표로 이은 키다.
 * 숨김은 편의다 — 메뉴에서만 빠지고 화면은 주소로 열린다. 고정 화면(대시보드·사이트 설정·역할·약관·결제 설정)은 어느 표에도 없어
 * 고를 수 없고 저장값에 있어도 숨지 않는다. 커머스 항목은 shop 에서만 고르고, cms 로 저장해도 남아 shop 으로 돌아오면 다시 숨는다.
 */
public final class HiddenMenus {

	public static final String KEY = "admin.hidden_menus";

	static final List<String> CORE = List.of("seo", "mail", "oplog", "system", "backup", "storage", "social", "users", "user-fields", "pages", "boards", "posts",
			"comments", "attachments", "menus", "themes");

	static final List<String> COMMERCE = List.of("shop/orders", "shop/payments", "shop/webhooks", "shop/policy",
			"shop/products", "shop/stock", "shop/categories");

	private HiddenMenus() {
	}

	/** 이 모드에서 고를 수 있는 키. cms(주문이 남은 cms 포함)는 코어만이다. */
	public static List<String> choices(SiteMode mode) {
		return mode == SiteMode.SHOP ? Stream.concat(CORE.stream(), COMMERCE.stream()).toList() : CORE;
	}

	/** 저장값 가운데 이 모드에서 숨는 키(고를 수 있는 것만, 고르는 차례). */
	public static List<String> hidden(String stored, SiteMode mode) {
		List<String> saved = parse(stored);
		return choices(mode).stream().filter(saved::contains).toList();
	}

	/** 저장할 값: 고른 키에 이 모드에서 고를 수 없는 저장된 커머스 키를 더한다(고르는 차례 뒤에 커머스 차례). picked 는 choices 안이어야 한다. */
	public static String merge(String stored, Collection<String> picked, SiteMode mode) {
		List<String> choices = choices(mode);
		List<String> saved = parse(stored);
		List<String> out = new ArrayList<>(choices.stream().filter(picked::contains).toList());
		COMMERCE.stream().filter(k -> !choices.contains(k) && saved.contains(k)).forEach(out::add);
		return String.join(",", out);
	}

	private static List<String> parse(String stored) {
		return stored == null || stored.isEmpty() ? List.of() : Arrays.asList(stored.split(","));
	}
}
