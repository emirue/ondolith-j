package dev.ondolithj.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import dev.ondolithj.ops.ShellSource.Shell;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 껍데기 가져오기(4-D 스펙 PD-6·7·8, P4D-7 ⓐ~ⓛ). Spring 없이 루프백 가짜 S3 로 본다. */
class ShellSourceTest {

	static final Duration LONG = Duration.ofMinutes(10);

	static final Duration PAUSE = Duration.ofSeconds(5);

	FakeS3 s3;

	@BeforeEach
	void start() throws Exception {
		s3 = new FakeS3();
	}

	@AfterEach
	void stop() {
		s3.close();
	}

	ShellSource source(Duration ttl) {
		return new ShellSource(s3.base(), "9.9.9", ttl, PAUSE);
	}

	static void await(BooleanSupplier done) throws InterruptedException {
		long end = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		while (!done.getAsBoolean()) {
			if (System.nanoTime() > end) {
				throw new AssertionError("5초 안에 되지 않았다");
			}
			Thread.sleep(20);
		}
	}

	static String text(Shell s) {
		return new String(s.bytes(), StandardCharsets.UTF_8);
	}

	@Test
	void a_판별_경로에서_가져오고_판_메타를_읽는다() {
		Shell s = source(LONG).current().orElseThrow();
		assertThat(s3.seen).extracting(FakeS3.Seen::path).containsExactly("/assets/t/9.9.9/index.html");
		assertThat(text(s)).isEqualTo(FakeS3.SHELL);
		assertThat(s.version()).isEqualTo("1.2.3");
	}

	@Test
	void 위치_넷으로_이어_붙인_결과는_같은_자리에_손으로_넣은_문자열과_같다() {
		Shell s = source(LONG).current().orElseThrow();
		String html = " class=\"dark\" data-font=\"$1\"";
		String title = "새 제목 $1 \\ &amp;";
		String meta = "<meta name=\"x\" content=\"y\">";
		// 속성은 <html 바로 뒤다(PD-15) — 껍데기에 이미 있는 속성과 겹치면 앞의 것이 이긴다
		String expected = FakeS3.SHELL.substring(0, FakeS3.SHELL.indexOf("<html") + 5) + html
				+ FakeS3.SHELL.substring(FakeS3.SHELL.indexOf("<html") + 5, FakeS3.SHELL.indexOf("<title>") + 7) + title
				+ FakeS3.SHELL.substring(FakeS3.SHELL.indexOf("</title>"), FakeS3.SHELL.indexOf("</head>")) + meta
				+ FakeS3.SHELL.substring(FakeS3.SHELL.indexOf("</head>"));
		assertThat(expected).contains("<html class=\"dark\" data-font=\"$1\" lang=\"ko\">");
		assertThat(new String(s.render(html, title, meta), StandardCharsets.UTF_8)).isEqualTo(expected);
		// 원래 바이트는 그대로다(요청마다 새로 이어 붙인다)
		assertThat(text(s)).isEqualTo(FakeS3.SHELL);
	}

	@Test
	void b_리다이렉트를_따르지_않는다() throws Exception {
		try (FakeS3 other = new FakeS3()) {
			s3.reply = x -> {
				x.getResponseHeaders().set("Location", other.base() + "9.9.9/index.html");
				x.sendResponseHeaders(302, -1);
			};
			assertThat(source(LONG).current()).isEmpty();
			assertThat(other.seen).isEmpty();
			assertThat(s3.seen).hasSize(1);
		}
	}

	/** 256 KiB 까지는 받고 한 바이트 넘으면 실패다. 넘는 몸도 형식은 맞는 껍데기다(상한만 걸리게). */
	@Test
	void c_몸이_256_KiB_를_넘으면_실패한다() {
		String head = FakeS3.SHELL.substring(0, FakeS3.SHELL.indexOf("</body>"));
		String tail = FakeS3.SHELL.substring(FakeS3.SHELL.indexOf("</body>"));
		int pad = ShellSource.MAX_BODY - head.length() - tail.length();
		s3.reply = FakeS3.html(head + " ".repeat(pad) + tail, null);
		assertThat(source(LONG).current()).isPresent();
		s3.reply = FakeS3.html(head + " ".repeat(pad + 1) + tail, null);
		assertThat(source(LONG).current()).isEmpty();
	}

	@Test
	void d_머리만_내고_몸을_초당_1바이트로_보내면_4초_안에_실패한다() {
		byte[] body = FakeS3.SHELL.getBytes(StandardCharsets.UTF_8);
		s3.reply = x -> {
			x.getResponseHeaders().set("Content-Type", "text/html");
			x.sendResponseHeaders(200, body.length);
			try (OutputStream out = x.getResponseBody()) {
				for (byte b : body) {
					out.write(b);
					out.flush();
					Thread.sleep(1000);
				}
			}
		};
		ShellSource source = source(LONG);
		Optional<Shell> got = assertTimeoutPreemptively(Duration.ofSeconds(4), source::current);
		assertThat(got).isEmpty();
	}

	@Test
	void e_200_의_text_plain_은_실패한다() {
		s3.reply = FakeS3.bytes(200, "text/plain", FakeS3.SHELL.getBytes(StandardCharsets.UTF_8), null);
		assertThat(source(LONG).current()).isEmpty();
	}

	/** 304 에는 Content-Type 이 없을 수 있다 — 옛 껍데기를 확인된 것으로 쓴다(가져온 시각이 나아간다). */
	@Test
	void e_Content_Type_없는_304_는_옛_껍데기를_새로_확인한_것으로_쓴다() throws Exception {
		ShellSource source = source(Duration.ofMillis(100));
		Shell first = source.current().orElseThrow();
		Thread.sleep(150);
		s3.reply = FakeS3.status(304);
		assertThat(source.current()).containsSame(first);
		await(() -> source.last().map(s -> s.fetchedAt().isAfter(first.fetchedAt())).orElse(false));
		assertThat(text(source.last().orElseThrow())).isEqualTo(FakeS3.SHELL);
		assertThat(s3.seen.get(1).ifNoneMatch()).isEqualTo("\"e1\"");
	}

	@Test
	void f_title_이_둘이거나_head_끝이_없으면_실패한다() {
		s3.reply = FakeS3.html(FakeS3.SHELL.replace("</title>", "</title><TITLE>x</TITLE>"), null);
		assertThat(source(LONG).current()).isEmpty();
		s3.reply = FakeS3.html(FakeS3.SHELL.replace("</head>", ""), null);
		assertThat(source(LONG).current()).isEmpty();
		s3.reply = FakeS3.html(FakeS3.SHELL.replace("<title>ondolith-j</title>", "").replace("</head>", "<title>x</title></head>"), null);
		assertThat(source(LONG).current()).isPresent();
		s3.reply = FakeS3.html(FakeS3.SHELL.replace("<title>ondolith-j</title>", "").replace("<body>", "<body><title>x</title>"), null);
		assertThat(source(LONG).current()).isEmpty();
	}

	/** PD-15 가 PD-8 의 위치에 더한 것: <html 시작 태그가 정확히 한 번이고 <title> 앞이다(ASCII 대소문자 무시). */
	@Test
	void f_html_시작_태그가_없거나_둘이거나_title_뒤면_실패한다() {
		s3.reply = FakeS3.html(FakeS3.SHELL.replace("<html lang=\"ko\">", ""), null);
		assertThat(source(LONG).current()).isEmpty();
		s3.reply = FakeS3.html(FakeS3.SHELL.replace("<body>", "<body><HTML>"), null);
		assertThat(source(LONG).current()).isEmpty();
		s3.reply = FakeS3.html(FakeS3.SHELL.replace("<html lang=\"ko\">", "").replace("</head>", "<html></head>"), null);
		assertThat(source(LONG).current()).isEmpty();
		// <htmlx 는 시작 태그가 아니다
		s3.reply = FakeS3.html(FakeS3.SHELL.replace("<html lang=\"ko\">", "<htmlx lang=\"ko\">"), null);
		assertThat(source(LONG).current()).isEmpty();
		s3.reply = FakeS3.html(FakeS3.SHELL.replace("<html lang=\"ko\">", "<HTML\nlang=\"ko\">"), null);
		assertThat(source(LONG).current()).isPresent();
		s3.reply = FakeS3.html(FakeS3.SHELL.replace("<html lang=\"ko\">", "<html>"), null);
		assertThat(source(LONG).current()).isPresent();
	}

	@Test
	void g_TTL_이_지나면_요청은_기다리지_않고_옛_껍데기를_받고_재확인은_If_None_Match_를_보낸다() throws Exception {
		ShellSource source = source(Duration.ofMillis(100));
		Shell first = source.current().orElseThrow();
		Thread.sleep(150);
		s3.reply = FakeS3.delayed(2000, FakeS3.status(304));
		long t0 = System.nanoTime();
		Optional<Shell> got = source.current();
		assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofMillis(500));
		assertThat(got).containsSame(first);
		await(() -> s3.seen.size() == 2);
		assertThat(s3.seen.get(1).ifNoneMatch()).isEqualTo("\"e1\"");
	}

	@Test
	void h_실패하면_5초_동안_다시_묻지_않는다() throws Exception {
		s3.reply = FakeS3.status(500);
		ShellSource source = source(LONG);
		assertThat(source.current()).isEmpty();
		long t0 = System.nanoTime();
		assertThat(source.current()).isEmpty();
		assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofMillis(200));
		assertThat(s3.seen).hasSize(1);
	}

	@Test
	void h_옛_값이_있으면_실패해도_옛_껍데기를_쓴다() throws Exception {
		ShellSource source = source(Duration.ofMillis(100));
		Shell first = source.current().orElseThrow();
		Thread.sleep(150);
		s3.reply = FakeS3.status(500);
		assertThat(source.current()).containsSame(first);
		await(() -> s3.seen.size() == 2);
		Thread.sleep(100);
		assertThat(source.current()).containsSame(first);
		Thread.sleep(100);
		assertThat(source.current()).containsSame(first);
		assertThat(s3.seen).hasSize(2);
	}

	@Test
	void i_미리_가져오기가_늦는_동안_동시_요청_20개는_한_번의_가져오기를_함께_기다린다() throws Exception {
		s3.reply = FakeS3.delayed(1000, FakeS3.html(FakeS3.SHELL, "\"e1\""));
		ShellSource source = source(LONG);
		source.prefetch();
		CountDownLatch go = new CountDownLatch(1);
		List<Future<Optional<Shell>>> results = new ArrayList<>();
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int i = 0; i < 20; i++) {
				results.add(pool.submit(() -> {
					go.await();
					return source.current();
				}));
			}
			go.countDown();
			Shell one = results.get(0).get().orElseThrow();
			for (Future<Optional<Shell>> r : results) {
				assertThat(r.get()).containsSame(one);
			}
		}
		assertThat(s3.seen).hasSize(1);
	}

	@Test
	void j_주소_검사는_어긋나면_값을_싣지_않고_거부한다() {
		List<String> bad = List.of("http://example.test/assets/t/", "https://u:p@example.test/assets/t/",
				"https://example.test/assets/t/?q=1", "https://example.test/assets/t/#f", "https://example.test/assets/t",
				"https://example.test/", "https://other.example.test/shell/", "https://site.ondolith.test/x/",
				"https://example.test/assets/../", "https://example.test/assets/%2e%2e/", "ftp://example.test/assets/t/",
				"assets/t/", "http://localhost/assets/t/", "http://10.0.0.1/assets/t/", "https://example.test/assets/t/ x/");
		for (String v : bad) {
			assertThatThrownBy(() -> ShellSource.check(v)).as(v).isInstanceOf(IllegalArgumentException.class)
				.hasNoCause()
				.satisfies(e -> assertThat(e.getMessage()).startsWith("ondolithj.shell-url").doesNotContain(v)
					.doesNotContain("example.test").doesNotContain("ondolith.test"));
		}
		for (String v : List.of("https://cdn.example.test/assets/shell/", "http://127.0.0.1:9/assets/t/", "http://[::1]:9/assets/t/",
				"https://example.test/assets/")) {
			assertThat(ShellSource.check(v)).as(v).hasToString(v);
		}
	}

	@Test
	void k_주소가_없으면_가져오지_않는다() {
		assertThat(new ShellSource("", "9.9.9", LONG, PAUSE).current()).isEmpty();
		assertThat(s3.seen).isEmpty();
	}

	@Test
	void l_판_글자가_규칙_밖이면_꺼짐과_같다() {
		for (String v : List.of("..", ".", "<x>", "a/b", "", "x".repeat(65))) {
			assertThat(new ShellSource(s3.base(), v, LONG, PAUSE).current()).as(v).isEmpty();
		}
		assertThat(s3.seen).isEmpty();
		assertThat(new ShellSource(s3.base(), "0.0.1-SNAPSHOT+b.1", LONG, PAUSE).current()).isPresent();
	}

	@Test
	void l_껍데기_판_메타가_규칙_밖이면_null() {
		s3.reply = FakeS3.html(FakeS3.SHELL.replace("content=\"1.2.3\"", "content=\"<x>\""), null);
		assertThat(source(LONG).current().orElseThrow().version()).isNull();
		s3.reply = FakeS3.html(FakeS3.SHELL.replace("content=\"1.2.3\"", "content=\"..\""), null);
		assertThat(source(LONG).current().orElseThrow().version()).isNull();
		s3.reply = FakeS3.html(FakeS3.SHELL.replace("<meta name=\"ondolith-version\" content=\"1.2.3\">", ""), null);
		assertThat(source(LONG).current().orElseThrow().version()).isNull();
	}
}
