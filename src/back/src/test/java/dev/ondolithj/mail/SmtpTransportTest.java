package dev.ondolithj.mail;

import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;

import dev.ondolithj.mail.FakeSmtp.Cert;
import dev.ondolithj.mail.SmtpTransport.Config;
import dev.ondolithj.mail.SmtpTransport.Result;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayInputStream;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class SmtpTransportTest {

	static final AtomicInteger SEQ = new AtomicInteger();
	static final String FROM = "noreply@ondolith.test";

	private final SmtpTransport transport = new SmtpTransport(FakeSmtp.trusting(), Duration.ofSeconds(2),
			Duration.ofSeconds(2), Duration.ofSeconds(3));

	@BeforeEach
	void 해석기_초기화() {
		TestResolver.reset();
	}

	private static String to() {
		return "smtp" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	private static Config none(int port, String user, String pass) {
		return new Config("127.0.0.1", port, "none", user, pass, FROM, "");
	}

	private static Config mode(String tls, int port) {
		return new Config("127.0.0.1", port, tls, null, null, FROM, "");
	}

	@Test
	void 보낸_메일은_text_plain_UTF_8_한_파트이고_RCPT_는_하나_제목과_발신_이름은_디코딩하면_같다() throws Exception {
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script())) {
			String to = to();
			Config c = new Config("127.0.0.1", smtp.port(), "none", null, null, FROM, "보내는 곳");

			assertThat(transport.send(c, to, "[시험 사이트] 제목", "첫 줄\n둘째 줄")).isEqualTo(new Result(true, null, null));

			FakeSmtp.Received got = smtp.await(to, Duration.ofSeconds(5));
			assertThat(got.rcpts()).containsExactly(to);
			MimeMessage m = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(got.raw()));
			assertThat(m.getContentType().toLowerCase(Locale.ROOT)).startsWith("text/plain; charset=utf-8");
			assertThat(m.getContent()).isInstanceOf(String.class);
			assertThat(((String) m.getContent()).replace("\r\n", "\n")).isEqualTo("첫 줄\n둘째 줄");
			assertThat(m.getSubject()).isEqualTo("[시험 사이트] 제목");
			assertThat(m.getFrom()).hasSize(1);
			InternetAddress from = (InternetAddress) m.getFrom()[0];
			assertThat(from.getAddress()).isEqualTo(FROM);
			assertThat(from.getPersonal()).isEqualTo("보내는 곳");
			assertThat(m.getHeader("To")).hasSize(1);

			// EHLO 인자와 Message-ID 에 서버(JVM)의 로컬 호스트 이름을 싣지 않는다. 라이브러리 기본값은 둘 다
			// getLocalHost().getCanonicalHostName() 이라 기계마다 다르다 — 이름과 견주지 않고 값으로 고정한다
			assertThat(smtp.commands()).filteredOn(l -> l.startsWith("EHLO")).containsOnly("EHLO localhost");
			assertThat(m.getHeader("Message-ID")).singleElement(as(STRING)).endsWith("@ondolith.test>");
		}
	}

	@Test
	void 실패_분류와_코드() throws Exception {
		List<Result> all = new ArrayList<>();
		int closed;
		try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			closed = s.getLocalPort();
		}
		Result refused = transport.send(none(closed, null, null), to(), "제목", "본문");
		assertThat(refused).isEqualTo(new Result(false, "refused", null));
		all.add(refused);

		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().auth("smtp-user", "smtp-pass-9f3a"))) {
			Result r = transport.send(none(smtp.port(), "smtp-user", "wrong-pass-0000"), to(), "제목", "본문");
			assertThat(r).isEqualTo(new Result(false, "auth", null));
			all.add(r);
		}
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script()
			.reply("RCPT", "550 5.1.1 <someone@example.test>: Recipient address rejected"))) {
			Result r = transport.send(none(smtp.port(), null, null), to(), "제목", "본문");
			assertThat(r).isEqualTo(new Result(false, "rejected", "550"));
			all.add(r);
		}
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().reply("MAIL", "553 5.1.8 Sender rejected"))) {
			Result r = transport.send(none(smtp.port(), null, null), to(), "제목", "본문");
			assertThat(r).isEqualTo(new Result(false, "rejected", "553"));
			all.add(r);
		}
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().reply(".", "554 5.7.1 Message rejected"))) {
			Result r = transport.send(none(smtp.port(), null, null), to(), "제목", "본문");
			assertThat(r).isEqualTo(new Result(false, "rejected", "554"));
			all.add(r);
		}
		assertThat(all).allSatisfy(r -> assertThat(r.toString()).doesNotContain("someone@example.test")
			.doesNotContain("Recipient address"));
	}

	@Test
	void 발신_이름과_제목의_CR_LF_는_헤더를_만들지_못하고_발신_주소의_CR_LF_는_던지지_않고_실패() throws Exception {
		// ASCII 로만 — 한글은 인코딩된 낱말로 바뀌어 CR·LF 가 그대로 남는지를 가린다
		String inject = "\r\nBcc: someone@example.test";
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script())) {
			String to = to();
			Config c = new Config("127.0.0.1", smtp.port(), "none", null, null, FROM, "Name" + inject);
			assertThat(transport.send(c, to, "Subj" + inject, "본문").sent()).isTrue();

			FakeSmtp.Received got = smtp.await(to, Duration.ofSeconds(5));
			assertThat(got.rcpts()).containsExactly(to);
			MimeMessage m = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(got.raw()));
			assertThat(m.getHeader("Bcc")).isNull();
			String head = new String(got.raw(), StandardCharsets.ISO_8859_1).split("\r\n\r\n", 2)[0];
			assertThat(head.split("\r\n")).noneMatch(l -> l.toLowerCase(Locale.ROOT).startsWith("bcc:"));
		}
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script())) {
			Config c = new Config("127.0.0.1", smtp.port(), "none", null, null, FROM + inject, "");
			assertThat(transport.send(c, to(), "제목", "본문")).isEqualTo(new Result(false, "other", null));
			assertThat(smtp.commands()).noneMatch(l -> l.contains("someone@example.test"));
		}
	}

	/**
	 * 1-E1 최종 검토 I-1: 봉투(MAIL FROM·RCPT TO)에는 글자의 하위 바이트만 나간다 — U+2028 은 {@code (}, U+0161 은
	 * {@code a}, {@code čĊ} 는 CR·LF 가 되어 헤더와 다른 주소가 된다. 손으로 넣은 DB 값도 이 함수를 지나므로 여기서 접속
	 * 전에 끊는다. 글자는 로컬 부분 가운데에 넣는다.
	 */
	@Test
	void 봉투_주소에_출력_가능한_ASCII_밖의_글자가_있으면_접속하지_않고_other() throws Exception {
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script())) {
			Map<String, Result> got = new LinkedHashMap<>();
			for (String bad : List.of(" ", "\u0085", "š", " ", "čĊ")) {
				String addr = "a" + bad + "b@ondolith.test";
				String key = String.format("U+%04X", (int) bad.charAt(0));
				got.put("from " + key, transport.send(new Config("127.0.0.1", smtp.port(), "none", null, null, addr, ""),
						to(), "제목", "본문"));
				got.put("to " + key, transport.send(none(smtp.port(), null, null), addr, "제목", "본문"));
			}
			assertThat(got).hasSize(10)
				.allSatisfy((k, r) -> assertThat(r).as(k).isEqualTo(new Result(false, "other", null)));
			assertThat(smtp.connections()).as("접속 전에 끊는다").isZero();

			String to = "c+d@ondolith.test";
			Config c = new Config("127.0.0.1", smtp.port(), "none", null, null, "a+b@ondolith.test", "");
			assertThat(transport.send(c, to, "제목", "본문")).isEqualTo(new Result(true, null, null));
			assertThat(smtp.await(to, Duration.ofSeconds(5)).rcpts()).containsExactly(to);
			assertThat(smtp.commands()).anyMatch(l -> l.startsWith("MAIL FROM:<a+b@ondolith.test>"));
			assertThat(smtp.connections()).isEqualTo(1);
		}
	}

	@Test
	void 사용자만_있고_비밀번호가_없으면_AUTH_를_보내지_않는다() throws Exception {
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().auth("smtp-user", "smtp-pass-9f3a"))) {
			assertThat(transport.send(none(smtp.port(), "smtp-user", null), to(), "제목", "본문").sent()).isTrue();
			assertThat(smtp.commands()).noneMatch(l -> l.startsWith("AUTH"));
		}
	}

	@Test
	void 디버그_출력이_없다(CapturedOutput out) throws Exception {
		System.setProperty("mail.debug", "true");
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script())) {
			assertThat(transport.send(none(smtp.port(), null, null), to(), "제목", "본문").sent()).isTrue();
		}
		finally {
			System.clearProperty("mail.debug");
		}
		assertThat(out.getAll()).doesNotContain("EHLO").doesNotContain("MAIL FROM").doesNotContain("DEBUG");
	}

	@Test
	void Config_의_toString_은_비밀번호를_가린다() {
		Config c = new Config("smtp.ondolith.test", 587, "starttls", "smtp-user", "smtp-pass-9f3a", FROM, "");
		assertThat(c.toString()).doesNotContain("smtp-pass-9f3a");
	}

	@Test
	void STARTTLS_를_광고하지_않으면_중단하고_AUTH_MAIL_DATA_를_보내지_않는다() throws Exception {
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().auth("smtp-user", "smtp-pass-9f3a"))) {
			Config c = new Config("127.0.0.1", smtp.port(), "starttls", "smtp-user", "smtp-pass-9f3a", FROM, "");
			assertThat(transport.send(c, to(), "제목", "본문")).isEqualTo(new Result(false, "tls", null));
			assertThat(smtp.commands()).startsWith("EHLO localhost")
				.noneMatch(l -> l.startsWith("AUTH") || l.startsWith("MAIL") || l.startsWith("RCPT")
						|| l.startsWith("DATA"));
		}
	}

	@Test
	void 모르는_tls_값은_starttls_로_다뤄_STARTTLS_가_없으면_평문으로_보내지_않고_tls() throws Exception {
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script())) {
			Config c = new Config("127.0.0.1", smtp.port(), "bogus", null, null, FROM, "");
			assertThat(transport.send(c, to(), "제목", "본문")).isEqualTo(new Result(false, "tls", null));
			assertThat(smtp.commands()).startsWith("EHLO localhost")
				.noneMatch(l -> l.startsWith("AUTH") || l.startsWith("MAIL") || l.startsWith("RCPT")
						|| l.startsWith("DATA"));
		}
	}

	@Test
	void 인증서_이름이_맞으면_성공_틀리면_tls_실패_tls_와_starttls_각각() throws Exception {
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().implicitTls(Cert.IP))) {
			assertThat(transport.send(mode("tls", smtp.port()), to(), "제목", "본문")).isEqualTo(new Result(true, null, null));
		}
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().implicitTls(Cert.OTHER))) {
			assertThat(transport.send(mode("tls", smtp.port()), to(), "제목", "본문"))
				.isEqualTo(new Result(false, "tls", null));
			assertThat(smtp.commands()).isEmpty();
		}
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().starttls(Cert.IP))) {
			assertThat(transport.send(mode("starttls", smtp.port()), to(), "제목", "본문"))
				.isEqualTo(new Result(true, null, null));
			// 승격이 MAIL 앞에서 일어났다
			assertThat(smtp.commands()).startsWith("EHLO localhost", "STARTTLS");
		}
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().starttls(Cert.OTHER))) {
			assertThat(transport.send(mode("starttls", smtp.port()), to(), "제목", "본문"))
				.isEqualTo(new Result(false, "tls", null));
			assertThat(smtp.commands()).noneMatch(l -> l.startsWith("MAIL"));
		}
	}

	@Test
	void 신뢰_밖_인증서는_tls() throws Exception {
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().implicitTls(Cert.UNTRUSTED))) {
			assertThat(transport.send(mode("tls", smtp.port()), to(), "제목", "본문"))
				.isEqualTo(new Result(false, "tls", null));
		}
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().starttls(Cert.UNTRUSTED))) {
			assertThat(transport.send(mode("starttls", smtp.port()), to(), "제목", "본문"))
				.isEqualTo(new Result(false, "tls", null));
			assertThat(smtp.commands()).noneMatch(l -> l.startsWith("MAIL"));
		}
	}

	@Test
	void DATA_뒤_한_바이트씩_흘리면_교환_마감에서_끊고_timeout() throws Exception {
		// 조작 시한(2초)은 바이트마다 풀려 걸리지 않는다. 가짜는 바깥에서 닫는다 — 마감이 없으면 막힌 발송이 풀린다
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().trickleAfterData(Duration.ofMillis(500)))) {
			Result r = assertTimeoutPreemptively(Duration.ofSeconds(15),
					() -> transport.send(none(smtp.port(), null, null), to(), "제목", "본문"));
			assertThat(r).isEqualTo(new Result(false, "timeout", null));
		}
	}

	/**
	 * 계획 해석 1: DATA 끝의 2xx 를 받으면 메일은 받아졌다 — 그 뒤 QUIT 이 막혀 조작 시한이나 교환 마감에 걸려도 sent 다(재시도가
	 * 같은 메일을 다시 보내지 않게). 두 줄: 조작 시한 먼저(io 1초·마감 5초), 교환 마감 먼저(io 5초·마감 1초).
	 */
	@Test
	void 메일이_받아진_뒤_QUIT_에_답하지_않아도_sent_이고_한_통이다() throws Exception {
		Map<String, Result> got = new LinkedHashMap<>();
		for (Duration[] t : List.of(new Duration[] { Duration.ofSeconds(1), Duration.ofSeconds(5) },
				new Duration[] { Duration.ofSeconds(5), Duration.ofSeconds(1) })) {
			SmtpTransport tr = new SmtpTransport(FakeSmtp.trusting(), Duration.ofSeconds(2), t[0], t[1]);
			try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().silentQuit())) {
				String to = to();
				got.put("io " + t[0] + " 마감 " + t[1], assertTimeoutPreemptively(Duration.ofSeconds(15),
						() -> tr.send(none(smtp.port(), null, null), to, "제목", "본문")));
				assertThat(smtp.await(to, Duration.ofSeconds(5)).rcpts()).containsExactly(to);
				assertThat(smtp.commands()).filteredOn("DATA"::equals).hasSize(1);
				assertThat(smtp.commands()).last().isEqualTo("QUIT");
			}
		}
		assertThat(got).containsExactly(Map.entry("io PT1S 마감 PT5S", new Result(true, null, null)),
				Map.entry("io PT5S 마감 PT1S", new Result(true, null, null)));
	}

	/** 1-E 스펙 13.1: 인사(220) 전에 멈춘 가짜는 풀기 전에는 받지 못하고, 풀면 받는다. 받은 메일의 디코딩 도우미도 본다. */
	@Test
	void 인사_전_멈춤이면_풀기_전에는_받지_못하고_풀면_받는다() throws Exception {
		SmtpTransport tr = new SmtpTransport(FakeSmtp.trusting(), Duration.ofSeconds(2), Duration.ofSeconds(10),
				Duration.ofSeconds(20));
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script().holdGreeting())) {
			String to = to();
			// 끝 줄 바꿈까지 — 없으면 QP 본문에 SMTP 가 붙인 줄 끝이 남는다(Received.text)
			String body = "안내 문장\nhttps://site.ondolith.test/password/new#token-not-real\n끝 줄 https://other.ondolith.test\n";
			AtomicReference<Result> sent = new AtomicReference<>();
			Thread sender = Thread.ofPlatform()
				.daemon()
				.start(() -> sent.set(tr.send(none(smtp.port(), null, null), to, "제목", body)));
			long end = System.nanoTime() + Duration.ofSeconds(5).toNanos();
			while (smtp.connections() < 1) {
				assertThat(System.nanoTime()).as("5초 안에 접속하지 않았다").isLessThan(end);
				Thread.sleep(20);
			}
			assertThatThrownBy(() -> smtp.await(to, Duration.ofSeconds(1))).isInstanceOf(AssertionError.class);

			smtp.release();
			FakeSmtp.Received got = smtp.await(to, Duration.ofSeconds(5));
			sender.join(5_000);
			assertThat(sent.get()).isEqualTo(new Result(true, null, null));
			assertThat(got.text()).isEqualTo(body);
			assertThat(got.firstLink()).isEqualTo("https://site.ondolith.test/password/new#token-not-real");
		}
	}

	/**
	 * 169.254 로 가는 호스트 넷(해석기 이름 둘·리터럴 둘)을 세 모드로 받는 쪽 가짜의 포트에 보낸다. 결과와 해석기 이름의 조회
	 * 증가분을 모은다. 리터럴 ::ffff: 꼴은 JDK 가 Inet4Address 로 접지만, 해석기가 준 IPv4 사상 Inet6Address 는 그대로 오고
	 * IPv4 로 접속된다.
	 */
	private void sendTo169(int port, String user, String pass, Map<String, Result> got, Map<String, Integer> looked)
			throws Exception {
		TestResolver.answer("meta.ondolith.test", InetAddress.getByName("169.254.169.254"));
		byte[] mapped = { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xff, (byte) 0xff, (byte) 169, (byte) 254, (byte) 169,
				(byte) 254 };
		TestResolver.answer("meta6.ondolith.test", Inet6Address.getByAddress(null, mapped, -1));
		for (String tls : List.of("none", "starttls", "tls")) {
			for (String host : List.of("meta.ondolith.test", "meta6.ondolith.test", "169.254.169.254",
					"::ffff:169.254.169.254")) {
				int before = TestResolver.lookups(host);
				got.put(tls + " " + host, transport.send(new Config(host, port, tls, user, pass, FROM, ""), to(), "제목", "본문"));
				if (host.endsWith(".test")) {
					looked.put(tls + " " + host, TestResolver.lookups(host) - before);
				}
			}
		}
	}

	@Test
	void 주소_169_254_는_세_모드_모두_blocked_이고_접속하지_않는다() throws Exception {
		// 사용자·비밀번호가 둘 다 있는 설정 — 이 경로의 이름 조회는 접속 조회(SocketFetcher) 하나뿐이다
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script())) {
			Map<String, Result> got = new LinkedHashMap<>();
			Map<String, Integer> looked = new LinkedHashMap<>();
			sendTo169(smtp.port(), "smtp-user", "smtp-pass-9f3a", got, looked);

			// 발송마다 이름을 한 번 풀고, 그 주소가 판정을 받는다(판정 주소 = 접속 주소)
			assertThat(looked).hasSize(6).allSatisfy((k, n) -> assertThat(n).as(k).isEqualTo(1));
			// 접속을 시도했다면 timeout·refused·other 로 분류된다
			assertThat(got).hasSize(12)
				.allSatisfy((k, r) -> assertThat(r).as(k).isEqualTo(new Result(false, "blocked", null)));
			// 가짜는 127.0.0.1 에서만 들어 169.254 로 간 접속이 여기 닿을 수 없다 — 이 단언은 늘 참이고, 접속하지 않았음을
			// 가르는 것은 위의 blocked 분류다
			assertThat(smtp.connections()).isZero();
		}
	}

	/** 6-F2: 판정은 S3 와 같은 함수(MetadataAddress)다 — IPv6 링크 로컬·AWS IPv6 메타데이터 주소로 풀리는 이름도 막는다. */
	@Test
	void IPv6_메타데이터_주소로_풀리는_이름도_blocked() throws Exception {
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script())) {
			TestResolver.answer("ll6.ondolith.test", Inet6Address.getByAddress(null, InetAddress.getByName("fe80::1").getAddress(), -1));
			TestResolver.answer("ec2v6.ondolith.test",
					Inet6Address.getByAddress(null, InetAddress.getByName("fd00:ec2::254").getAddress(), -1));
			for (String host : List.of("ll6.ondolith.test", "ec2v6.ondolith.test")) {
				assertThat(transport.send(new Config(host, smtp.port(), "none", "", null, FROM, ""), to(), "제목", "본문")).as(host)
					.isEqualTo(new Result(false, "blocked", null));
			}
			assertThat(smtp.connections()).isZero();
		}
	}

	@Test
	void 인증_없는_발송도_주소_169_254_는_세_모드_모두_blocked_이고_접속하지_않는다() throws Exception {
		// jakarta.mail Service.connect 는 비밀번호가 null 이면 세션 비밀번호 캐시의 키(URLName.hashCode)를 구하려고 이름을 더
		// 푼다(접속 전 한 번, 성공 뒤 한 번). 그 조회는 접속에 쓰이지 않는다 — 접속 조회는 SocketFetcher 의
		// new InetSocketAddress 하나뿐이고 그 주소가 판정을 받는다. 그래서 여기서는 조회 수를 1 이상으로만 본다
		try (FakeSmtp smtp = FakeSmtp.start(new FakeSmtp.Script())) {
			Map<String, Result> got = new LinkedHashMap<>();
			Map<String, Integer> looked = new LinkedHashMap<>();
			sendTo169(smtp.port(), null, null, got, looked);

			assertThat(looked).hasSize(6).allSatisfy((k, n) -> assertThat(n).as(k).isGreaterThanOrEqualTo(1));
			assertThat(got).hasSize(12)
				.allSatisfy((k, r) -> assertThat(r).as(k).isEqualTo(new Result(false, "blocked", null)));
			// 위 시험과 같이 늘 참이다 — 가르는 단언은 blocked 분류다
			assertThat(smtp.connections()).isZero();
		}
	}

	@Test
	void 둘째_조회에서만_169_254_로_풀리는_이름은_첫_발송은_루프백으로_가고_둘째_발송은_blocked() throws Exception {
		// 맞는 구현은 한 발송에서 이름을 한 번만 푼다 — 첫 발송은 루프백, 둘째 발송은 169.254(1-E1 계획 해석 2).
		// 사용자·비밀번호를 둘 다 준다: 비밀번호가 null 이면 jakarta.mail 이 캐시 키로 이름을 더 풀어 첫 답을 먼저 가져간다.
		// 가짜는 AUTH 를 광고하지 않으므로 AUTH 는 나가지 않는다
		for (Map.Entry<String, FakeSmtp.Script> m : List.of(Map.entry("none", new FakeSmtp.Script()),
				Map.entry("starttls", new FakeSmtp.Script().starttls(Cert.OTHER)),
				Map.entry("tls", new FakeSmtp.Script().implicitTls(Cert.OTHER)))) {
			TestResolver.reset();
			TestResolver.answer("other.ondolith.test", InetAddress.getByName("127.0.0.1"),
					InetAddress.getByName("169.254.169.254"));
			try (FakeSmtp smtp = FakeSmtp.start(m.getValue())) {
				// 이름 검증은 설정 호스트(other.ondolith.test)로 한다 — 해석한 주소로 접속해도 OTHER 인증서가 맞는다
				Config c = new Config("other.ondolith.test", smtp.port(), m.getKey(), "smtp-user", "smtp-pass-9f3a", FROM,
						"");

				Result first = transport.send(c, to(), "제목", "본문");
				assertThat(TestResolver.lookups("other.ondolith.test")).as(m.getKey() + " 첫 발송의 조회").isEqualTo(1);
				assertThat(first).as(m.getKey() + " 첫 발송").isEqualTo(new Result(true, null, null));
				assertThat(smtp.connections()).as(m.getKey() + " 첫 발송의 연결").isEqualTo(1);

				Result second = transport.send(c, to(), "제목", "본문");
				assertThat(TestResolver.lookups("other.ondolith.test")).as(m.getKey() + " 둘째 발송의 조회").isEqualTo(2);
				assertThat(second).as(m.getKey() + " 둘째 발송").isEqualTo(new Result(false, "blocked", null));
				assertThat(smtp.connections()).as(m.getKey() + " 둘째 발송의 연결").isEqualTo(1);
			}
		}
	}

	/**
	 * 1-E 스펙 20절 8: 마감 타이머와 라이브러리의 쓰기 시한 실행기(비데몬 스레드)가 발송 뒤에 남지 않는다. 전송은 빈 수준
	 * 실행기를 두지 않으므로, 발송이 만든 스레드가 발송 뒤 0 이면 컨텍스트가 닫힌 뒤에도 남는 스레드가 없다. 발송은 새
	 * 스레드 그룹 안에서 한다 — 그룹 밖(다른 시험의 컨텍스트 등)의 스레드는 세지 않는다.
	 */
	@Test
	void 발송이_끝나면_발송이_만든_플랫폼_스레드가_남지_않는다() throws Exception {
		List<Result> results = new ArrayList<>();
		try (FakeSmtp trickle = FakeSmtp.start(new FakeSmtp.Script().trickleAfterData(Duration.ofMillis(500)));
				FakeSmtp trickleStarttls = FakeSmtp
					.start(new FakeSmtp.Script().starttls(Cert.IP).trickleAfterData(Duration.ofMillis(500)));
				FakeSmtp trickleTls = FakeSmtp
					.start(new FakeSmtp.Script().implicitTls(Cert.IP).trickleAfterData(Duration.ofMillis(500)));
				FakeSmtp plain = FakeSmtp.start(new FakeSmtp.Script());
				FakeSmtp starttls = FakeSmtp.start(new FakeSmtp.Script().starttls(Cert.IP));
				FakeSmtp tls = FakeSmtp.start(new FakeSmtp.Script().implicitTls(Cert.IP))) {
			ThreadGroup group = new ThreadGroup("smtp-send");
			AtomicReference<Throwable> failed = new AtomicReference<>();
			// 마감에 걸리는 세 통(모드마다)을 먼저 — 뒤의 성공 세 통의 타이머가 취소되지 않으면 아래 대기(2초) 안에 남는다(마감 3초)
			Thread runner = new Thread(group, () -> {
				try {
					results.add(transport.send(none(trickle.port(), null, null), to(), "제목", "본문"));
					results.add(transport.send(mode("starttls", trickleStarttls.port()), to(), "제목", "본문"));
					results.add(transport.send(mode("tls", trickleTls.port()), to(), "제목", "본문"));
					results.add(transport.send(none(plain.port(), null, null), to(), "제목", "본문"));
					results.add(transport.send(mode("starttls", starttls.port()), to(), "제목", "본문"));
					results.add(transport.send(mode("tls", tls.port()), to(), "제목", "본문"));
				}
				catch (Throwable t) {
					failed.set(t);
				}
			}, "smtp-runner");
			runner.start();
			runner.join(20_000);
			assertThat(runner.isAlive()).as("발송이 20초 안에 끝나지 않았습니다").isFalse();
			assertThat(failed.get()).isNull();

			long end = System.nanoTime() + Duration.ofSeconds(2).toNanos();
			Thread[] left = new Thread[64];
			int n = group.enumerate(left);
			for (int i = 0; i < n; i++) {
				left[i].join(Math.max(1, (end - System.nanoTime()) / 1_000_000));
			}
			List<String> alive = new ArrayList<>();
			for (int i = 0; i < n; i++) {
				if (left[i].isAlive()) {
					alive.add(left[i].getName());
				}
			}
			assertThat(alive).as("발송 뒤 남은 스레드").isEmpty();
		}
		assertThat(results).containsExactly(new Result(false, "timeout", null), new Result(false, "timeout", null),
				new Result(false, "timeout", null), new Result(true, null, null), new Result(true, null, null),
				new Result(true, null, null));
	}
}
