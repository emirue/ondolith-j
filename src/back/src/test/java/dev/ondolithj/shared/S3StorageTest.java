package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;

/**
 * 업로드 버킷 하나(6-F2, A-210). 가짜는 루프백의 엄격한 FakeBucket(R4)이고, 이름 해석은 주입한 기록기를 지난다(운영은 JDK 해석기). 실제 AWS 로는 나가지
 * 않는다 — 빈 엔드포인트의 AWS 이름은 기록기가 기록한 뒤 시험 JVM 의 TestResolver 가 늘 못 푼다.
 */
class S3StorageTest {

	static final String BUCKET = "uploads-6f2";

	static final String KEY_ID = "fake-access-key-6f2";

	static final String SECRET = "fake-secret-key-6f2-not-real";

	static final String REGION = "ap-northeast-2";

	static final String KEY = "media/2026/12/0b4d2a8e-1c3f-4e5a-9b7d-6f2a1c3e5b7d";

	@TempDir
	Path tmp;

	/** 해석기가 받은 이름(차례대로). */
	final List<String> asked = new CopyOnWriteArrayList<>();

	/** answers 에 있는 이름은 그 답, 없으면 JDK 해석기(시험 JVM 에서는 TestResolver 를 지난다). */
	S3Storage.Lookup lookup(Map<String, InetAddress[]> answers) {
		return host -> {
			asked.add(host);
			InetAddress[] a = answers.get(host);
			return a != null ? a : InetAddress.getAllByName(host);
		};
	}

	S3Storage storage(String endpoint, boolean pathStyle, String keyId, Map<String, InetAddress[]> answers) {
		return new S3Storage(new S3Storage.Config(endpoint, REGION, BUCKET, keyId, SECRET, pathStyle), lookup(answers));
	}

	S3Storage storage(FakeBucket b) {
		return storage(b.endpoint(), true, KEY_ID, Map.of());
	}

	static FakeBucket bucket() throws IOException {
		return new FakeBucket(BUCKET, KEY_ID, REGION);
	}

	Path file(byte[] body) throws IOException {
		return Files.write(Files.createTempFile(tmp, "up", ".tmp"), body);
	}

	static byte[] random(int n) {
		byte[] b = new byte[n];
		new Random(6_2).nextBytes(b);
		return b;
	}

	static String sha(byte[] b) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
	}

	static InetAddress[] at(String... literals) throws Exception {
		InetAddress[] a = new InetAddress[literals.length];
		for (int i = 0; i < a.length; i++) {
			a[i] = InetAddress.getByName(literals[i]);
		}
		return a;
	}

	/** 원인 사슬에 공유 판정의 거부(S3Storage.Blocked)가 있다 — 접속하지 않고 해석에서 멈췄다. */
	static boolean blocked(Throwable t) {
		for (Throwable c = t; c != null; c = c.getCause()) {
			if (c instanceof S3Storage.Blocked) {
				return true;
			}
			for (Throwable s : c.getSuppressed()) {
				if (blocked(s)) {
					return true;
				}
			}
		}
		return false;
	}

	@Test
	void 올린_바이트가_해시까지_같고_설정의_키와_리전으로_서명하며_체크섬_머리가_없다() throws Exception {
		byte[] body = random(300_000);
		try (FakeBucket b = bucket(); S3Storage s = storage(b)) {
			s.put(KEY, file(body));

			// 가짜가 x-amz-content-sha256 갈래대로 몸을 풀어 둔 바이트다(체크섬 머리가 있었으면 400 이었다)
			assertThat(sha(b.object(KEY).orElseThrow())).isEqualTo(sha(body));
			// http 엔드포인트라 SDK 가 몸에 서명한다 — aws-chunked(청크마다 서명)로 와서 가짜가 풀었다
			assertThat(b.modes).containsExactly("STREAMING-AWS4-HMAC-SHA256-PAYLOAD");
			FakeBucket.Seen put = b.seen.getFirst();
			assertThat(put.method()).isEqualTo("PUT");
			assertThat(put.path()).isEqualTo("/" + BUCKET + "/" + KEY);
			assertThat(put.authorization()).startsWith("AWS4-HMAC-SHA256 Credential=" + KEY_ID + "/")
				.contains("/" + REGION + "/s3/aws4_request").doesNotContain(SECRET);

			Resource r = s.get(KEY).orElseThrow();
			// Range·조건부 요청이 쓰는 두 값은 객체 메타데이터다 — 몸을 받아 세지 않는다
			int before = b.seen.size();
			assertThat(r.contentLength()).isEqualTo(body.length);
			assertThat(r.lastModified()).isEqualTo(b.modified(KEY).toEpochMilli());
			assertThat(b.seen).hasSize(before);
			try (InputStream in = r.getInputStream()) {
				assertThat(sha(in.readAllBytes())).isEqualTo(sha(body));
			}
		}
	}

	@Test
	void 없는_키는_빈_값이고_지우기는_버킷에서_지우며_없어도_조용하다() throws Exception {
		try (FakeBucket b = bucket(); S3Storage s = storage(b)) {
			assertThat(s.get(KEY)).isEmpty();
			s.delete(KEY);
			b.put(KEY, random(10));
			s.delete(KEY);
			assertThat(b.object(KEY)).isEmpty();
		}
	}

	/** 연결 풀(기본 50)보다 많이: get 만 하고 읽지 않거나, 앞을 건너뛰고 조금 읽다 닫아도 다음 요청이 연결을 얻는다. */
	@Test
	void 읽지_않은_get_과_읽다_만_스트림이_연결을_붙잡지_않는다() throws Exception {
		try (FakeBucket b = bucket(); S3Storage s = storage(b)) {
			b.put(KEY, random(200_000));
			for (int i = 0; i < 60; i++) {
				assertThat(s.get(KEY)).as("get %d", i).isPresent();
			}
			for (int i = 0; i < 60; i++) {
				try (InputStream in = s.get(KEY).orElseThrow().getInputStream()) {
					assertThat(in.skip(10)).isEqualTo(10);
					assertThat(in.readNBytes(5)).hasSize(5);
				}
			}
		}
	}

	@Test
	void 연결_확인은_시험_객체를_쓰고_읽고_지운_뒤_없다는_답을_받는다() throws Exception {
		try (FakeBucket b = bucket(); S3Storage s = storage(b)) {
			assertThat(s.check()).isEmpty();
			assertThat(b.keys()).isEmpty();
			assertThat(b.seen.stream().map(FakeBucket.Seen::method)).containsExactly("PUT", "GET", "DELETE", "HEAD");
			// 시험 객체는 업로드 키(연도·media/·attachments/·products/)와 겹치지 않는 접두사 아래다
			assertThat(b.seen.getFirst().path()).startsWith("/" + BUCKET + "/" + S3Storage.CHECK_PREFIX);
		}
	}

	@Test
	void 연결_확인_거부는_서비스의_오류_코드만이다() throws Exception {
		try (FakeBucket b = bucket(); S3Storage wrongKey = storage(b.endpoint(), true, "other-access-key", Map.of());
				S3Storage s = storage(b)) {
			assertThat(wrongKey.check()).hasValue("InvalidAccessKeyId");
			b.rejectCode = "SignatureDoesNotMatch";
			assertThat(s.check()).hasValue("SignatureDoesNotMatch");
			// 서버가 코드 칸에 다른 글자(주소·문장)를 넣어도 그대로 내지 않는다
			b.rejectCode = "Go to http://10.1.2.3:9000 now";
			assertThat(s.check()).hasValue("Http403");
		}
	}

	@Test
	void 연결_확인이_읽기에서_거부돼도_시험_객체를_한_번_지운다() throws Exception {
		try (FakeBucket b = bucket(); S3Storage s = storage(b)) {
			b.rejectCode = "AccessDenied";
			b.rejectOnly = "GET";
			assertThat(s.check()).hasValue("AccessDenied");
			assertThat(b.seen.stream().map(FakeBucket.Seen::method)).containsExactly("PUT", "GET", "DELETE");
			assertThat(b.keys()).isEmpty();
		}
	}

	/** 다 읽지 않고 닫으면 연결을 버린다(abort) — 닫기만 하면 HTTP 클라이언트가 남은 몸을 끝까지 받아 버린다. 몸은 소켓 버퍼보다 크게. */
	@Test
	void 읽다_만_스트림을_닫으면_남은_몸을_받지_않는다() throws Exception {
		try (FakeBucket b = bucket(); S3Storage s = storage(b)) {
			byte[] big = random(32 << 20);
			b.put(KEY, big);
			try (InputStream in = s.get(KEY).orElseThrow().getInputStream()) {
				assertThat(in.readNBytes(10)).hasSize(10);
			}
			long until = System.nanoTime() + 10_000_000_000L;
			while (b.sent.isEmpty() && System.nanoTime() < until) {
				Thread.sleep(10);
			}
			assertThat(b.sent).singleElement().satisfies(n -> assertThat(n).isLessThan(big.length));
		}
	}

	@Test
	void 없는_키를_거부로_답하면_ListBucket_권한_코드다() throws Exception {
		try (FakeBucket b = bucket(); S3Storage s = storage(b)) {
			b.missingDenied = true;
			assertThat(s.check()).hasValue(S3Storage.LIST_BUCKET);
			assertThat(b.keys()).isEmpty();
		}
	}

	@Test
	void 닿지_못하면_IOException_이다() throws Exception {
		int closed;
		try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			closed = ss.getLocalPort();
		}
		try (S3Storage s = storage("http://127.0.0.1:" + closed, true, KEY_ID, Map.of())) {
			assertThatThrownBy(s::check).isInstanceOf(IOException.class);
			assertThatThrownBy(() -> s.put(KEY, file(random(10)))).isInstanceOf(IOException.class);
		}
	}

	/** IP 리터럴도 해석기를 지난다(Apache 는 HttpHost 에 주소가 있으면 해석기를 건너뛴다 — SDK 는 이름 글자로 넘긴다). 판정은 공유 함수다. */
	@Test
	void IP_리터럴_메타데이터_엔드포인트는_해석기에서_막히고_접속하지_않는다() throws Exception {
		Map<String, Throwable> got = new LinkedHashMap<>();
		for (String endpoint : List.of("http://169.254.169.254:9", "http://[::ffff:169.254.169.254]:9", "http://[fd00:ec2::254]:9",
				"http://[fe80::1]:9")) {
			asked.clear();
			try (S3Storage s = storage(endpoint, true, KEY_ID, Map.of())) {
				Path f = file(random(10));
				got.put(endpoint, catchThrowable(() -> s.put(KEY, f)));
				assertThat(asked).as(endpoint + " 해석기").isNotEmpty();
			}
		}
		assertThat(got).allSatisfy((e, t) -> assertThat(blocked(t)).as(e + " " + t).isTrue());
	}

	@Test
	void 이름이_169_254_로_풀리면_막히고_여러_답_중_하나라도_그렇면_루프백에도_접속하지_않는다() throws Exception {
		try (FakeBucket b = bucket()) {
			try (S3Storage s = storage("http://meta.storage.test:" + b.port(), true, KEY_ID,
					Map.of("meta.storage.test", at("169.254.169.254")))) {
				Path f = file(random(10));
				assertThat(blocked(catchThrowable(() -> s.put(KEY, f)))).isTrue();
				assertThat(asked).contains("meta.storage.test");
			}
			// 판정을 빼면 첫 답(가짜)으로 접속한다
			try (S3Storage s = storage("http://mixed.storage.test:" + b.port(), true, KEY_ID,
					Map.of("mixed.storage.test", at("127.0.0.1", "169.254.169.254")))) {
				Path f = file(random(10));
				assertThat(blocked(catchThrowable(() -> s.put(KEY, f)))).isTrue();
				assertThat(catchThrowable(s::check)).isInstanceOf(IOException.class);
			}
			assertThat(b.seen).isEmpty();
		}
	}

	@Test
	void 리다이렉트를_따라가지_않아_다른_호스트에_서명이_가지_않는다() throws Exception {
		try (FakeBucket a = bucket(); FakeBucket other = bucket(); S3Storage s = storage(a)) {
			a.redirectTo = other.endpoint();
			assertThatThrownBy(() -> s.put(KEY, file(random(10)))).isInstanceOf(IOException.class);
			assertThat(s.check()).hasValue("TemporaryRedirect");
			assertThat(other.seen).isEmpty();
		}
	}

	@Test
	void 경로_방식을_끄면_버킷이_호스트_이름에_간다() throws Exception {
		try (FakeBucket b = bucket()) {
			Map<String, InetAddress[]> loop = Map.of("s3.storage.test", at("127.0.0.1"), BUCKET + ".s3.storage.test", at("127.0.0.1"));
			try (S3Storage s = storage("http://s3.storage.test:" + b.port(), false, KEY_ID, loop)) {
				s.put(KEY, file(random(10)));
			}
			try (S3Storage s = storage("http://s3.storage.test:" + b.port(), true, KEY_ID, loop)) {
				s.put(KEY, file(random(10)));
			}
			assertThat(b.seen).extracting(FakeBucket.Seen::host, FakeBucket.Seen::path).containsExactly(
					tuple(BUCKET + ".s3.storage.test:" + b.port(), "/" + KEY),
					tuple("s3.storage.test:" + b.port(), "/" + BUCKET + "/" + KEY));
		}
	}

	/**
	 * 자격증명·리전·엔드포인트·기본 모드는 설정 값만이다: 시스템 속성·프로필 파일·인스턴스 메타데이터·프록시를 모두 다른 값으로 걸어 둬도 설정의 키·리전으로 설정의
	 * 엔드포인트에 간다. 기본 모드 auto 는 리전을 알려고 인스턴스 메타데이터를 부르고, 프록시를 타면 대상 이름을 우리 해석기가 아니라 프록시가 푼다.
	 */
	@Test
	void 자격증명_리전_엔드포인트는_설정_값만_쓰고_환경_프로필_메타데이터_프록시를_타지_않는다() throws Exception {
		try (FakeBucket b = bucket(); FakeBucket elsewhere = bucket()) {
			Path profile = Files.writeString(tmp.resolve("aws-config"), "[default]\nregion = eu-west-3\nendpoint_url = "
					+ elsewhere.endpoint() + "\naws_access_key_id = profile-key-6f2\naws_secret_access_key = profile-secret-6f2\n"
					+ "defaults_mode = auto\n");
			Map<String, String> props = new LinkedHashMap<>();
			props.put("aws.accessKeyId", "env-key-6f2");
			props.put("aws.secretAccessKey", "env-secret-6f2");
			props.put("aws.region", "eu-west-3");
			props.put("aws.endpointUrl", elsewhere.endpoint());
			props.put("aws.endpointUrlS3", elsewhere.endpoint());
			props.put("aws.defaultsMode", "auto");
			props.put("aws.ec2MetadataServiceEndpoint", elsewhere.endpoint());
			props.put("aws.configFile", profile.toString());
			props.put("aws.sharedCredentialsFile", profile.toString());
			props.put("http.proxyHost", "127.0.0.1");
			props.put("http.proxyPort", Integer.toString(elsewhere.port()));
			props.put("https.proxyHost", "127.0.0.1");
			props.put("https.proxyPort", Integer.toString(elsewhere.port()));
			props.put("http.nonProxyHosts", "none.invalid");
			Map<String, String> saved = new LinkedHashMap<>();
			props.forEach((k, v) -> saved.put(k, System.setProperty(k, v)));
			try {
				try (S3Storage s = storage(b)) {
					s.put(KEY, file(random(10)));
					assertThat(s.get(KEY)).isPresent();
					assertThat(s.check()).isEmpty();
				}
				assertThat(b.seen).isNotEmpty().allSatisfy(seen -> assertThat(seen.authorization())
					.startsWith("AWS4-HMAC-SHA256 Credential=" + KEY_ID + "/").contains("/" + REGION + "/s3/aws4_request"));
				// 엔드포인트가 비면 리전의 AWS 주소다 — 해석기가 그 이름을 받고, 시험 JVM 에서는 늘 못 푼다
				try (S3Storage s = storage("", false, KEY_ID, Map.of())) {
					Path f = file(random(10));
					assertThatThrownBy(() -> s.put(KEY, f)).isInstanceOf(IOException.class);
				}
				assertThat(asked).contains(BUCKET + ".s3." + REGION + ".amazonaws.com");
				assertThat(elsewhere.seen).isEmpty();
			}
			finally {
				saved.forEach((k, v) -> {
					if (v == null) {
						System.clearProperty(k);
					}
					else {
						System.setProperty(k, v);
					}
				});
			}
		}
	}

	@Test
	void 설정의_문자열에_시크릿이_없다() {
		S3Storage.Config c = new S3Storage.Config("http://127.0.0.1:9", REGION, BUCKET, KEY_ID, SECRET, true);
		assertThat(c.toString()).doesNotContain(SECRET).contains(BUCKET);
	}
}
