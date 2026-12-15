package dev.ondolithj.ops;

import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.mail.MailLinks;
import io.swagger.v3.oas.annotations.Hidden;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * robots.txt(4-D 스펙 PD-17). 껍데기 체인(ShellSecurity)을 타서 쿠키·세션이 없고 Cache-Control 은 no-store 다. 껍데기(ShellSource)를 쓰지 않아
 * shell-url 이 꺼져도 낸다. 주소 기준은 site-url 의 origin 이다(PD-12) — 요청의 Host·X-Forwarded-* 를 읽지 않는다.
 */
@RestController
@Hidden
class SitemapController {

	private static final String ROBOTS = "User-agent: *\nDisallow: /admin/\nDisallow: /me\nDisallow: /search\n";

	private final MailLinks links;

	SitemapController(MailLinks links) {
		this.links = links;
	}

	@PublicApi
	@GetMapping("/robots.txt")
	ResponseEntity<String> robots() {
		return ResponseEntity.ok()
			.contentType(new MediaType("text", "plain", StandardCharsets.UTF_8))
			.body(ROBOTS + "Sitemap: " + links.link("/sitemap.xml", null) + "\n");
	}
}
