package dev.ondolithj.shared;

import jakarta.servlet.http.HttpServletRequest;
import java.io.FileNotFoundException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.hc.client5.http.DnsResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.defaultsmode.DefaultsMode;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.http.apache5.ProxyConfiguration;
import software.amazon.awssdk.profiles.ProfileFile;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * 업로드 버킷 하나(6-F2, A-210·FR-717). 키는 stored_path 그대로다. 버킷 쪽 설정(ACL·암호화·저장 등급)은 받지 않는다.
 * <ul>
 * <li>메타데이터 대역 판정({@link MetadataAddress})은 HTTP 클라이언트의 이름 해석기 안이다 — 재시도·IP 리터럴도 지난다(S3StorageTest). 답 하나라도 대역이면
 * 전체를 거부한다. 프록시는 쓰지 않는다: 프록시를 타면 대상 이름을 프록시가 풀어 판정을 비껴간다.</li>
 * <li>자격증명·리전·엔드포인트는 설정 값만이다. 기본 체인·리전 체인·프로필 파일·기본 모드 auto(인스턴스 메타데이터를 부른다)를 타지 않게 모두 명시한다. 엔드포인트가 비면
 * 리전의 AWS S3 주소를 우리가 넣는다 — 비워 두면 SDK 가 환경 변수의 엔드포인트를 읽는다.</li>
 * <li>체크섬은 요구될 때만(S3 호환 저장소가 모르는 머리를 거부한다). 무결성은 TLS 와 SigV4 가 지킨다. 리다이렉트는 따라가지 않는다(SDK 의 Apache 설정).</li>
 * </ul>
 * ponytail: 엔드포인트가 비면 aws 파티션(amazonaws.com)만이다. 중국·GovCloud 같은 다른 파티션은 엔드포인트 칸에 주소를 넣는다.
 */
public final class S3Storage implements Storage, AutoCloseable {

	private static final Logger log = LoggerFactory.getLogger(S3Storage.class);

	/** 연결 확인에서 없는 키를 「없다」 대신 거부로 답했다 — AWS 에서 키에 s3:ListBucket 이 없다. */
	public static final String LIST_BUCKET = "s3:ListBucket";

	/** 연결 확인의 시험 객체 접두사. 업로드 키(연도·media/·attachments/·products/)와 겹치지 않는다. */
	static final String CHECK_PREFIX = "ondolith-j-check/";

	/** 서비스 오류 코드로 그대로 낼 수 있는 꼴. 그 밖은 서버가 넣은 글자라 내지 않는다(Http + 상태 코드). */
	private static final Pattern CODE = Pattern.compile("[A-Za-z0-9]{1,64}");

	/** 한 호출(재시도 포함)의 시한. 첨부 상한 20 MiB 올리기가 들어가고 CloudFront 응답 시한(60초) 안이다. */
	static final Duration CALL = Duration.ofSeconds(55);

	/** A-210 칸(storage.s3.*). endpoint 는 빈 값이거나 scheme://호스트[:포트]. */
	public record Config(String endpoint, String region, String bucket, String accessKey, String secretKey,
			boolean pathStyle) {

		/** 버킷으로 요청할 수 있는가 — 리전·버킷·키 둘이 있다. 엔드포인트는 비어도 된다(AWS S3). */
		public boolean complete() {
			return !region.isEmpty() && !bucket.isEmpty() && !accessKey.isEmpty() && !secretKey.isEmpty();
		}

		@Override
		public String toString() {
			return "Config[endpoint=" + endpoint + ", region=" + region + ", bucket=" + bucket + ", pathStyle=" + pathStyle + "]";
		}
	}

	/** 이름 해석. 운영은 JDK 해석기, 시험은 주입한다. */
	interface Lookup {

		InetAddress[] all(String host) throws UnknownHostException;
	}

	/** 메타데이터 대역으로 풀리는 이름. 이름·주소를 싣지 않는다. 해석 실패라 SDK 가 닿지 못함으로 다룬다. */
	static final class Blocked extends UnknownHostException {

		Blocked() {
			super("메타데이터 대역으로 풀리는 저장소 주소");
		}
	}

	private final S3Client s3;

	private final String bucket;

	public S3Storage(Config config) {
		this(config, InetAddress::getAllByName);
	}

	S3Storage(Config config, Lookup lookup) {
		this.bucket = config.bucket();
		DnsResolver guarded = new DnsResolver() {

			@Override
			public InetAddress[] resolve(String host) throws UnknownHostException {
				InetAddress[] all = lookup.all(host);
				if (Arrays.stream(all).anyMatch(MetadataAddress::is)) {
					throw new Blocked();
				}
				// 판정한 그 주소로 접속한다. null 을 돌려주면 Apache 가 풀지 않은 주소로 넘겨 JDK 가 다시 푼다
				return all;
			}

			@Override
			public String resolveCanonicalHostname(String host) {
				// Kerberos 용 역조회 — 쓰지 않는다. 조회하지 않고 그대로 준다
				return host;
			}
		};
		String endpoint = config.endpoint().isEmpty() ? "https://s3." + config.region() + ".amazonaws.com" : config.endpoint();
		this.s3 = S3Client.builder()
			.httpClientBuilder(Apache5HttpClient.builder()
				.dnsResolver(guarded)
				.proxyConfiguration(ProxyConfiguration.builder().useSystemPropertyValues(false).useEnvironmentVariableValues(false).build())
				.connectionTimeout(Duration.ofSeconds(5))
				.socketTimeout(Duration.ofSeconds(30)))
			.credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(config.accessKey(), config.secretKey())))
			.region(Region.of(config.region()))
			.endpointOverride(URI.create(endpoint))
			.forcePathStyle(config.pathStyle())
			.requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
			.responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
			.defaultsMode(DefaultsMode.STANDARD)
			.dualstackEnabled(false)
			.fipsEnabled(false)
			.crossRegionAccessEnabled(false)
			.overrideConfiguration(o -> o.defaultProfileFile(ProfileFile.aggregator().build()).apiCallTimeout(CALL))
			.build();
	}

	@Override
	public void put(String key, Path file) throws IOException {
		try {
			s3.putObject(b -> b.bucket(bucket).key(key), RequestBody.fromFile(file));
		}
		catch (SdkException e) {
			throw new IOException("버킷에 두지 못했습니다: " + key, e);
		}
	}

	/**
	 * 연 스트림을 시한을 정해 올리고, 버킷이 둔 크기(HEAD)가 length 와 같을 때만 돌아온다 — 부르는 쪽은 그 뒤에 로컬을 지운다(옮기기·자동 백업, 6-F3 검토 I-1).
	 * 2xx 만 믿지 않는다. 부르는 쪽이 링크를 따라가지 않고 연다.
	 * ponytail: 스트림이 mark/reset 을 못 해 SDK 가 다시 보내지 못한다(503 등 다시 보낼 만한 오류도 IllegalStateException 으로 끝난다, StorageApiTest) — 실패는
	 * 로컬에 남아 다음 번에 다시 보낸다. 재시도가 필요해지면 파일 경로로 올린다(링크를 따라가지 않게 연 채널을 넘길 방법을 찾은 뒤).
	 */
	void put(String key, InputStream body, long length, Duration timeout) throws IOException {
		long stored;
		try {
			s3.putObject(b -> b.bucket(bucket).key(key).overrideConfiguration(o -> o.apiCallTimeout(timeout)),
					RequestBody.fromInputStream(body, length));
			stored = s3.headObject(b -> b.bucket(bucket).key(key).overrideConfiguration(o -> o.apiCallTimeout(timeout))).contentLength();
		}
		catch (SdkException e) {
			throw new IOException("버킷에 두지 못했습니다: " + key, e);
		}
		if (stored != length) {
			throw new IOException("버킷에 둔 크기가 다릅니다: " + key + " (" + stored + " / " + length + " 바이트)");
		}
	}

	/** HEAD 로 있는지·길이·수정 시각만 본다. 몸은 getInputStream 이 연다 — 열어 둔 채 읽지 않은 응답이 연결 풀을 붙잡지 않게. */
	@Override
	public Optional<Resource> get(String key) {
		HeadObjectResponse h;
		try {
			h = s3.headObject(b -> b.bucket(bucket).key(key));
		}
		catch (S3Exception e) {
			if (e.statusCode() == 404) {
				return Optional.empty();
			}
			throw new UncheckedIOException(new IOException("버킷에서 읽지 못했습니다: " + key, e));
		}
		catch (SdkException e) {
			throw new UncheckedIOException(new IOException("버킷에서 읽지 못했습니다: " + key, e));
		}
		Obj obj = new Obj(key, h.contentLength(), h.lastModified());
		HttpServletRequest r = request();
		String range = r == null ? null : r.getHeader(HttpHeaders.RANGE);
		// 여러 구간이면 Spring 이 구간마다 몸을 처음부터 받는다(익명 경로) — 구간을 무시하고 전체 200 이다(RFC 9110 14.2). Spring 은 InputStreamResource 에
		// Range 를 적용하지 않는다(길이 머리 없이 chunked 로 나간다)
		return Optional.of(range != null && range.contains(",") ? new InputStreamResource(obj) : obj);
	}

	@Override
	public void delete(String key) throws IOException {
		delete(key, CALL);
	}

	/** 시한을 줄여 지운다(지우기 묶음의 남은 시간, FileStorage.deleteAll). */
	void delete(String key, Duration timeout) throws IOException {
		try {
			s3.deleteObject(b -> b.bucket(bucket).key(key).overrideConfiguration(o -> o.apiCallTimeout(timeout)));
		}
		catch (SdkException e) {
			throw new IOException("버킷에서 지우지 못했습니다: " + key, e);
		}
	}

	/**
	 * 연결 확인(A-210): 시험 객체를 쓰고·읽고·지운 뒤, 지운 키가 「없다」(404)로 오는지 본다 — 사이트가 부르는 셋 그대로다. 통과면 빈 값, 버킷이 거부했으면
	 * 서비스 오류 코드(없는 키를 거부로 답하면 {@link #LIST_BUCKET}). 닿지 못하면 IOException 이다. 로그에는 예외 종류만 남긴다(주소·서버 문장 없음).
	 */
	public Optional<String> check() throws IOException {
		String key = CHECK_PREFIX + UUID.randomUUID();
		byte[] body = "ondolith-j".getBytes(StandardCharsets.US_ASCII);
		try {
			s3.putObject(b -> b.bucket(bucket).key(key), RequestBody.fromBytes(body));
			byte[] got;
			try (ResponseInputStream<GetObjectResponse> in = s3.getObject(b -> b.bucket(bucket).key(key))) {
				got = in.readAllBytes();
			}
			catch (SdkException | IOException e) {
				// 읽기가 실패해도 시험 객체를 한 번 지워 본다. 그 실패는 읽기 오류 뒤에 묻는다
				try {
					s3.deleteObject(b -> b.bucket(bucket).key(key));
				}
				catch (SdkException d) {
					e.addSuppressed(d);
				}
				throw e;
			}
			s3.deleteObject(b -> b.bucket(bucket).key(key));
			if (!Arrays.equals(got, body)) {
				return Optional.of("ObjectMismatch");
			}
			try {
				s3.headObject(b -> b.bucket(bucket).key(key));
				return Optional.of("ObjectNotDeleted");
			}
			catch (S3Exception e) {
				// AWS 는 키에 s3:ListBucket 이 없으면 없는 객체를 403 으로 답한다 — 그러면 지워진 파일이 404 가 아니라 500 이 된다
				return e.statusCode() == 404 ? Optional.empty() : Optional.of(LIST_BUCKET);
			}
		}
		catch (S3Exception e) {
			String code = e.awsErrorDetails() == null ? null : e.awsErrorDetails().errorCode();
			return Optional.of(code != null && CODE.matcher(code).matches() ? code : "Http" + e.statusCode());
		}
		catch (SdkException | IOException e) {
			log.warn("파일 저장소 연결 확인: 닿지 못함 ({})", causes(e));
			throw e instanceof IOException io ? io : new IOException("저장소에 닿지 못했습니다", e);
		}
	}

	/** 지금 요청. 서빙 밖(연결 확인·시험)이면 null 이다. */
	private static HttpServletRequest request() {
		return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a ? a.getRequest() : null;
	}

	/** 예외 종류만 원인 차례대로(메시지에는 주소가 있다). */
	static String causes(Throwable t) {
		return Stream.iterate(t, c -> c != null, Throwable::getCause).map(c -> c.getClass().getSimpleName())
			.collect(Collectors.joining(" ← "));
	}

	@Override
	public void close() {
		s3.close();
	}

	/**
	 * 버킷 객체. 길이·수정 시각은 HEAD 의 메타데이터다 — Spring 이 Range 구간과 200 의 Content-Length 를 contentLength() 로 만든다(기본 구현은 몸을 끝까지
	 * 읽어 센다).
	 * ponytail: 한 구간 Range 는 getInputStream 의 처음부터 받아 구간 앞을 건너뛴다(Spring 의 copyRange). 첨부 상한이 20 MiB 라 받아들인다 — 큰 파일을
	 * 버킷에 둘 때 버킷에 Range 를 보내는 Resource 로 바꾼다. 여러 구간은 get 이 전체 200 으로 돌린다.
	 */
	private final class Obj extends AbstractResource {

		private final String key;

		private final long length;

		private final Instant modified;

		Obj(String key, long length, Instant modified) {
			this.key = key;
			this.length = length;
			this.modified = modified;
		}

		/** 끝까지 읽지 않고 닫으면 연결을 버린다(abort) — 남은 몸을 받아 버리지 않는다. */
		@Override
		public InputStream getInputStream() throws IOException {
			HttpServletRequest r = request();
			if (r != null && "HEAD".equals(r.getMethod())) {
				// HEAD 에도 Spring 은 몸을 읽어 버린다 — 버킷에 GET 을 보내지 않게 빈 몸이다(길이 머리는 contentLength). Range 가 있으면 구간 앞을
				// 건너뛰므로(copyRange 는 덜 건너뛰면 던진다) 건너뛰기는 다 된 것으로 답한다
				return new InputStream() {

					@Override
					public int read() {
						return -1;
					}

					@Override
					public long skip(long n) {
						return n;
					}
				};
			}
			ResponseInputStream<GetObjectResponse> body;
			try {
				body = s3.getObject(b -> b.bucket(bucket).key(key));
			}
			catch (S3Exception e) {
				if (e.statusCode() == 404) {
					throw new FileNotFoundException("버킷에 없습니다: " + key);
				}
				throw new IOException("버킷에서 읽지 못했습니다: " + key, e);
			}
			catch (SdkException e) {
				throw new IOException("버킷에서 읽지 못했습니다: " + key, e);
			}
			return new FilterInputStream(body) {

				private boolean end;

				@Override
				public int read() throws IOException {
					int n = super.read();
					end |= n < 0;
					return n;
				}

				@Override
				public int read(byte[] b, int off, int len) throws IOException {
					int n = super.read(b, off, len);
					end |= n < 0;
					return n;
				}

				@Override
				public void close() throws IOException {
					if (!end) {
						body.abort();
					}
					super.close();
				}
			};
		}

		@Override
		public long contentLength() {
			return length;
		}

		@Override
		public long lastModified() {
			return modified.toEpochMilli();
		}

		@Override
		public boolean exists() {
			return true;
		}

		@Override
		public String getDescription() {
			return "버킷 객체 [" + key + "]";
		}
	}
}
