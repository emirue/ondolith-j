package dev.ondolithj.mail;

import jakarta.mail.Address;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.ConnectException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.net.SocketFactory;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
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
		// 손으로 넣은 DB 값도 여기를 지난다. 실행기를 만들기 전에 돌아간다
		if (!envelopeSafe(c.from()) || !envelopeSafe(to)) {
			return fail("other", 0);
		}
		Exchange x = new Exchange(c);
		// 매번 새 Properties — 시스템 속성·spring.mail.* 를 읽지 않는다. 디버그(mail.debug)는 넣지 않는다
		Properties p = new Properties();
		p.put("mail.smtp.connectiontimeout", Long.toString(connectTimeout.toMillis()));
		p.put("mail.smtp.timeout", Long.toString(ioTimeout.toMillis()));
		p.put("mail.smtp.writetimeout", Long.toString(ioTimeout.toMillis()));
		p.put("mail.smtp.socketFactory", x);
		// 기본 true 면 우리 팩토리 쪽 실패 뒤 라이브러리가 new Socket() 으로 다시 접속한다
		p.put("mail.smtp.socketFactory.fallback", "false");
		// 발송마다의 실행기(데몬 스레드 하나)를 교환 마감과 라이브러리의 쓰기 시한이 함께 쓰고, 발송이 끝나면 닫는다.
		// 쓰기 시한 실행기를 라이브러리가 만들면 비데몬 스레드이고 starttls 마감 경로에서 닫히지 않는다 — 층 SSL 소켓의
		// close 가 이미 닫힌 소켓의 getSoTimeout 에서 실패해 WriteTimeoutSocket.close 에 닿지 않는다(JDK 25
		// SSLSocketImpl.closeSocket). 빈 수준 실행기가 없어 컨텍스트 종료 때 닫을 것이 없다
		ScheduledExecutorService timer = Executors
			.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("smtp-timer").factory());
		p.put("mail.smtp.executor.writetimeout", timer);
		if (!"none".equals(c.tls()) && !"tls".equals(c.tls())) {
			// starttls(모르는 값도 이쪽): 서버가 STARTTLS 를 내놓지 않으면 중단한다 — 평문으로 AUTH·MAIL·DATA 를 보내지 않는다.
			// 승격은 라이브러리가 ssl.socketFactory(주입 팩토리)로 감싸고 이름을 검증한다. 기본값(true)에 기대지 않고 적는다
			p.put("mail.smtp.starttls.enable", "true");
			p.put("mail.smtp.starttls.required", "true");
			p.put("mail.smtp.ssl.socketFactory", tls);
			p.put("mail.smtp.ssl.checkserveridentity", "true");
		}
		// 서버(JVM)의 로컬 호스트 이름을 싣지 않는다 — 없으면 EHLO 와 Message-ID 도메인이 모두
		// getLocalHost().getCanonicalHostName() 이다. EHLO 는 localhost, Message-ID 는 발신 도메인(원문과 같다)
		p.put("mail.smtp.localhost", "localhost");
		p.put("mail.from", c.from());
		Session session = Session.getInstance(p);
		session.setDebug(false);
		// N-11: 사용자와 비밀번호가 둘 다 있을 때만 AUTH
		boolean auth = c.username() != null && !c.username().isEmpty() && c.password() != null
				&& !c.password().isEmpty();
		// 교환 전체 마감(5.1): 조작마다의 시한은 바이트가 조금씩 오면 풀린다. 마감이 오면 우리 소켓을 닫아 막힌 읽기·쓰기를 끝낸다
		timer.schedule(x::expire, exchangeTimeout.toMillis(), TimeUnit.MILLISECONDS);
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
			// 마감이 닫은 소켓의 예외는 SocketException·SSLException 등 무엇이든 될 수 있다 — 사슬보다 먼저 본다
			return x.expired() ? fail("timeout", 0) : failure(e);
		}
		finally {
			timer.shutdownNow();
		}
	}

	/**
	 * 봉투(MAIL FROM·RCPT TO)에 실을 수 있는 주소 — 출력 가능한 ASCII(0x21~0x7E)만. 라이브러리는 봉투에 글자의 하위 바이트만
	 * 쓴다(U+2028 은 {@code (}, U+010D U+010A 는 CR LF) — 헤더와 다른 주소가 된다. A-205 저장의 발신 주소 검사도 이것을 쓴다.
	 * ponytail: SMTPUTF8·국제화 도메인은 받지 않는다(도메인은 xn-- 꼴로 넣는다). 필요해지면 서버 광고를 보고 싣는다.
	 */
	static boolean envelopeSafe(String address) {
		return address.chars().allMatch(ch -> ch >= 0x21 && ch <= 0x7E);
	}

	/** 예외 사슬을 따라 분류한다. {@code MessagingException.getCause()} 는 다음 예외를 돌려준다. */
	private static Result failure(Exception e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof Blocked) {
				return fail("blocked", 0);
			}
			// 핸드셰이크 실패·이름 불일치·신뢰 실패
			if (t instanceof SSLException) {
				return fail("tls", 0);
			}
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
		// STARTTLS 미광고 + required 는 전용 예외 타입 없이 맨 MessagingException 이다(Angus 2.0.5
		// SMTPTransport.protocolConnect 의 "STARTTLS is required but host does not support STARTTLS").
		// 라이브러리를 올릴 때 이 문장 조각이 그대로인지 본다 — 바뀌면 이 실패가 other 로 떨어진다
		if (e.getMessage() != null && e.getMessage().startsWith("STARTTLS is required")) {
			return fail("tls", 0);
		}
		return fail("other", 0);
	}

	/** 응답 코드는 세 자리 숫자만(스펙 5.1). 서버가 답하지 않았으면(-1) null. */
	private static Result fail(String category, int code) {
		return new Result(false, category, code >= 100 && code <= 999 ? Integer.toString(code) : null);
	}

	/**
	 * 한 발송의 소켓 팩토리. 라이브러리는 인자 없는 {@code createSocket()} 으로 소켓을 받고 스스로 connect 한다
	 * (Angus 2.0.5 {@code SocketFetcher}). 다른 꼴은 부르지 않는다 — 열어 두면 우리 소켓을 건너뛰는 길이 된다.
	 * 만든 소켓을 기억해 교환 마감에 닫는다.
	 */
	private final class Exchange extends SocketFactory {

		private final Config c;
		private Socket socket;
		private boolean expired;

		Exchange(Config c) {
			this.c = c;
		}

		@Override
		public synchronized Socket createSocket() throws SocketTimeoutException {
			if (expired) {
				throw new SocketTimeoutException();
			}
			socket = "tls".equals(c.tls()) ? new TlsOnConnect(c.host(), c.port()) : new Guarded();
			return socket;
		}

		/** 플래그를 먼저 세운다 — 닫힌 소켓의 예외를 받는 쪽이 마감인지 안다. 닫는 것은 맨 TCP 소켓이다. */
		synchronized void expire() {
			expired = true;
			if (socket != null) {
				try {
					socket.close();
				}
				catch (IOException ignored) {
					// 닫기 실패는 분류에 영향이 없다
				}
			}
		}

		synchronized boolean expired() {
			return expired;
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
	}

	/** 169.254.0.0/16 으로 가는 접속을 막은 표식(분류 {@code blocked}). */
	private static final class Blocked extends IOException {
	}

	/**
	 * 접속 직전 판정(1-E 스펙 5.1). 라이브러리가 이름을 한 번 풀어 넘긴 주소가 169.254.0.0/16 이면 접속하지 않는다. 판정한 그
	 * 주소로 접속하고 다시 풀지 않는다(판정 주소 = 접속 주소). 세 모드 모두 이 소켓을 지난다. 사설·루프백은 막지 않는다.
	 * ponytail: IPv6 메타데이터 주소(예 fd00:ec2::254)는 막지 않는다(원문 규칙은 169.254 만, 스펙 21절). IPv6 메타데이터를 켠
	 * 설치처를 받을 때 여기에 더한다.
	 */
	private static class Guarded extends Socket {

		@Override
		public void connect(SocketAddress endpoint, int timeout) throws IOException {
			// IPv4 사상 IPv6(::ffff:a.b.c.d)는 리터럴이면 JDK 가 Inet4Address 로 접지만 해석기가 준 Inet6Address 는 그대로 오고
			// IPv4 로 접속된다 — 바이트로 다시 만들어 접는다. 못 푼 이름(주소 null)은 super.connect 가 실패시킨다
			if (endpoint instanceof InetSocketAddress a && a.getAddress() != null
					&& InetAddress.getByAddress(a.getAddress().getAddress()) instanceof Inet4Address v4
					&& v4.isLinkLocalAddress()) {
				throw new Blocked();
			}
			super.connect(endpoint, timeout);
		}
	}

	/**
	 * {@code tls} 모드: 라이브러리의 SSL 갈래로 보내지 않는다 — 그 갈래는 우리 팩토리의 {@code createSocket()} 을
	 * 건너뛰고(접속 판정이 빠진다) 감쌀 때 주입한 팩토리 대신 {@code SSLSocketFactory.getDefault()} 를 쓴다. 그래서 접속한
	 * 바로 뒤 이 소켓 위에 주입 팩토리로 TLS 를 씌우고 이름을 검증한다. 스트림은 TLS 쪽을 준다.
	 * <p>
	 * {@code close()} 는 덮지 않는다: TLS 층의 close 는 autoClose 로 이 소켓(맨 TCP)을 닫으러 오고, 마감 타이머는 다른
	 * 스레드에서 맨 소켓을 닫아야 막힌 읽기가 풀린다. 우리가 TLS 층을 닫지 않으니 재진입이 없다.
	 * ponytail: 끝에 close_notify 를 보내지 않는다(SMTP 는 QUIT/221 로 끝을 알린다). 필요해지면 재진입을 막는 close 를 둔다.
	 */
	private final class TlsOnConnect extends Guarded {

		private final String host;
		private final int port;
		private volatile SSLSocket tlsLayer;

		TlsOnConnect(String host, int port) {
			this.host = host;
			this.port = port;
		}

		@Override
		public void connect(SocketAddress endpoint, int timeout) throws IOException {
			// 판정(Guarded) 뒤 접속
			super.connect(endpoint, timeout);
			try {
				// 층 소켓은 만들 때 이 소켓의 스트림을 잡는다 — 그때 tlsLayer 가 비어 있어야 맨 스트림을 준다
				SSLSocket s = (SSLSocket) tls.createSocket(this, host, port, true);
				// 이름은 설정의 호스트로 검증한다(접속 주소가 아니다)
				SSLParameters params = s.getSSLParameters();
				params.setEndpointIdentificationAlgorithm("HTTPS");
				s.setSSLParameters(params);
				s.startHandshake();
				tlsLayer = s;
			}
			catch (IOException | RuntimeException e) {
				close();
				throw e;
			}
		}

		@Override
		public InputStream getInputStream() throws IOException {
			SSLSocket s = tlsLayer;
			return s == null ? super.getInputStream() : s.getInputStream();
		}

		@Override
		public OutputStream getOutputStream() throws IOException {
			SSLSocket s = tlsLayer;
			return s == null ? super.getOutputStream() : s.getOutputStream();
		}
	}
}
