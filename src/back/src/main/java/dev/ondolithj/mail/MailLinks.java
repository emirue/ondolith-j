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
}
