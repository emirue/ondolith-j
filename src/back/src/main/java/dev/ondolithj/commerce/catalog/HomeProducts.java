package dev.ondolithj.commerce.catalog;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 홈의 신상품(홈 스펙 3절). 상품 목록과 같은 공개 술어·카드 질의(StorefrontController.CARDS)를 그대로 쓴다. 쇼핑몰 모드에서만 부른다. */
public final class HomeProducts {

	/** 목록 카드와 같은 칸이다. */
	public record Card(UUID id, String slug, String name, Long price, boolean priceVaries, boolean soldOut, UUID imageId) {
	}

	private HomeProducts() {
	}

	public static List<Card> newest(JdbcClient jdbc, int limit) {
		String order = " ORDER BY created_at DESC, id";
		return jdbc.sql(StorefrontController.CARDS + order + " LIMIT " + limit + ") s" + order)
			.query((rs, i) -> new Card(rs.getObject("id", UUID.class), rs.getString("slug"), rs.getString("name"),
					rs.getObject("price", Long.class), rs.getBoolean("price_varies"), rs.getBoolean("sold_out"),
					rs.getObject("image_id", UUID.class)))
			.list();
	}
}
