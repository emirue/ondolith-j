package dev.ondolithj.mail;

import java.net.URI;
import java.net.URISyntaxException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 메일 링크의 기준 주소(스펙 3.2). 요청 객체를 받지 않는다 — Host·X-Forwarded-* 를 읽지 않는다. */
@Component
public class MailLinks {

	private final URI base;

	MailLinks(@Value("${ondolithj.site-url}") String siteUrl) {
		URI u = URI.create(siteUrl);
		try {
			// scheme·host·port 만. 경로·쿼리·조각·user@ 는 버린다. 여러 인자 생성자가 IPv6 대괄호를 맞춘다
			this.base = new URI(u.getScheme(), null, u.getHost(), u.getPort(), null, null, null);
		}
		catch (URISyntaxException e) {
			throw new IllegalArgumentException("site.url 이 올바르지 않습니다", e);
		}
	}

	public URI base() {
		return base;
	}

	/** 기준 주소 + 경로 + 조각(null 이면 {@code #} 없음). 이어 붙이지 않고 여러 인자 생성자로 만든다(3.2). */
	public URI link(String path, String fragment) {
		try {
			return new URI(base.getScheme(), null, base.getHost(), base.getPort(), path, null, fragment);
		}
		catch (URISyntaxException e) {
			throw new IllegalArgumentException("메일 링크를 만들 수 없습니다", e);
		}
	}
}
