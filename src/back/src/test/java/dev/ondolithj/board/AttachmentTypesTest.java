package dev.ondolithj.board;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.apache.tika.Tika;
import org.junit.jupiter.api.Test;

/** 첨부 형식 대조표와 이름 없는 판별(2-E2 스펙 6.4, BQ23). 표본은 모두 코드로 만든 작은 바이트다. */
class AttachmentTypesTest {

	/**
	 * 1×1 무손실 WebP. 출처: Modernizr 의 webp-lossless 감지 이미지(base64
	 * {@code UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==})를 16진으로 옮긴 것.
	 */
	static final byte[] WEBP = HexFormat.of()
			.parseHex("524946461a000000574542505650384c0d0000002f00000010071011118888fe0700");

	static byte[] image(String format) throws IOException {
		var out = new ByteArrayOutputStream();
		assertThat(ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), format, out)).isTrue();
		return out.toByteArray();
	}

	static byte[] zip() throws IOException {
		var out = new ByteArrayOutputStream();
		try (var z = new ZipOutputStream(out)) {
			z.putNextEntry(new ZipEntry("a.txt"));
			z.write("첨부".getBytes(StandardCharsets.UTF_8));
			z.closeEntry();
		}
		return out.toByteArray();
	}

	static final byte[] PDF = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\ntrailer\n<<>>\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);

	static byte[] bom(byte[] bom, byte[] body) {
		var out = new byte[bom.length + body.length];
		System.arraycopy(bom, 0, out, 0, bom.length);
		System.arraycopy(body, 0, out, bom.length, body.length);
		return out;
	}

	@Test
	void 허용_확장자는_정확히_아홉이고_저장_MIME_은_확장자마다_하나() {
		assertThat(AttachmentTypes.TYPES.keySet()).containsExactlyInAnyOrder("jpg", "jpeg", "png", "gif", "webp", "pdf",
				"zip", "txt", "csv");
		var stored = AttachmentTypes.TYPES.entrySet().stream()
				.collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().stored()));
		assertThat(stored).isEqualTo(Map.of("jpg", "image/jpeg", "jpeg", "image/jpeg", "png", "image/png", "gif",
				"image/gif", "webp", "image/webp", "pdf", "application/pdf", "zip", "application/zip", "txt",
				"text/plain", "csv", "text/csv"));
		assertThat(AttachmentTypes.PREFIX).isEqualTo(65_536);
	}

	@Test
	void 대조표_판별_칸은_실제_Tika_가_이름_없이_낸_값이다() throws IOException {
		var ko = "이름,값\n가,1\n";
		var samples = Map.ofEntries(
				Map.entry("jpg JPEG 8x8", Map.entry("jpg", image("jpg"))),
				Map.entry("jpeg JPEG 8x8", Map.entry("jpeg", image("jpeg"))),
				Map.entry("png 8x8", Map.entry("png", image("png"))),
				Map.entry("gif 8x8", Map.entry("gif", image("gif"))),
				Map.entry("webp 1x1 무손실", Map.entry("webp", WEBP)),
				Map.entry("pdf 최소", Map.entry("pdf", PDF)),
				Map.entry("zip 항목 하나", Map.entry("zip", zip())),
				Map.entry("txt UTF-8 한글", Map.entry("txt", "첨부 메모\n둘째 줄\n".getBytes(StandardCharsets.UTF_8))),
				Map.entry("txt UTF-8 BOM 한글", Map.entry("txt", bom(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF},
						"첨부 메모\n".getBytes(StandardCharsets.UTF_8)))),
				Map.entry("csv UTF-8", Map.entry("csv", ko.getBytes(StandardCharsets.UTF_8))),
				Map.entry("csv MS949 13바이트", Map.entry("csv", ko.getBytes(Charset.forName("MS949")))),
				Map.entry("csv MS949 2401바이트", Map.entry("csv", rows().getBytes(Charset.forName("MS949")))),
				Map.entry("txt MS949", Map.entry("txt", "가나다라마바사\n".getBytes(Charset.forName("MS949")))),
				Map.entry("csv UTF-16LE BOM", Map.entry("csv", bom(new byte[] {(byte) 0xFF, (byte) 0xFE},
						ko.getBytes(StandardCharsets.UTF_16LE)))));
		samples.forEach((label, s) -> assertThat(AttachmentTypes.TYPES.get(s.getKey()).detected()).as(label)
				.contains(AttachmentTypes.detect(s.getValue())));
	}

	/** 엑셀 「CSV(쉼표로 분리)」를 흉내 낸 MS949 40행(\r\n). */
	static String rows() {
		var sb = new StringBuilder("이름,나이,주소,메모\r\n");
		for (int i = 0; i < 40; i++) {
			sb.append("홍길동").append(i).append(',').append(20 + i).append(",서울시 강남구 테헤란로 ").append(i)
					.append(",첨부 시험 메모입니다\r\n");
		}
		return sb.toString();
	}

	@Test
	void 판별_집합은_손으로_쓴_표와_같고_octet_stream_은_txt_csv_에만() {
		var detected = AttachmentTypes.TYPES.entrySet().stream()
				.collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().detected()));
		var text = Set.of("text/plain", "application/octet-stream");
		assertThat(detected).isEqualTo(Map.of("jpg", Set.of("image/jpeg"), "jpeg", Set.of("image/jpeg"), "png",
				Set.of("image/png"), "gif", Set.of("image/gif"), "webp", Set.of("image/webp"), "pdf",
				Set.of("application/pdf"), "zip", Set.of("application/zip"), "txt", text, "csv", text));
		AttachmentTypes.TYPES.forEach((ext, type) -> assertThat(type.accepts("application/octet-stream")).as(ext)
				.isEqualTo(ext.equals("txt") || ext.equals("csv")));
	}

	@Test
	void MS949_텍스트는_Tika_결과가_크기에_따라_갈려도_세_크기_모두_txt_csv_로_받는다() {
		var ms949 = Charset.forName("MS949");
		var small = "이름,값\n가,1\n".getBytes(ms949);
		var middle = rows().substring(0, 32).getBytes(ms949);
		var large = rows().getBytes(ms949);
		assertThat(new int[] {small.length, middle.length, large.length}).containsExactly(13, 52, 2401);
		// Tika 3.3.1 의 실제 값(결정 문서 BQ23 절) — 같은 인코딩이 크기에 따라 갈린다
		assertThat(AttachmentTypes.detect(small)).isEqualTo("application/octet-stream");
		assertThat(AttachmentTypes.detect(middle)).isEqualTo("text/plain");
		assertThat(AttachmentTypes.detect(large)).isEqualTo("application/octet-stream");
		for (var sample : new byte[][] {small, middle, large}) {
			assertThat(AttachmentTypes.TYPES.get("txt").accepts(AttachmentTypes.detect(sample))).isTrue();
			assertThat(AttachmentTypes.TYPES.get("csv").accepts(AttachmentTypes.detect(sample))).isTrue();
		}
	}

	@Test
	void 아는_시그니처의_내용을_txt_csv_이름으로_올리면_판별에서_거절된다() throws IOException {
		var mz = new byte[256];
		mz[0] = 'M';
		mz[1] = 'Z';
		mz[2] = (byte) 0x90;
		mz[4] = 0x03;
		var disguised = Map.of("MZ", mz,
				"html", "<html><script>alert(1)</script>".getBytes(StandardCharsets.UTF_8),
				"svg", "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8),
				"pdf", PDF, "zip", zip(), "png", image("png"), "jpeg", image("jpeg"), "gif", image("gif"), "webp", WEBP);
		disguised.forEach((label, bytes) -> {
			var d = AttachmentTypes.detect(bytes);
			assertThat(AttachmentTypes.TYPES.get("txt").accepts(d)).as("%s → %s", label, d).isFalse();
			assertThat(AttachmentTypes.TYPES.get("csv").accepts(d)).as("%s → %s", label, d).isFalse();
		});
		// Ruling 1 의 대가: Tika 도 모르는 바이너리는 .txt 로 받는다. 다른 확장자는 받지 않는다
		var unknown = new byte[4096];
		new Random(1).nextBytes(unknown);
		assertThat(AttachmentTypes.TYPES.get("txt").accepts(AttachmentTypes.detect(unknown))).isTrue();
		assertThat(AttachmentTypes.TYPES.get("pdf").accepts(AttachmentTypes.detect(unknown))).isFalse();
	}

	@Test
	void 선언_집합은_손으로_쓴_표와_같다() {
		var declared = AttachmentTypes.TYPES.entrySet().stream()
				.collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().declared()));
		assertThat(declared).isEqualTo(Map.of(
				"jpg", Set.of("image/jpeg"),
				"jpeg", Set.of("image/jpeg"),
				"png", Set.of("image/png"),
				"gif", Set.of("image/gif"),
				"webp", Set.of("image/webp"),
				"pdf", Set.of("application/pdf"),
				"zip", Set.of("application/zip", "application/x-zip-compressed"),
				"txt", Set.of("text/plain"),
				"csv", Set.of("text/csv", "application/vnd.ms-excel")));
	}

	@Test
	void 이름_힌트가_없어서_모르는_바이너리를_pdf_이름으로_줘도_판별은_octet_stream() {
		var bytes = new byte[4096];
		new Random(1).nextBytes(bytes);
		assertThat(AttachmentTypes.detect(bytes)).isEqualTo("application/octet-stream");
		// 이름을 주면 Tika 는 모르는 바이너리에 이름의 형식을 돌려준다 — 내용 검사가 확장자 검사로 무너진다
		assertThat(new Tika().detect(bytes, "x.pdf")).isEqualTo("application/pdf");
	}

	@Test
	void 위장_내용은_판별이_표의_어느_값과도_다르거나_그_확장자_값과_다르다() throws IOException {
		var detected = AttachmentTypes.TYPES.values().stream().flatMap(t -> t.detected().stream())
				.collect(Collectors.toSet());
		assertThat(AttachmentTypes.TYPES.get("csv").accepts(AttachmentTypes.detect(image("png")))).isFalse();
		assertThat(AttachmentTypes.TYPES.get("png").accepts(AttachmentTypes.detect(zip()))).isFalse();
		assertThat(AttachmentTypes.detect("<html><script>alert(1)</script>".getBytes(StandardCharsets.UTF_8)))
				.isEqualTo("text/html");
		var mz = new byte[256];
		mz[0] = 'M';
		mz[1] = 'Z';
		mz[2] = (byte) 0x90;
		mz[4] = 0x03;
		assertThat(AttachmentTypes.detect(mz)).isNotIn(detected);
		assertThat(AttachmentTypes.detect("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8)))
				.isNotIn(detected);
	}

	@Test
	void of_는_확장자와_선언_집합만_본다() {
		assertThat(AttachmentTypes.of("a.PNG", "image/png")).map(AttachmentTypes.Type::stored).contains("image/png");
		assertThat(AttachmentTypes.of("a.png", "IMAGE/PNG")).map(AttachmentTypes.Type::stored).contains("image/png");
		assertThat(AttachmentTypes.of("a.zip", "application/x-zip-compressed")).map(AttachmentTypes.Type::stored)
				.contains("application/zip");
		assertThat(AttachmentTypes.of("a.csv", "application/vnd.ms-excel")).map(AttachmentTypes.Type::stored)
				.contains("text/csv");

		assertThat(AttachmentTypes.of("a.png", "application/pdf")).isEmpty();
		assertThat(AttachmentTypes.of("a.exe", "application/octet-stream")).isEmpty();
		assertThat(AttachmentTypes.of("noext", "text/plain")).isEmpty();
		assertThat(AttachmentTypes.of("a.", "text/plain")).isEmpty();
		assertThat(AttachmentTypes.of("a.png", null)).isEmpty();
		assertThat(AttachmentTypes.of("a.png", "")).isEmpty();
		assertThat(AttachmentTypes.of("a.png", "image/png; charset=x")).isEmpty();
		assertThat(AttachmentTypes.of("a.txt", "application/octet-stream")).isEmpty();
	}
}
