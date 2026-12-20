package dev.ondolithj.ops;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.AuthFixture;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 홈 P-201(홈 스펙 3·5절, shop). 신상품은 상품 목록과 같은 공개 술어이고, cms 의 최근 글은 오지 않는다. */
class HomeShopApiTest {

	static final JsonMapper json = JsonMapper.builder().build();

	static AuthFixture f;

	@BeforeAll
	static void start() throws Exception {
		f = new AuthFixture();
		f.startShop(false);
	}

	@AfterAll
	static void stop() {
		f.close();
	}

	@Test
	void 신상품은_보이는_상품만_최신순_여섯_개이고_글은_비어_있다() throws Exception {
		f.sql("INSERT INTO products (slug, name, base_price, is_visible, created_at) "
				+ "SELECT 'hs-' || g, '신상품' || g, 1000 * g, true, now() - g * interval '1 minute' FROM generate_series(1, 7) g");
		f.sql("INSERT INTO products (slug, name, base_price, is_visible) VALUES ('hs-hidden', '숨긴 상품', 1, false)");
		f.sql("INSERT INTO product_variants (product_id, option_values, stock) SELECT id, '{}'::jsonb, 3 FROM products");
		JsonNode h = json.readTree(f.http().get("/api/home").body());
		List<String> slugs = new ArrayList<>();
		h.get("products").forEach(p -> slugs.add(p.get("slug").asString()));
		assertThat(slugs).containsExactly("hs-1", "hs-2", "hs-3", "hs-4", "hs-5", "hs-6");
		JsonNode first = h.get("products").get(0);
		assertThat(first.get("name").asString()).isEqualTo("신상품1");
		assertThat(first.get("price").asLong()).isEqualTo(1000);
		assertThat(first.get("sold_out").asBoolean()).isFalse();
		assertThat(h.get("posts")).isEmpty();
		assertThat(h.get("page").isNull()).isTrue();
	}
}
