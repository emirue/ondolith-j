package dev.ondolithj.mail;

import jakarta.mail.Address;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.UnsupportedEncodingException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.Properties;
import javax.net.SocketFactory;
import javax.net.ssl.SSLSocketFactory;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.smtp.SMTPSenderFailedException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * SMTP 한 통(1-E 스펙 5.1·5.2). 던지지 않는다 — SMTP·소켓 실패는 분류 낱말과 세 자리 코드다.
 * 로그를 남기지 않는다(부르는 쪽이 분류·코드만 남긴다). 예외 메시지·서버 문장은 어디에도 싣지 않는다.
 */
@Component
public class SmtpTransport {

	/** {@code tls} 는 {@code starttls}·{@code tls}·{@code none}. {@code password} 는 연 평문 또는 null. */
	public record Config(String host, int port, String tls, String username, String password, String from,
			String fromName) {

		@Override
		public String toString() {
			return "Config[host=" + host + ", port=" + port + ", tls=" + tls + ", username=" + username + ", from="
					+ from + ", fromName=" + fromName + "]";
		}
	}

	/** 성공 {@code (true, null, null)}, 실패 {@code (false, 분류, 세 자리|null)}. */
	public record Result(boolean sent, String category, String code) {
	}

	/**
	 * 라이브러리는 이 팩토리의 인자 없는 {@code createSocket()} 으로 소켓을 받고 스스로 connect 한다
	 * (Angus 2.0.5 {@code SocketFetcher}). 다른 꼴은 부르지 않는다 — 열어 두면 우리 소켓을 건너뛰는 길이 된다.
	 */
	private static final SocketFactory SOCKETS = new SocketFactory() {

		@Override
		public Socket createSocket() {
			return new Socket();
		}

		@Override
		public Socket createSocket(String host, int port) {
			throw new UnsupportedOperationException();
		}

		@Override
		public Socket createSocket(String host, int port, InetAddress localHost, int localPort) {
			throw new UnsupportedOperationException();
		}

		@Override
		public Socket createSocket(InetAddress host, int port) {
			throw new UnsupportedOperationException();
		}

		@Override
		public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) {
			throw new UnsupportedOperationException();
		}
	};

	private final SSLSocketFactory tls;
	private final Duration connectTimeout;
	private final Duration ioTimeout;
	private final Duration exchangeTimeout;

	public SmtpTransport(SSLSocketFactory tls, Duration connectTimeout, Duration ioTimeout, Duration exchangeTimeout) {
		this.tls = tls;
		this.connectTimeout = connectTimeout;
		this.ioTimeout = ioTimeout;
		this.exchangeTimeout = exchangeTimeout;
	}

	@Autowired
	SmtpTransport(@Value("${ondolithj.mail.connect-timeout:10s}") Duration connect,
			@Value("${ondolithj.mail.io-timeout:30s}") Duration io,
			@Value("${ondolithj.mail.exchange-timeout:30s}") Duration exchange) {
		this((SSLSocketFactory) SSLSocketFactory.getDefault(), connect, io, exchange);
	}

	public Result send(Config c, String to, String subject, String body) {
		// 매번 새 Properties — 시스템 속성·spring.mail.* 를 읽지 않는다. 디버그(mail.debug)는 넣지 않는다
		Properties p = new Properties();
		p.put("mail.smtp.connectiontimeout", Long.toString(connectTimeout.toMillis()));
		p.put("mail.smtp.timeout", Long.toString(ioTimeout.toMillis()));
		p.put("mail.smtp.writetimeout", Long.toString(ioTimeout.toMillis()));
		p.put("mail.smtp.socketFactory", SOCKETS);
		// 기본 true 면 우리 팩토리 쪽 실패 뒤 라이브러리가 new Socket() 으로 다시 접속한다
		p.put("mail.smtp.socketFactory.fallback", "false");
		// 서버(JVM)의 로컬 호스트 이름을 싣지 않는다 — 없으면 EHLO 와 Message-ID 도메인이 모두
		// getLocalHost().getCanonicalHostName() 이다. EHLO 는 localhost, Message-ID 는 발신 도메인(원문과 같다)
		p.put("mail.smtp.localhost", "localhost");
		p.put("mail.from", c.from());
		Session session = Session.getInstance(p);
		session.setDebug(false);
		// N-11: 사용자와 비밀번호가 둘 다 있을 때만 AUTH
		boolean auth = c.username() != null && !c.username().isEmpty() && c.password() != null
				&& !c.password().isEmpty();
		try (Transport t = session.getTransport("smtp")) {
			MimeMessage m = new MimeMessage(session);
			InternetAddress rcpt = new InternetAddress(to);
			String name = c.fromName() == null || c.fromName().isEmpty() ? null : c.fromName();
			m.setFrom(new InternetAddress(c.from(), name, "UTF-8"));
			m.setRecipient(Message.RecipientType.TO, rcpt);
			m.setSubject(subject, "UTF-8");
			m.setText(body, "UTF-8");
			t.connect(c.host(), c.port(), auth ? c.username() : null, auth ? c.password() : null);
			t.sendMessage(m, new Address[] { rcpt });
			return new Result(true, null, null);
		}
		catch (MessagingException | UnsupportedEncodingException e) {
			return failure(e);
		}
	}

	/** 예외 사슬을 따라 분류한다. {@code MessagingException.getCause()} 는 다음 예외를 돌려준다. */
	private static Result failure(Exception e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof AuthenticationFailedException) {
				return fail("auth", 0);
			}
			if (t instanceof SMTPSendFailedException s) {
				return fail("rejected", s.getReturnCode());
			}
			if (t instanceof SMTPAddressFailedException s) {
				return fail("rejected", s.getReturnCode());
			}
			if (t instanceof SMTPSenderFailedException s) {
				return fail("rejected", s.getReturnCode());
			}
			if (t instanceof ConnectException) {
				return fail("refused", 0);
			}
			if (t instanceof SocketTimeoutException) {
				return fail("timeout", 0);
			}
		}
		return fail("other", 0);
	}

	/** 응답 코드는 세 자리 숫자만(스펙 5.1). 서버가 답하지 않았으면(-1) null. */
	private static Result fail(String category, int code) {
		return new Result(false, category, code >= 100 && code <= 999 ? Integer.toString(code) : null);
	}
}
