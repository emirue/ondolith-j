package dev.ondolithj.ops;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.auth.AuthFixture;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 홈 P-201(홈 스펙 3절, shop). 최근 글은 cms 의 구역이라 shop 은 비고, 소개 페이지는 그대로 온다. 신상품은 프런트가 상품 목록 API 로 그린다. */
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
	void shop_은_글_구역이_비고_소개_페이지는_온다() throws Exception {
		f.sql("INSERT INTO boards (slug, name) VALUES ('hs-news', '공지')");
		f.sql("INSERT INTO role_permissions (role_id, permission_id, board_id) SELECT r.id, p.id, b.id FROM roles r, permissions p, boards b "
				+ "WHERE r.key = 'anonymous' AND p.key = 'post.read' AND b.slug = 'hs-news'");
		UUID author = f.user("hs@ondolith.test");
		f.sql("INSERT INTO posts (board_id, author_id, title, body, body_html) SELECT id, ?, '공개 글', 'b', '<p>b</p>' FROM boards WHERE slug = 'hs-news'", author);
		f.sql("INSERT INTO pages (slug, title, body_html, status) VALUES ('intro', '소개', '<p>a</p>', 'published')");
		f.sql("INSERT INTO settings (key, value) VALUES ('site.home_page', 'intro')");
		JsonNode h = json.readTree(f.http().get("/api/home").body());
		assertThat(h.get("posts")).isEmpty();
		assertThat(h.get("page").get("slug").asString()).isEqualTo("intro");
		assertThat(h.has("products")).isFalse();
	}
}
