package dev.ondolithj.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

/**
 * 시험용 받는 SMTP(1-E 스펙 13.1). {@code 127.0.0.1:0} 에만 열고, 연결마다 데몬 스레드 하나.
 * 아무것도 출력하지 않는다 — 기록은 메모리에만 두고 연결 스레드의 예외는 삼킨다(출력 잡기 시험이 JVM 전체를 본다).
 */
public final class FakeSmtp implements AutoCloseable {

	public record Received(List<String> rcpts, byte[] raw) {

		public MimeMessage message() throws MessagingException {
			return new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(raw));
		}

		/**
		 * 디코딩한 본문, 줄 끝은 {@code \n}. SMTP 는 데이터를 늘 줄 끝으로 마치므로, 줄 바꿈으로 끝나지 않는 본문이
		 * quoted-printable 로 오면 끝에 {@code \n} 하나가 붙는다(base64 는 붙지 않는다).
		 */
		public String text() throws MessagingException, IOException {
			return ((String) message().getContent()).replace("\r\n", "\n");
		}

		/** 본문에서 {@code http} 로 시작하는 첫 줄(토큰 링크는 본문의 첫 주소이고 그 줄에 혼자다 — 1-E 스펙 8절). */
		public String firstLink() throws MessagingException, IOException {
			return text().lines()
				.filter(l -> l.startsWith("http"))
				.findFirst()
				.orElseThrow(() -> new AssertionError("본문에 링크 줄이 없습니다"));
		}
	}

	/** {@code IP}·{@code OTHER} 는 {@link #trusting()} 의 신뢰 저장소 안, {@code UNTRUSTED} 는 밖. */
	enum Cert {

		IP("ip:127.0.0.1"), OTHER("dns:other.ondolith.test"), UNTRUSTED("ip:127.0.0.1");

		private final String san;

		Cert(String san) {
			this.san = san;
		}
	}

	/** 기본은 받기 모드·평문·STARTTLS·AUTH 광고 없음. */
	public static final class Script {

		private String user;
		private String pass;
		private final Map<String, String> replies = new HashMap<>();
		private Cert starttls;
		private Cert implicitTls;
		private Duration trickle;
		private boolean silentQuit;
		private boolean holdGreeting;

		/** EHLO 에 {@code AUTH PLAIN LOGIN} 을 광고한다. 맞으면 235, 틀리면 535. */
		Script auth(String user, String pass) {
			this.user = user;
			this.pass = pass;
			return this;
		}

		/** 그 명령(첫 낱말, 대문자)의 응답 줄을 바꾼다. 본문 끝의 점은 {@code "."} 이다. */
		Script reply(String command, String line) {
			replies.put(command, line);
			return this;
		}

		/** EHLO 에 STARTTLS 를 광고하고, 받으면 이 인증서로 승격한다. */
		Script starttls(Cert cert) {
			starttls = cert;
			return this;
		}

		/** 접속하자마자 이 인증서로 TLS. */
		Script implicitTls(Cert cert) {
			implicitTls = cert;
			return this;
		}

		/** DATA 끝 점 뒤의 응답을 {@code every} 마다 한 바이트씩 끝없이 흘린다(줄이 끝나지 않는다). */
		Script trickleAfterData(Duration every) {
			trickle = every;
			return this;
		}

		/** QUIT 을 기록하고 답하지 않은 채 상대가 닫을 때까지 읽는다. */
		public Script silentQuit() {
			silentQuit = true;
			return this;
		}

		/** 인사(220)를 보내기 전에 {@link #release()} 를 기다린다 — 발송 스레드를 한 통에 묶어 둔다(1-E 스펙 13.1). */
		public Script holdGreeting() {
			holdGreeting = true;
			return this;
		}
	}

	private final Script script;
	private final ServerSocket server;
	private final Set<Socket> open = ConcurrentHashMap.newKeySet();
	private final List<Thread> threads = new CopyOnWriteArrayList<>();
	private final List<String> commands = new CopyOnWriteArrayList<>();
	private final List<Received> inbox = new ArrayList<>();
	private final AtomicInteger connections = new AtomicInteger();
	private final CountDownLatch greeting = new CountDownLatch(1);

	private FakeSmtp(Script script) throws IOException {
		this.script = script;
		this.server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
	}

	/** {@code IP}·{@code OTHER} 두 인증서만 믿는 팩토리(1-E 스펙 20절 16). JVM 전역 신뢰는 건드리지 않는다. */
	static SSLSocketFactory trusting() {
		return Certs.TRUSTING;
	}

	public static FakeSmtp start(Script s) throws IOException {
		FakeSmtp f = new FakeSmtp(s);
		f.spawn(f::acceptLoop);
		return f;
	}

	public int port() {
		return server.getLocalPort();
	}

	public int connections() {
		return connections.get();
	}

	/** 받은 명령 줄을 차례대로. AUTH 는 인자를 지우고 {@code "AUTH"} 만 남긴다. */
	public List<String> commands() {
		return List.copyOf(commands);
	}

	/** 봉투 RCPT 에 {@code to} 가 든 다음 메일. 가져간 메일은 지운다. 시한 안에 없으면 실패. */
	public Received await(String to, Duration timeout) throws InterruptedException {
		long end = System.nanoTime() + timeout.toNanos();
		synchronized (inbox) {
			while (true) {
				for (Received r : inbox) {
					if (r.rcpts().contains(to)) {
						inbox.remove(r);
						return r;
					}
				}
				long left = end - System.nanoTime();
				if (left <= 0) {
					throw new AssertionError("메일이 오지 않았습니다: " + to);
				}
				inbox.wait(Math.max(1, left / 1_000_000));
			}
		}
	}

	/** {@link Script#holdGreeting()} 로 멈춘 연결을 푼다. */
	public void release() {
		greeting.countDown();
	}

	/** 멈춘 연결을 먼저 푼다 — 그래야 연결 스레드가 2초 안에 끝난다. */
	@Override
	public void close() throws InterruptedException {
		release();
		quietly(server);
		open.forEach(FakeSmtp::quietly);
		for (Thread t : threads) {
			t.join(2_000);
			if (t.isAlive()) {
				throw new AssertionError("가짜 SMTP 스레드가 끝나지 않았습니다");
			}
		}
	}

	private void spawn(Runnable r) {
		Thread t = new Thread(r, "fake-smtp");
		t.setDaemon(true);
		threads.add(t);
		t.start();
	}

	private void acceptLoop() {
		try {
			while (true) {
				Socket s = server.accept();
				connections.incrementAndGet();
				open.add(s);
				spawn(() -> serve(s));
			}
		}
		catch (IOException closed) {
			// close() 가 닫았다
		}
	}

	private void serve(Socket raw) {
		try (raw) {
			boolean tls = script.implicitTls != null;
			Socket s = tls ? secure(raw, script.implicitTls) : raw;
			InputStream in = new BufferedInputStream(s.getInputStream());
			OutputStream out = s.getOutputStream();
			if (script.holdGreeting) {
				greeting.await();
			}
			say(out, "220 fake.ondolith.test ESMTP");
			List<String> rcpts = new ArrayList<>();
			String line;
			while ((line = readLine(in)) != null) {
				String verb = line.split(" ", 2)[0].toUpperCase(Locale.ROOT);
				commands.add(verb.equals("AUTH") ? "AUTH" : line);
				switch (verb) {
					case "EHLO" -> say(out, ehlo(tls));
					case "HELO", "NOOP" -> say(out, "250 Ok");
					case "STARTTLS" -> {
						if (script.starttls == null || tls) {
							say(out, "502 5.5.2 Error: command not recognized");
						}
						else {
							say(out, "220 2.0.0 Ready to start TLS");
							s = secure(s, script.starttls);
							in = new BufferedInputStream(s.getInputStream());
							out = s.getOutputStream();
							tls = true;
						}
					}
					case "AUTH" -> say(out, auth(line, in, out) ? "235 2.7.0 Authentication successful"
							: "535 5.7.8 Authentication failed");
					case "MAIL" -> {
						rcpts.clear();
						say(out, script.replies.getOrDefault("MAIL", "250 2.1.0 Ok"));
					}
					case "RCPT" -> {
						String r = script.replies.getOrDefault("RCPT", "250 2.1.5 Ok");
						if (r.startsWith("2")) {
							rcpts.add(line.substring(line.indexOf('<') + 1, line.lastIndexOf('>')));
						}
						say(out, r);
					}
					case "DATA" -> {
						say(out, script.replies.getOrDefault("DATA", "354 End data with <CR><LF>.<CR><LF>"));
						byte[] data = readData(in);
						if (script.trickle != null) {
							trickle(out, script.trickle);
						}
						String r = script.replies.getOrDefault(".", "250 2.0.0 Ok: queued");
						if (r.startsWith("2")) {
							synchronized (inbox) {
								inbox.add(new Received(List.copyOf(rcpts), data));
								inbox.notifyAll();
							}
						}
						say(out, r);
					}
					case "RSET" -> {
						rcpts.clear();
						say(out, "250 Ok");
					}
					case "QUIT" -> {
						if (script.silentQuit) {
							while (readLine(in) != null) {
								// 상대(시한·마감)나 close() 가 닫을 때까지
							}
							return;
						}
						say(out, "221 Bye");
						return;
					}
					default -> say(out, "502 5.5.2 Error: command not recognized");
				}
			}
		}
		catch (IOException | RuntimeException | InterruptedException e) {
			// 삼킨다 — 출력하지 않는다(상대가 핸드셰이크를 끊는 시험도 여기로 온다)
		}
		finally {
			open.remove(raw);
		}
	}

	/** 이미 연결된 소켓 위에 서버 쪽 TLS 를 씌우고 핸드셰이크를 마친다. */
	private static Socket secure(Socket s, Cert cert) throws IOException {
		SSLSocket t = (SSLSocket) Certs.SERVER.get(cert).getSocketFactory().createSocket(s, null, true);
		t.startHandshake();
		return t;
	}

	private String ehlo(boolean tls) {
		List<String> lines = new ArrayList<>(List.of("fake.ondolith.test"));
		if (script.starttls != null && !tls) {
			lines.add("STARTTLS");
		}
		if (script.user != null) {
			lines.add("AUTH PLAIN LOGIN");
		}
		StringBuilder b = new StringBuilder();
		for (int i = 0; i < lines.size(); i++) {
			b.append(i == 0 ? "" : "\r\n").append(i == lines.size() - 1 ? "250 " : "250-").append(lines.get(i));
		}
		return b.toString();
	}

	/** 끝없이 한 바이트씩. 상대나 {@link #close()} 가 소켓을 닫으면 쓰기가 실패해 끝난다. */
	private static void trickle(OutputStream out, Duration every) throws IOException, InterruptedException {
		while (true) {
			out.write('x');
			out.flush();
			Thread.sleep(every);
		}
	}

	/** PLAIN(첫 응답 포함·미포함)과 LOGIN. 이어지는 base64 줄은 명령으로 기록하지 않는다. */
	private boolean auth(String line, InputStream in, OutputStream out) throws IOException {
		String[] p = line.split(" ");
		String mech = p.length > 1 ? p[1].toUpperCase(Locale.ROOT) : "";
		String user;
		String pass;
		if (mech.equals("PLAIN")) {
			String initial = p.length > 2 ? p[2] : null;
			if (initial == null) {
				say(out, "334 ");
				initial = readLine(in);
			}
			String[] parts = decode(initial).split("\0", -1);
			if (parts.length != 3) {
				return false;
			}
			user = parts[1];
			pass = parts[2];
		}
		else if (mech.equals("LOGIN")) {
			say(out, "334 VXNlcm5hbWU6");
			user = decode(readLine(in));
			say(out, "334 UGFzc3dvcmQ6");
			pass = decode(readLine(in));
		}
		else {
			return false;
		}
		return script.user != null && script.user.equals(user) && script.pass.equals(pass);
	}

	private static String decode(String b64) {
		return b64 == null ? "" : new String(Base64.getDecoder().decode(b64.trim()), StandardCharsets.UTF_8);
	}

	/** 점 하나 줄까지. 점 채우기를 푼다. */
	private static byte[] readData(InputStream in) throws IOException {
		ByteArrayOutputStream raw = new ByteArrayOutputStream();
		String line;
		while ((line = readLine(in)) != null && !line.equals(".")) {
			raw.writeBytes((line.startsWith(".") ? line.substring(1) : line).getBytes(StandardCharsets.ISO_8859_1));
			raw.writeBytes(new byte[] { '\r', '\n' });
		}
		return raw.toByteArray();
	}

	/** LF 까지 한 줄(끝 CR 을 뗀다). 바이트를 그대로 두려고 ISO-8859-1 로 읽는다. 끝이면 null. */
	private static String readLine(InputStream in) throws IOException {
		ByteArrayOutputStream b = new ByteArrayOutputStream();
		int c;
		while ((c = in.read()) != -1 && c != '\n') {
			b.write(c);
		}
		if (c == -1 && b.size() == 0) {
			return null;
		}
		String s = b.toString(StandardCharsets.ISO_8859_1);
		return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
	}

	private static void say(OutputStream out, String line) throws IOException {
		out.write((line + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
		out.flush();
	}

	private static void quietly(AutoCloseable c) {
		try {
			c.close();
		}
		catch (Exception ignored) {
			// 닫기 실패는 시험 결과와 무관하다
		}
	}

	/**
	 * 시험 인증서(1-E 스펙 13.1·20절 16). 처음 쓸 때 JDK {@code keytool} 로 저장소 밖 임시 폴더에 PKCS12 를 만들고,
	 * 메모리로 읽은 뒤 파일과 폴더를 지운다(개인 키를 디스크에 남기지 않는다). {@code javax.net.ssl.*} 속성·기본
	 * {@code SSLContext} 는 쓰지 않는다 — 신뢰는 이 팩토리 하나에만 있다.
	 */
	private static final class Certs {

		static final Map<Cert, SSLContext> SERVER = new EnumMap<>(Cert.class);
		static final SSLSocketFactory TRUSTING;

		static {
			char[] pass = "fake-store-pass".toCharArray();
			try {
				KeyStore trust = KeyStore.getInstance("PKCS12");
				trust.load(null, null);
				Path dir = Files.createTempDirectory("fake-smtp-");
				try {
					for (Cert c : Cert.values()) {
						Path f = dir.resolve(c + ".p12");
						keytool("-genkeypair", "-keystore", f.toString(), "-storetype", "PKCS12", "-storepass",
								new String(pass), "-alias", "smtp", "-keyalg", "EC", "-validity", "2", "-dname",
								"CN=fake.ondolith.test", "-ext", "SAN=" + c.san);
						KeyStore ks = KeyStore.getInstance(f.toFile(), pass);
						KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
						kmf.init(ks, pass);
						SSLContext server = SSLContext.getInstance("TLS");
						server.init(kmf.getKeyManagers(), null, null);
						SERVER.put(c, server);
						if (c != Cert.UNTRUSTED) {
							trust.setCertificateEntry(c.name(), ks.getCertificate("smtp"));
						}
					}
				}
				finally {
					for (Cert c : Cert.values()) {
						Files.deleteIfExists(dir.resolve(c + ".p12"));
					}
					Files.delete(dir);
				}
				TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
				tmf.init(trust);
				SSLContext client = SSLContext.getInstance("TLS");
				client.init(null, tmf.getTrustManagers(), null);
				TRUSTING = client.getSocketFactory();
			}
			catch (IOException | GeneralSecurityException | InterruptedException e) {
				throw new ExceptionInInitializerError(e);
			}
		}

		/** 출력은 실패할 때만 예외 문구로 — 시험 출력에 찍지 않는다. */
		private static void keytool(String... args) throws IOException, InterruptedException {
			List<String> cmd = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "keytool").toString()));
			cmd.addAll(List.of(args));
			Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
			byte[] out = p.getInputStream().readAllBytes();
			if (p.waitFor() != 0) {
				throw new IOException("keytool: " + new String(out, StandardCharsets.UTF_8));
			}
		}
	}
}
