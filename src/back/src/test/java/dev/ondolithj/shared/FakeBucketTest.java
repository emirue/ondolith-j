package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 가짜 버킷이 너그럽지 않은지(6-F2 R4): 꼴이 틀린 몸·체크섬 머리·서명 없는 요청을 받지 않고, aws-chunked 는 청크 서명 줄을 빼고 푼다. */
class FakeBucketTest {

	static final String SIG = "0".repeat(64);

	static final String AUTH = "AWS4-HMAC-SHA256 Credential=" + S3StorageTest.KEY_ID + "/20261217/" + S3StorageTest.REGION
			+ "/s3/aws4_request, SignedHeaders=host;x-amz-content-sha256;x-amz-date, Signature=" + SIG;

	final HttpClient http = HttpClient.newHttpClient();

	HttpResponse<String> put(FakeBucket b, Map<String, String> headers, String body) throws Exception {
		HttpRequest.Builder r = HttpRequest.newBuilder(URI.create(b.endpoint() + "/" + b.bucket + "/k"))
			.PUT(HttpRequest.BodyPublishers.ofString(body));
		headers.forEach(r::header);
		return http.send(r.build(), HttpResponse.BodyHandlers.ofString());
	}

	static String chunk(String data) {
		return Integer.toHexString(data.getBytes(StandardCharsets.UTF_8).length) + ";chunk-signature=" + SIG + "\r\n" + data + "\r\n";
	}

	@Test
	void 꼴이_맞는_aws_chunked_는_청크_서명을_빼고_푼다() throws Exception {
		try (FakeBucket b = S3StorageTest.bucket()) {
			String body = chunk("hello ") + chunk("world") + "0;chunk-signature=" + SIG + "\r\n\r\n";
			HttpResponse<String> r = put(b, Map.of("Authorization", AUTH, "X-Amz-Date", "20261217T000000Z", "x-amz-content-sha256",
					"STREAMING-AWS4-HMAC-SHA256-PAYLOAD", "Content-Encoding", "aws-chunked", "x-amz-decoded-content-length", "11"), body);
			assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
			assertThat(new String(b.object("k").orElseThrow(), StandardCharsets.UTF_8)).isEqualTo("hello world");
		}
	}

	@Test
	void 꼴이_틀린_몸과_체크섬_머리와_서명_없는_요청은_받지_않는다() throws Exception {
		Map<String, String> base = Map.of("Authorization", AUTH, "X-Amz-Date", "20261217T000000Z");
		String good = chunk("hello") + "0;chunk-signature=" + SIG + "\r\n\r\n";
		Map<String, Map<String, String>> cases = Map.of(
				"XAmzContentSHA256Mismatch", Map.of("x-amz-content-sha256", "a".repeat(64)),
				"DecodedLengthMismatch", Map.of("x-amz-content-sha256", "STREAMING-AWS4-HMAC-SHA256-PAYLOAD", "Content-Encoding",
						"aws-chunked", "x-amz-decoded-content-length", "6"),
				"MissingAwsChunked", Map.of("x-amz-content-sha256", "STREAMING-AWS4-HMAC-SHA256-PAYLOAD",
						"x-amz-decoded-content-length", "5"),
				"UnsupportedContentSha256", Map.of("x-amz-content-sha256", "STREAMING-UNSIGNED-PAYLOAD-TRAILER"),
				"UnexpectedChecksum", Map.of("x-amz-content-sha256", "UNSIGNED-PAYLOAD", "x-amz-checksum-crc32", "AAAAAA=="));
		try (FakeBucket b = S3StorageTest.bucket()) {
			for (var c : cases.entrySet()) {
				Map<String, String> h = new HashMap<>(base);
				h.putAll(c.getValue());
				HttpResponse<String> r = put(b, h, good);
				assertThat(r.statusCode()).as(c.getKey()).isEqualTo(400);
				assertThat(r.body()).as(c.getKey()).contains("<Code>" + c.getKey() + "</Code>");
			}
			// 청크 서명이 없는 청크
			HttpResponse<String> r = put(b, Map.of("Authorization", AUTH, "X-Amz-Date", "20261217T000000Z", "x-amz-content-sha256",
					"STREAMING-AWS4-HMAC-SHA256-PAYLOAD", "Content-Encoding", "aws-chunked", "x-amz-decoded-content-length", "5"),
					"5\r\nhello\r\n0\r\n\r\n");
			assertThat(r.body()).contains("<Code>BadChunk</Code>");
			// 서명 없음·다른 키
			assertThat(put(b, Map.of("x-amz-content-sha256", "UNSIGNED-PAYLOAD"), "x").statusCode()).isEqualTo(403);
			assertThat(put(b, Map.of("Authorization", AUTH.replace(S3StorageTest.KEY_ID, "other"), "X-Amz-Date", "20261217T000000Z",
					"x-amz-content-sha256", "UNSIGNED-PAYLOAD"), "x").body()).contains("<Code>InvalidAccessKeyId</Code>");
			assertThat(b.keys()).isEmpty();
		}
	}
}
