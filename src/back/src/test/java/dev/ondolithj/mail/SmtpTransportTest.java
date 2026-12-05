package dev.ondolithj.mail;

import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;

import dev.ondolithj.mail.SmtpTransport.Config;
import dev.ondolithj.mail.SmtpTransport.Result;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLSocketFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class SmtpTransportTest {

	static final AtomicInteger SEQ = new AtomicInteger();
	static final String FROM = "noreply@ondolith.test";

	private final SmtpTransport transport = new SmtpTransport((SSLSocketFactory) SSLSocketFactory.getDefault(),
			Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(3));

	private static String to() {
		return "smtp" + SEQ.incrementAndGet() + "@ondolith.test";
	}

	private static Config none(int port, String user, String pass) {
		return new Config("127.0.0.1", port, "none", user, pass, FROM, "");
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
}
