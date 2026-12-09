package dev.ondolithj.shared;

import static dev.ondolithj.shared.Photo.Reason.MEMORY;
import static dev.ondolithj.shared.Photo.Reason.MISMATCH;
import static dev.ondolithj.shared.Photo.Reason.PIXELS;
import static dev.ondolithj.shared.Photo.Reason.UNREADABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.Color;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.WritableRaster;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;

import com.twelvemonkeys.imageio.stream.ByteArrayImageInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** 사진 처리(1-C3 스펙 4절, 13.1). Spring 없음 — 입력은 시험이 코드로 만든다(고정 바이너리를 커밋하지 않는다). */
class PhotoTest {

	static final long PLENTY = 1L << 40;

	@TempDir
	Path dir;

	@Test
	void JPEG_4000x3000_은_1920x1440_JPEG_이고_APP1_이_없다() throws IOException {
		Path out = out();
		var r = Photo.process(withExif(jpeg(4000, 3000), 1), "image/jpeg", () -> PLENTY, out, out());
		assertThat(r).isEqualTo(new Photo.Ok("image/jpeg", 1920, 1440, Files.size(out)));
		byte[] got = Files.readAllBytes(out);
		assertThat(markers(got)).isNotEmpty().doesNotContain(0xE1);
		assertThat(read(got).getWidth()).isEqualTo(1920);
	}

	@Test
	void 작은_PNG_는_크기가_같고_바이트가_다르며_투명이_남는다() throws IOException {
		BufferedImage img = new BufferedImage(1000, 800, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < 800; y++)
			for (int x = 0; x < 1000; x++)
				img.setRGB(x, y, 0xFF336699);
		img.setRGB(10, 20, 0x00000000);
		// JDK 인코더는 같은 화소를 같은 바이트로 낸다 — 입력에 tEXt 를 끼워 「그대로 복사」와 「다시 인코딩」이 갈리게 한다
		byte[] png = encode(img, "png");
		byte[] in = concat(Arrays.copyOf(png, 33), chunk("tEXt", "Comment\0x".getBytes(StandardCharsets.US_ASCII)),
				Arrays.copyOfRange(png, 33, png.length));
		Path out = out();
		var r = Photo.process(in, "image/png", () -> PLENTY, out, out());
		assertThat(r).isEqualTo(new Photo.Ok("image/png", 1000, 800, Files.size(out)));
		byte[] got = Files.readAllBytes(out);
		assertThat(got).isNotEqualTo(in);
		BufferedImage back = read(got);
		assertThat(back.getRGB(10, 20) >>> 24).isZero();
		assertThat(back.getRGB(11, 20) >>> 24).isEqualTo(0xFF);
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 2, 3, 4, 5, 6, 7, 8 })
	void 방향_여덟_가지가_픽셀과_크기에_반영된다(int o) throws IOException {
		BufferedImage back = processQuadrants(withExif(quadrants(), o));
		int w = o >= 5 ? 32 : 64, h = o >= 5 ? 64 : 32;
		assertThat(back.getWidth()).as("폭").isEqualTo(w);
		assertThat(back.getHeight()).as("높이").isEqualTo(h);
		for (int[] c : new int[][] { { 4, 4 }, { w - 5, 4 }, { 4, h - 5 }, { w - 5, h - 5 } }) {
			int[] s = stored(o, c[0], c[1]);
			assertClose(back.getRGB(c[0], c[1]), quadrant(s[0], s[1]), "방향 " + o + " 화면 " + c[0] + "," + c[1]);
		}
	}

	@Test
	void 방향_없음_0_9_깨진_EXIF_는_1로_본다() throws IOException {
		// 잘린 IFD 는 TIFFReader 가 「항목 없음」으로 읽는다, 바이트 순서 표지 XX 는 IIOException 을 낸다(예외 갈래)
		byte[] broken = insertAfterSoi(quadrants(), segment(0xE1, concat("Exif\0\0".getBytes(StandardCharsets.US_ASCII),
				new byte[] { 'M', 'M', 0, 42, 0, 0, 0, 8, 0 })));
		byte[] badOrder = insertAfterSoi(quadrants(), segment(0xE1, concat("Exif\0\0".getBytes(StandardCharsets.US_ASCII),
				new byte[] { 'X', 'X', 0, 42, 0, 0, 0, 8, 0, 0 })));
		for (byte[] in : List.of(quadrants(), withExif(quadrants(), 0), withExif(quadrants(), 9), broken, badOrder)) {
			BufferedImage back = processQuadrants(in);
			assertThat(back.getWidth()).isEqualTo(64);
			assertThat(back.getHeight()).isEqualTo(32);
			assertClose(back.getRGB(4, 4), Color.RED, "왼쪽 위");
			assertClose(back.getRGB(59, 27), Color.WHITE, "오른쪽 아래");
		}
	}

	@Test
	void 입력의_COM_APPn_꼬리_표지가_결과에_없다() throws IOException {
		byte[] mark = "<script>x</script>".getBytes(StandardCharsets.US_ASCII);
		byte[] in = concat(insertAfterSoi(jpeg(300, 200), segment(0xFE, mark), segment(0xEC, mark)), mark);
		assertThat(new String(in, StandardCharsets.ISO_8859_1)).contains("<script");
		Path out = out();
		assertThat(Photo.process(in, "image/jpeg", () -> PLENTY, out, out())).isInstanceOf(Photo.Ok.class);
		assertThat(new String(Files.readAllBytes(out), StandardCharsets.ISO_8859_1)).doesNotContain("<script");
	}

	@Test
	void 선언과_내용이_다르면_MISMATCH() throws IOException {
		BufferedImage img = new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB);
		assertThat(run(jpeg(40, 30), "image/png", () -> PLENTY)).isEqualTo(bad(MISMATCH));
		assertThat(run(encode(img, "png"), "image/jpeg", () -> PLENTY)).isEqualTo(bad(MISMATCH));
		assertThat(run(encode(img, "gif"), "image/png", () -> PLENTY)).isEqualTo(bad(MISMATCH));
	}

	@Test
	void 빈_바이트와_잡음은_UNREADABLE() throws IOException {
		byte[] noise = new byte[1000];
		new Random(7).nextBytes(noise);
		assertThat(run(new byte[0], "image/jpeg", () -> PLENTY)).isEqualTo(bad(UNREADABLE));
		assertThat(run(noise, "image/png", () -> PLENTY)).isEqualTo(bad(UNREADABLE));
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void 디코더_예외는_클래스_이름만_WARN_한_줄로_남는다(CapturedOutput out) throws IOException {
		assertThat(run(brokenPng(400, 300), "image/png", () -> PLENTY)).isEqualTo(bad(UNREADABLE));
		// 예외 메시지·스택은 남기지 않는다(입력에서 온 값이 섞일 수 있다)
		assertThat(out.getAll()).containsPattern("WARN.*사진 거부\\(읽기\\): javax\\.imageio\\.IIOException\\R")
			.doesNotContain("\tat ");
	}

	@Test
	void 화소_상한은_디코드_전이다() throws IOException {
		assertThat(run(brokenPng(8000, 6000), "image/png", () -> PLENTY)).isEqualTo(bad(PIXELS));
		// 같은 망가진 본문이라도 화소가 상한 안이면 디코드해서 UNREADABLE 이다(위 PIXELS 가 디코드 전이라는 대조)
		assertThat(run(brokenPng(400, 300), "image/png", () -> PLENTY)).isEqualTo(bad(UNREADABLE));

		byte[] j = jpeg(64, 32);
		int sof = indexOfMarker(j, 0xC0);
		ByteBuffer.wrap(j, sof + 5, 4).putShort((short) 6000).putShort((short) 8000);
		byte[] cut = Arrays.copyOf(j, indexOfMarker(j, 0xDA) + 20);
		assertThat(run(cut, "image/jpeg", () -> PLENTY)).isEqualTo(bad(PIXELS));
	}

	@Test
	void 메모리_거부는_디코드_전이다() throws IOException {
		assertThat(run(brokenPng(2000, 1500), "image/png", () -> 1)).extracting(r -> ((Photo.Bad) r).reason())
			.isEqualTo(MEMORY);
	}

	@Test
	void 첫_값이_넉넉하면_공급자를_한_번만_부른다() throws IOException {
		var av = new Seq(PLENTY);
		var r = run(jpeg(2000, 1500), "image/jpeg", av);
		assertThat(r).isInstanceOf(Photo.Ok.class).extracting(x -> ((Photo.Ok) x).width()).isEqualTo(1920);
		assertThat(av.calls).isEqualTo(1);
	}

	@Test
	void 첫_값이_모자라고_둘째가_넉넉하면_1920_으로_Ok_공급자_두_번() throws IOException {
		var av = new Seq(1, PLENTY);
		var r = (Photo.Ok) run(jpeg(2000, 1500), "image/jpeg", av);
		assertThat(r.width()).isEqualTo(1920);
		assertThat(r.height()).isEqualTo(1440);
		assertThat(av.calls).isEqualTo(2);
	}

	@Test
	void 두_값이_모두_모자라면_MEMORY_공급자_두_번_숫자를_싣는다() throws IOException {
		var av = new Seq(10, 20);
		var r = run(brokenPng(2000, 1500), "image/png", av);
		// PNG 는 원본 폭 줄 셋을 더한다(m-3). 띠 524줄(4 MiB / (2000 × 4))
		assertThat(r).isEqualTo(
				new Photo.Bad(MEMORY, Photo.need(band(2000, 1500, 4), 1, 1920L * 1440, 3L * 2000 * 4), 10, 20));
		assertThat(av.calls).isEqualTo(2);
	}

	@Test
	void 경계는_필요량의_5_4_배면_통과_1_작으면_거부() throws IOException {
		// 색 JPEG 의 첫 형은 TYPE_3BYTE_BGR 이라 화소당 3 바이트, 2000×1500 은 s=1 — 띠 699줄 × 2000 × 3
		long need = Photo.need(band(2000, 1500, 3), 1, 1920L * 1440, 0);
		assertThat(need % 4).isZero();
		long edge = need * 5 / 4;
		assertThat(run(jpeg(2000, 1500), "image/jpeg", new Seq(edge - 1, edge))).isInstanceOf(Photo.Ok.class);
		assertThat(run(jpeg(2000, 1500), "image/jpeg", new Seq(edge - 1, edge - 1)))
			.isEqualTo(new Photo.Bad(MEMORY, need, edge - 1, edge - 1));
	}

	@Test
	void 필요량은_띠_벌_수_결과_한_벌_디코더_여유_8MiB() {
		assertThat(Photo.need(4_000_000, 1, 2_764_800, 0)).isEqualTo(4_000_000L + 2_764_800L * 4 + 8_388_608);
		assertThat(Photo.need(4_000_000, 2, 2_764_800, 0)).isEqualTo(4_000_000L * 2 + 2_764_800L * 4 + 8_388_608);
		assertThat(Photo.need(4_000_000, 1, 2_764_800, 1234)).isEqualTo(4_000_000L + 2_764_800L * 4 + 1234 + 8_388_608);
		// 스펙 4.4.3 표의 한 줄: JPEG 4000×3000 sRGB — 띠 699줄(2000 × 699 × 3), 결과 1920×1440
		assertThat(Photo.need(4_194_000, 1, 1920L * 1440, 0)).isEqualTo(23_641_808L);
	}

	@Test
	void 점진식_JPEG_는_원본_계수_버퍼를_필요량에_더한다() throws IOException {
		byte[] in = progressive(2000, 1500);
		assertThat(markers(in)).contains(0xC2);
		// JDK 쓰개는 4:2:0 — Y 250×188 블록, Cb·Cr 125×94 블록, 블록마다 128 바이트(원본 화소 × 약 3). s=1 이라 펼칠 크기는 원본
		long coef = (250L * 188 + 2 * 125L * 94) * 128;
		// 점진식은 한 띠 = 전체(2000 × 1500 × 3)
		long need = Photo.need(2000L * 1500 * 3, 1, 1920L * 1440, coef);
		assertThat(need % 4).isZero();
		long edge = need * 5 / 4;
		assertThat(run(in, "image/jpeg", new Seq(edge - 1, edge - 1)))
			.isEqualTo(new Photo.Bad(MEMORY, need, edge - 1, edge - 1));
		assertThat(run(in, "image/jpeg", new Seq(edge))).isInstanceOf(Photo.Ok.class);
	}

	@Test
	void 계수_버퍼는_SOF_의_성분_표본으로_센다() {
		// 16×16 은 성분마다 2×2 블록. 4:4:4 점진식은 원본 화소 × 6, 회색 점진식은 × 2
		assertThat(Photo.jpegScan(header(0xC2, new int[] { 0x11, 0x11, 0x11 }, 3)))
			.isEqualTo(new Photo.JpegScan(3 * 4 * 128, 1));
		assertThat(Photo.jpegScan(header(0xC2, new int[] { 0x11 }, 1))).isEqualTo(new Photo.JpegScan(4 * 128, 1));
		// 4:2:0 점진식: Y 2×2 블록, Cb·Cr 은 표본 계수만큼 올림해 1×1
		assertThat(Photo.jpegScan(header(0xC2, new int[] { 0x22, 0x11, 0x11 }, 3)))
			.isEqualTo(new Photo.JpegScan((4 + 1 + 1) * 128, 1));
		// 8×8 4:2:0: Y 는 1×1 블록이지만 표본 계수 2 의 배수로 올려 2×2
		assertThat(Photo.jpegScan(header(0xC2, 8, new int[] { 0x22, 0x11, 0x11 }, 3)))
			.isEqualTo(new Photo.JpegScan((4 + 1 + 1) * 128, 1));
		// 기본식이라도 첫 스캔의 성분이 SOF 보다 적으면(비 인터리브) libjpeg 가 같은 버퍼를 잡는다
		assertThat(Photo.jpegScan(header(0xC0, new int[] { 0x11, 0x11, 0x11 }, 1)))
			.isEqualTo(new Photo.JpegScan(3 * 4 * 128, 1));
		// 기본식 인터리브는 버퍼가 없다
		assertThat(Photo.jpegScan(header(0xC0, new int[] { 0x11, 0x11, 0x11 }, 3))).isEqualTo(new Photo.JpegScan(0, 1));
	}

	@Test
	void SOS_가_100_개를_넘으면_디코드_전에_UNREADABLE() throws IOException {
		byte[] j = progressive(64, 32);
		// JDK 쓰개는 libjpeg jpeg_simple_progression 의 YCbCr 스캔 순서 — 10 개
		assertThat(Photo.jpegScan(j).scans()).isEqualTo(10);
		byte[] at = repeatLastScan(j, 90), over = repeatLastScan(j, 91);
		assertThat(Photo.jpegScan(at).scans()).isEqualTo(100);
		assertThat(Photo.jpegScan(over).scans()).isEqualTo(101);
		// 상한 안이면 디코더가 받는다(같은 스캔 되풀이는 libjpeg 경고일 뿐) — 거부는 셈이 한다
		assertThat(run(at, "image/jpeg", () -> PLENTY)).isInstanceOf(Photo.Ok.class);
		// 디코드 전: 가용량이 모자라도 넘친 스캔이 먼저다
		assertThat(run(at, "image/jpeg", () -> 1)).extracting(r -> ((Photo.Bad) r).reason()).isEqualTo(MEMORY);
		assertThat(run(over, "image/jpeg", () -> 1)).isEqualTo(bad(UNREADABLE));
		assertThat(run(over, "image/jpeg", () -> PLENTY)).isEqualTo(bad(UNREADABLE));
	}

	@Test
	void 길이_2_미만_세그먼트로_훑기를_멈춘_파일은_처리되지_않는다() throws IOException {
		// 훑기가 멈추면 SOS 상한과 계수 버퍼 셈이 꺼진다. 스캔 사이의 FF FE 00 00 은 libjpeg 가 넘기고 계속 읽어 101 스캔이 Ok 였다
		// (고치기 전) — 길이 2 미만은 자리와 무관하게 거부
		byte[] over = repeatLastScan(progressive(64, 32), 91);
		int first = indexOfMarker(over, 0xDA), second = first + 2;
		while ((over[second] & 255) != 0xFF || (over[second + 1] & 255) != 0xDA)
			second++;
		for (byte[] seg : new byte[][] { { (byte) 0xFF, (byte) 0xFE, 0, 0 }, { (byte) 0xFF, (byte) 0xFE, 0, 1 },
				{ (byte) 0xFF, (byte) 0xE5, 0, 0 } })
			for (int at : new int[] { 2, first, second }) {
				byte[] in = concat(Arrays.copyOf(over, at), seg, Arrays.copyOfRange(over, at, over.length));
				assertThat(run(in, "image/jpeg", () -> PLENTY)).as("%d 자리 %s", at, Arrays.toString(seg))
					.isEqualTo(bad(UNREADABLE));
			}
	}

	@Test
	void 표지_훑기는_잘린_파일과_파일_밖_길이에_안전하다() throws IOException {
		byte[] j = progressive(64, 32);
		int sos = Photo.jpegScan(j).scans();
		assertThat(sos).isGreaterThan(1);
		for (int n = 0; n <= j.length; n++)
			assertThat(Photo.jpegScan(Arrays.copyOf(j, n)).scans()).as("앞 %d 바이트", n).isBetween(0, sos);
		// 세그먼트 길이가 파일 밖을 가리키면 거기서 멈춘다 — 그 뒤의 SOS 를 세지 않는다
		byte[] far = insertAfterSoi(j, new byte[] { (byte) 0xFF, (byte) 0xE1, (byte) 0xFF, (byte) 0xFF });
		assertThat(Photo.jpegScan(far)).isEqualTo(new Photo.JpegScan(0, 0));
		// 길이 0·1 은 스캔 수 -1(거부 — 아래 길이_2_미만…)
		for (int len : new int[] { 0, 1 })
			assertThat(Photo.jpegScan(insertAfterSoi(j, new byte[] { (byte) 0xFF, (byte) 0xE1, 0, (byte) len })))
				.isEqualTo(new Photo.JpegScan(0, -1));
		// EXIF 안의 작은 그림(자기 SOF·SOS)은 세그먼트 길이로 건너뛰고, 첫 EOI 뒤의 덧붙은 JPEG 도 세지 않는다
		byte[] inner = segment(0xE1, concat("Exif\0\0".getBytes(StandardCharsets.US_ASCII), progressive(16, 16)));
		assertThat(Photo.jpegScan(concat(insertAfterSoi(j, inner), progressive(16, 16)))).isEqualTo(Photo.jpegScan(j));
	}

	@Test
	void _16비트_RGBA_PNG_는_화소당_8바이트로_센다() throws IOException {
		ComponentColorModel cm = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB), true, false,
				Transparency.TRANSLUCENT, DataBuffer.TYPE_USHORT);
		WritableRaster r = cm.createCompatibleWritableRaster(400, 300);
		int[] px = { 40000, 20000, 10000, 65535 };
		for (int y = 0; y < 300; y++)
			for (int x = 0; x < 400; x++)
				r.setPixel(x, y, px);
		byte[] in = encode(new BufferedImage(cm, r, false, null), "png");
		// 줄 버퍼(m-3)도 화소당 바이트로 센다 — 원본 폭 400 × 3 줄
		// 400×300 은 s=1 이고 4 MiB 띠에 다 들어가 한 띠다
		long as4 = Photo.need(120_000L * 4, 1, 120_000, 3L * 400 * 4) * 5 / 4;
		long as8 = Photo.need(120_000L * 8, 1, 120_000, 3L * 400 * 8) * 5 / 4;
		assertThat(run(in, "image/png", () -> as4)).extracting(x -> ((Photo.Bad) x).reason()).isEqualTo(MEMORY);
		assertThat(run(in, "image/png", () -> as8)).isInstanceOf(Photo.Ok.class);
	}

	/** 직접 변환되지 않는 형은 띠를 int 화소(4바이트) 한 벌 더 센다(최종 검토 I-1). 줄 버퍼(디코더 항)는 원본 화소당 바이트 그대로. */
	@ParameterizedTest
	@CsvSource({ "1,0,1", "2,3,1", "8,4,2", "16,0,2" })
	void 직접_그려지지_않는_형은_띠를_int_화소_한_벌_더_센다(int bits, int colorType, int bpp) throws IOException {
		// 3801 — 3839 는 4 MiB 가 화소당 2 와 6 바이트에서 같은 줄 수 곱이 되어 변이를 가리지 못한다
		byte[] in = zeroPng(3801, 3801, bits, colorType);
		Photo.Result r = run(in, "image/png", new Seq(0, 0));
		assertThat(r).isEqualTo(new Photo.Bad(MEMORY,
				Photo.need(band(3801, 3801, bpp + 4), 1, 1920L * 1920, 3L * 3801 * bpp), 0, 0));
	}

	@Test
	void 아주_넓은_PNG_는_원본_줄_버퍼를_세어_디코드_전에_MEMORY() throws IOException {
		// 4,000,000×10 16비트 RGBA 는 화소 상한 안이다. JDK PNG 리더(decodePass)는 원본 폭 줄 셋(curr·prior·1줄 래스터)을 힙에
		// 잡는다 — 3 × 4,000,000 × 8 = 96 MB. s=2083 이라 펼칠 크기는 1921×1(한 띠 = 1921 × 8), 결과 1920×1
		byte[] in = brokenPng(4_000_000, 10, 16);
		long need = Photo.need(1921L * 8, 1, 1920, 3L * 4_000_000 * 8);
		assertThat(need % 4).isZero();
		long edge = need * 5 / 4;
		assertThat(run(in, "image/png", new Seq(edge - 1, edge - 1)))
			.isEqualTo(new Photo.Bad(MEMORY, need, edge - 1, edge - 1));
		// 넉넉하면 디코드해서 IDAT 가 깨진 것을 본다
		assertThat(run(in, "image/png", new Seq(edge))).isEqualTo(bad(UNREADABLE));
	}

	@Test
	void 큰_zTXt_를_단_PNG_도_처리되고_결과에_그_덩어리가_없다() throws IOException {
		byte[] png = encode(new BufferedImage(400, 300, BufferedImage.TYPE_INT_ARGB), "png");
		Deflater d = new Deflater();
		d.setInput(new byte[20_000_000]);
		d.finish();
		byte[] buf = new byte[1 << 20];
		int n = d.deflate(buf);
		d.end();
		byte[] text = concat("Comment\0\0".getBytes(StandardCharsets.US_ASCII), Arrays.copyOf(buf, n));
		byte[] in = concat(Arrays.copyOf(png, 33), chunk("zTXt", text), Arrays.copyOfRange(png, 33, png.length));
		Path out = out();
		assertThat(Photo.process(in, "image/png", () -> PLENTY, out, out())).isInstanceOf(Photo.Ok.class);
		assertThat(new String(Files.readAllBytes(out), StandardCharsets.ISO_8859_1)).doesNotContain("zTXt");
	}

	@Test
	void 비_sRGB_ICC_JPEG_는_변환되어_1920_이고_ICC_없는_같은_픽셀과_값이_다르다() throws IOException {
		Path a = out(), b = out();
		assertThat(Photo.process(iccJpeg(4000, 3000), "image/jpeg", () -> PLENTY, a, out()))
			.isEqualTo(new Photo.Ok("image/jpeg", 1920, 1440, Files.size(a)));
		assertThat(Photo.process(jpeg(4000, 3000), "image/jpeg", () -> PLENTY, b, out())).isInstanceOf(Photo.Ok.class);
		int icc = read(Files.readAllBytes(a)).getRGB(960, 720) & 0xFF;
		int plain = read(Files.readAllBytes(b)).getRGB(960, 720) & 0xFF;
		assertThat(Math.abs(plain - 128)).as("ICC 없음").isLessThanOrEqualTo(3);
		assertThat(icc - plain).as("LINEAR_RGB → sRGB 변환").isGreaterThan(30);
	}

	@Test
	void 비_sRGB_ICC_JPEG_의_필요량은_띠_바이트를_두_번_센다() throws IOException {
		long two = Photo.need(band(2000, 1500, 3), 2, 1920L * 1440, 0) * 5 / 4;
		long one = Photo.need(band(2000, 1500, 3), 1, 1920L * 1440, 0) * 5 / 4;
		assertThat(run(iccJpeg(2000, 1500), "image/jpeg", () -> two)).isInstanceOf(Photo.Ok.class);
		assertThat(run(iccJpeg(2000, 1500), "image/jpeg", () -> two - 1)).extracting(x -> ((Photo.Bad) x).reason())
			.isEqualTo(MEMORY);
		assertThat(run(jpeg(2000, 1500), "image/jpeg", () -> one)).isInstanceOf(Photo.Ok.class);
	}

	@Test
	void 원본이_임시_폴더에_닿지_않는다() throws IOException {
		// 캐시 파일은 DELETE_ON_CLOSE 라 유닉스에서는 열자마자 unlink 된다 — 폴더의 파일 수로는 보이지 않는다.
		// 그래서 캐시 폴더를 쓰기 금지로 둔다: 디스크 캐시 스트림을 만들려 하면 그 자리에서 실패해 Ok 가 아니게 된다.
		byte[] in = withExif(jpeg(2000, 1500), 6);
		boolean was = ImageIO.getUseCache();
		File wasDir = ImageIO.getCacheDirectory();
		Path ro = Files.createDirectory(dir.resolve("ro"));
		Files.setPosixFilePermissions(ro, PosixFilePermissions.fromString("r-x------"));
		ImageIO.setUseCache(true);
		ImageIO.setCacheDirectory(ro.toFile());
		try {
			assertThat(run(in, "image/jpeg", () -> PLENTY)).isInstanceOf(Photo.Ok.class);
			assertThat(ro.toFile().list()).isEmpty();
		}
		finally {
			ImageIO.setUseCache(was);
			ImageIO.setCacheDirectory(wasDir);
			Files.setPosixFilePermissions(ro, PosixFilePermissions.fromString("rwx------"));
		}
	}

	@Test
	void JPEG_리더는_TwelveMonkeys_것이다() {
		assertThat(Photo.jpegReaderName()).startsWith("com.twelvemonkeys.");
	}

	@Test
	void 회색_JPEG_와_팔레트_PNG_도_다시_인코딩된다() throws IOException {
		Path g = out(), p = out();
		BufferedImage gray = new BufferedImage(300, 200, BufferedImage.TYPE_BYTE_GRAY);
		assertThat(Photo.process(encode(gray, "jpg"), "image/jpeg", () -> PLENTY, g, out()))
			.isEqualTo(new Photo.Ok("image/jpeg", 300, 200, Files.size(g)));
		assertThat(read(Files.readAllBytes(g)).getRaster().getNumBands()).isEqualTo(3);
		BufferedImage indexed = new BufferedImage(300, 200, BufferedImage.TYPE_BYTE_INDEXED);
		assertThat(Photo.process(encode(indexed, "png"), "image/png", () -> PLENTY, p, out()))
			.isEqualTo(new Photo.Ok("image/png", 300, 200, Files.size(p)));
		assertThat(read(Files.readAllBytes(p)).getRaster().getNumBands()).isEqualTo(4);
	}

	@Test
	void 길쭉한_사진은_짧은_변이_1_이상이다() throws IOException {
		for (int[] c : new int[][] { { 20000, 3, 1920, 1 }, { 3, 20000, 1, 1920 } }) {
			Path out = out();
			byte[] in = encode(new BufferedImage(c[0], c[1], BufferedImage.TYPE_INT_ARGB), "png");
			assertThat(Photo.process(in, "image/png", () -> PLENTY, out, out()))
				.isEqualTo(new Photo.Ok("image/png", c[2], c[3], Files.size(out)));
			BufferedImage back = read(Files.readAllBytes(out));
			assertThat(new int[] { back.getWidth(), back.getHeight() }).containsExactly(c[2], c[3]);
		}
	}

	// ---- 썸네일(Phase 2 스펙 6.5, BQ3)

	/** 썸네일은 본문용 결과(방향 반영 뒤)를 긴 변 480 으로 줄여 같은 형식으로 메타데이터 없이 다시 인코딩한다. 본문용 결과는 그대로다. */
	@Test
	void 썸네일은_결과에서_긴_변_480_이고_형식과_방향이_같고_메타데이터가_없다() throws IOException {
		byte[] mark = "<script>x</script>".getBytes(StandardCharsets.US_ASCII);
		Path out = out(), thumb = out();
		assertThat(Photo.process(insertAfterSoi(withExif(jpeg(4000, 3000), 1), segment(0xFE, mark)), "image/jpeg", () -> PLENTY,
				out, thumb)).isEqualTo(new Photo.Ok("image/jpeg", 1920, 1440, Files.size(out)));
		byte[] t = Files.readAllBytes(thumb);
		assertThat(markers(t)).isNotEmpty().doesNotContain(0xE1, 0xFE);
		assertThat(new String(t, StandardCharsets.ISO_8859_1)).doesNotContain("<script");
		BufferedImage back = read(t);
		assertThat(new int[] { back.getWidth(), back.getHeight() }).containsExactly(480, 360);

		Path rotated = out();
		assertThat(Photo.process(withExif(jpeg(4000, 3000), 6), "image/jpeg", () -> PLENTY, out(), rotated))
			.isInstanceOf(Photo.Ok.class);
		BufferedImage r = read(Files.readAllBytes(rotated));
		assertThat(new int[] { r.getWidth(), r.getHeight() }).containsExactly(360, 480);

		// 왼쪽 절반 투명, 오른쪽 절반 불투명 — 줄여도 양쪽 끝의 알파가 남는다
		BufferedImage img = new BufferedImage(1000, 800, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < 800; y++)
			for (int x = 500; x < 1000; x++)
				img.setRGB(x, y, 0xFF336699);
		Path png = out();
		assertThat(Photo.process(encode(img, "png"), "image/png", () -> PLENTY, out(), png)).isInstanceOf(Photo.Ok.class);
		byte[] p = Files.readAllBytes(png);
		assertThat(Arrays.copyOf(p, 8)).isEqualTo(Arrays.copyOf(encode(img, "png"), 8));
		BufferedImage a = read(p);
		assertThat(new int[] { a.getWidth(), a.getHeight() }).containsExactly(480, 384);
		assertThat(a.getRGB(10, 10) >>> 24).isZero();
		assertThat(a.getRGB(470, 10) >>> 24).isEqualTo(0xFF);
	}

	/**
	 * Review Focus 2: 480 이하는 늘리지 않는다. 길쭉한 사진은 짧은 변이 0 이 되지 않는다 — 20000×3 은 본문용이 1920×1 이라 줄이면 0.25 가
	 * 반올림으로 0 이다(4000×5 는 본문용 1920×3 이라 0.75 → 1 로 max 없이도 1).
	 */
	@Test
	void 작은_사진의_썸네일은_같은_크기이고_길쭉한_사진도_짧은_변이_1_이상() throws IOException {
		for (int[] c : new int[][] { { 300, 200, 300, 200 }, { 4000, 5, 480, 1 }, { 20000, 3, 480, 1 }, { 3, 20000, 1, 480 } }) {
			Path thumb = out();
			byte[] in = encode(new BufferedImage(c[0], c[1], BufferedImage.TYPE_INT_ARGB), "png");
			assertThat(Photo.process(in, "image/png", () -> PLENTY, out(), thumb)).as("%dx%d", c[0], c[1])
				.isInstanceOf(Photo.Ok.class);
			BufferedImage back = read(Files.readAllBytes(thumb));
			assertThat(new int[] { back.getWidth(), back.getHeight() }).as("%dx%d", c[0], c[1]).containsExactly(c[2], c[3]);
		}
	}

	@Test
	void 거부되면_썸네일_파일에_쓰지_않는다() throws IOException {
		Path a = out(), b = out();
		assertThat(Photo.process(jpeg(40, 30), "image/png", () -> PLENTY, out(), a)).isEqualTo(bad(MISMATCH));
		assertThat(Photo.process(encode(new BufferedImage(8000, 6000, BufferedImage.TYPE_BYTE_BINARY), "png"), "image/png",
				() -> PLENTY, out(), b)).isEqualTo(bad(PIXELS));
		assertThat(Files.size(a)).isZero();
		assertThat(Files.size(b)).isZero();
	}

	// ---- 띠 읽기(스펙 4.4.6)

	/** 가로 2000 폭 그림에서 띠 하나가 대략 150 줄이 되는 {@code bandBytes}. */
	static long bandBytes(int bytesPerPixel) {
		return 2000L * bytesPerPixel * 150;
	}

	@ParameterizedTest
	@CsvSource({ "jpeg-srgb,3,2000,1537", "jpeg-icc,3,2000,1537", "jpeg-gray,1,2000,1537", "png,4,2000,1537",
			"png-interlaced,4,2000,1537", "png-16bit,8,2000,1537", "png-palette,1,2000,1537",
			"jpeg-srgb,3,4001,3001" })
	void 띠로_읽은_결과는_한_번에_읽은_결과와_화소가_같다(String kind, int bpp, int w, int h) throws IOException {
		boolean jpeg = kind.startsWith("jpeg");
		// 1537 줄 — 띠 경계가 줄여 읽은 줄 위에서 정수에 딱 맞지 않아야 걸침을 빼는 변이가 드러난다.
		// 4001×3001 은 축소 샘플링 s=2(긴 변 ≥ 3840) — 영역의 `a * s` 가 맞는지 본다
		byte[] in = stripes(kind, w, h);
		Photo.Rendered banded = render(in, jpeg, 1, bandBytes(bpp));
		Photo.Rendered whole = render(in, jpeg, 1, Long.MAX_VALUE);
		assertThat(banded.bands()).as("띠 수").isGreaterThanOrEqualTo(4);
		assertThat(whole.bands()).as("한 번에 읽기").isEqualTo(1);
		assertThat(maxDiff(banded.image(), whole.image())).isLessThanOrEqualTo(1);
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 2, 3, 4, 5, 6, 7, 8 })
	void 방향_여덟_가지는_띠_둘_이상에서도_같다(int o) throws IOException {
		BufferedImage big = new BufferedImage(2560, 1920, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < 1920; y++)
			for (int x = 0; x < 2560; x++)
				big.setRGB(x, y, quadrant(x * 64 / 2560, y * 32 / 1920).getRGB());
		Photo.Rendered r = render(encode(big, "jpg"), true, o, 2_000_000);
		assertThat(r.bands()).isGreaterThanOrEqualTo(4);
		BufferedImage back = r.image();
		assertThat(back.getWidth()).as("폭").isEqualTo(o >= 5 ? 1440 : 1920);
		assertThat(back.getHeight()).as("높이").isEqualTo(o >= 5 ? 1920 : 1440);
		int w = o >= 5 ? 32 : 64, h = o >= 5 ? 64 : 32;
		int[][] corners = { { 4, 4 }, { back.getWidth() - 5, 4 }, { 4, back.getHeight() - 5 },
				{ back.getWidth() - 5, back.getHeight() - 5 } };
		int[][] small = { { 4, 4 }, { w - 5, 4 }, { 4, h - 5 }, { w - 5, h - 5 } };
		for (int i = 0; i < 4; i++) {
			int[] s = stored(o, small[i][0], small[i][1]);
			assertClose(back.getRGB(corners[i][0], corners[i][1]), quadrant(s[0], s[1]), "방향 " + o + " 모서리 " + i);
		}
	}

	@Test
	void 띠_경계를_넘는_알파가_남는다() throws IOException {
		BufferedImage img = new BufferedImage(2000, 1537, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < 1537; y++)
			for (int x = 0; x < 2000; x++)
				img.setRGB(x, y, ((y * 37 + 20) % 255 + 1) << 24 | (y * 91 % 256) << 16 | (y * 53 % 256) << 8 | x % 256);
		byte[] in = encode(img, "png");
		Photo.Rendered banded = render(in, false, 1, bandBytes(4));
		Photo.Rendered whole = render(in, false, 1, Long.MAX_VALUE);
		assertThat(banded.bands()).isGreaterThanOrEqualTo(4);
		assertThat(maxDiff(banded.image(), whole.image())).isLessThanOrEqualTo(1);
		assertThat(banded.image().getRGB(700, 700) >>> 24).as("반투명이 남는다").isBetween(1, 254);
	}

	@Test
	void bandRows_는_폭_화소당_바이트로_줄_수를_정한다() {
		long four = 4L * 1024 * 1024;
		assertThat(Photo.bandRows(2000, 1500, 3, 0, four)).isEqualTo(699);
		assertThat(Photo.bandRows(2000, 100, 3, 0, four)).as("dh 로 막힌다").isEqualTo(100);
		assertThat(Photo.bandRows(4_000_000, 10, 8, 0, four)).as("최소 1").isEqualTo(1);
		assertThat(Photo.bandRows(1, 1921, 4, 0, four)).as("세로로 긴 그림은 한 띠").isEqualTo(1921);
		assertThat(Photo.bandRows(2000, 1500, 3, 36_000_000, 1000)).as("계수 버퍼가 있으면 전체").isEqualTo(1500);
	}

	/**
	 * 관문의 필수 넷(스펙 4.4.3 표) — 관문 {@code icc} 의 gc 뒤 가용량 55.5 MB 로 통과한다. 입력은 실제 크기다. 기대 필요량은 표의 값이다.
	 */
	@ParameterizedTest
	@CsvSource({ "main,4000,3000,23641808", "icc,4000,3000,27835808", "p8m,3264,2448,23638784",
			"p5m,2560,1920,23641088" })
	void 관문의_필수_넷은_gc_뒤_가용량_55MB_로_통과한다(String kind, int w, int h, long need) throws IOException {
		byte[] in = kind.equals("icc") ? iccJpeg(w, h) : jpeg(w, h);
		assertThat(need % 4).isZero();
		long edge = need * 5 / 4;
		assertThat(edge).as("55.5 MB 안").isLessThanOrEqualTo(55_500_000L);
		assertThat(run(in, "image/jpeg", () -> 55_500_000L)).isInstanceOf(Photo.Ok.class);
		assertThat(run(in, "image/jpeg", new Seq(edge - 1, edge - 1)))
			.isEqualTo(new Photo.Bad(MEMORY, need, edge - 1, edge - 1));
	}

	@Test
	void 점진식은_한_띠로_읽는다() throws IOException {
		byte[] in = progressive(2000, 1500);
		assertThat(Photo.jpegScan(in).coefficients()).isPositive();
		assertThat(render(in, true, 1, 1000).bands()).isEqualTo(1);
	}

	/**
	 * 무손실(SOF3) JPEG 는 TwelveMonkeys 리더가 영역·축소 샘플링을 무시하고 그림 전체를 돌려준다 — 한 띠로 끝나는 s>1 입력은 늘어난
	 * 그림이 조용히 저장된다(최종 검토 I-2). 띠 크기가 요청과 다르면 읽을 수 없음이다.
	 */
	@Test
	void 리더가_축소_샘플링을_무시하면_틀린_그림을_저장하지_않고_UNREADABLE() throws IOException {
		byte[] in = losslessJpeg(4000, 100); // s=2, 한 띠 — 리더는 4000×100 전체를 돌려준다
		assertThatThrownBy(() -> render(in, true, 1, Long.MAX_VALUE)).isInstanceOf(IOException.class);
		assertThat(run(in, "image/jpeg", () -> PLENTY)).isEqualTo(bad(UNREADABLE));
		// 리더가 요청대로 줄 필요가 없는 s=1 한 띠는 그대로 처리된다
		assertThat(run(losslessJpeg(60, 200), "image/jpeg", () -> PLENTY)).isInstanceOf(Photo.Ok.class);
	}

	// ---- 도우미

	/** 한 띠의 바이트(줄여 읽은 폭 × {@code bandRows} × 화소당 바이트, 계수 버퍼 없음). */
	static long band(int dw, int dh, int bytesPerPixel) {
		return (long) dw * Photo.bandRows(dw, dh, bytesPerPixel, 0, Photo.BAND_BYTES) * bytesPerPixel;
	}

	static final class Seq implements LongSupplier {

		final long[] values;

		int calls;

		Seq(long... values) {
			this.values = values;
		}

		@Override
		public long getAsLong() {
			return values[Math.min(calls++, values.length - 1)];
		}

	}

	/** 띠 시험의 읽기·그리기 호출 — 공개 {@code process} 가 하는 일(리더 열기)을 그대로 하고 띠 크기만 바꾼다. */
	static Photo.Rendered render(byte[] in, boolean jpeg, int o, long bandBytes) throws IOException {
		try (ImageInputStream iis = new ByteArrayImageInputStream(in)) {
			ImageReader reader = ImageIO.getImageReaders(iis).next();
			try {
				reader.setInput(iis, false, true);
				return Photo.render(reader, jpeg, o, jpeg ? Photo.jpegScan(in).coefficients() : 0, bandBytes);
			}
			finally {
				reader.dispose();
			}
		}
	}

	/** 두 그림(같은 크기)의 알파 포함 채널별 최대 차이. */
	static int maxDiff(BufferedImage a, BufferedImage b) {
		assertThat(new int[] { a.getWidth(), a.getHeight() }).containsExactly(b.getWidth(), b.getHeight());
		int max = 0;
		for (int y = 0; y < a.getHeight(); y++)
			for (int x = 0; x < a.getWidth(); x++) {
				int p = a.getRGB(x, y), q = b.getRGB(x, y);
				for (int sh = 0; sh < 32; sh += 8)
					max = Math.max(max, Math.abs(((p >>> sh) & 255) - ((q >>> sh) & 255)));
			}
		return max;
	}

	/** 줄마다 색이 확 다른 w×h 그림 — 띠 경계에서 이웃 줄이 빠지면 채널 차가 1 을 넘는다. */
	static byte[] stripes(String kind, int w, int h) throws IOException {
		ColorSpace srgb = ColorSpace.getInstance(ColorSpace.CS_sRGB);
		BufferedImage img = switch (kind) {
			case "jpeg-gray" -> new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
			case "jpeg-icc" -> {
				ComponentColorModel cm = new ComponentColorModel(
						new ICC_ColorSpace(ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB)), false, false,
						Transparency.OPAQUE, DataBuffer.TYPE_BYTE);
				yield new BufferedImage(cm, cm.createCompatibleWritableRaster(w, h), false, null);
			}
			case "png-16bit" -> {
				ComponentColorModel cm = new ComponentColorModel(srgb, true, false, Transparency.TRANSLUCENT,
						DataBuffer.TYPE_USHORT);
				yield new BufferedImage(cm, cm.createCompatibleWritableRaster(w, h), false, null);
			}
			case "png-palette" -> new BufferedImage(w, h, BufferedImage.TYPE_BYTE_INDEXED);
			case "png", "png-interlaced" -> new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
			default -> new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
		};
		WritableRaster r = img.getRaster();
		int bands = r.getNumBands(), max = r.getSampleModel().getSampleSize(0) == 16 ? 65535 : 255;
		int[] px = new int[bands];
		for (int y = 0; y < h; y++)
			for (int x = 0; x < w; x++) {
				for (int c = 0; c < bands; c++)
					px[c] = ((y * (37 + 54 * c) + x / 8) % 256) * max / 255;
				if (kind.equals("png") || kind.equals("png-interlaced") || kind.equals("png-16bit"))
					px[bands - 1] = max; // 알파 불투명(알파 시험은 따로)
				if (kind.equals("png-palette"))
					px[0] = (y * 7 + x / 8) % 216;
				r.setPixel(x, y, px);
			}
		if (!kind.equals("png-interlaced"))
			return encode(img, kind.startsWith("jpeg") ? "jpg" : "png");
		ImageWriter wr = ImageIO.getImageWritersByFormatName("png").next();
		ByteArrayOutputStream bo = new ByteArrayOutputStream();
		try (ImageOutputStream o = ImageIO.createImageOutputStream(bo)) {
			ImageWriteParam p = wr.getDefaultWriteParam();
			p.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
			wr.setOutput(o);
			wr.write(null, new IIOImage(img, null, null), p);
		}
		finally {
			wr.dispose();
		}
		return bo.toByteArray();
	}

	static Photo.Bad bad(Photo.Reason r) {
		return new Photo.Bad(r, 0, 0, 0);
	}

	Path out() throws IOException {
		return Files.createFile(dir.resolve(UUID.randomUUID().toString()));
	}

	Photo.Result run(byte[] in, String declared, LongSupplier av) throws IOException {
		return Photo.process(in, declared, av, out(), out());
	}

	BufferedImage processQuadrants(byte[] in) throws IOException {
		Path out = out();
		assertThat(Photo.process(in, "image/jpeg", () -> PLENTY, out, out())).isInstanceOf(Photo.Ok.class);
		return read(Files.readAllBytes(out));
	}

	static BufferedImage read(byte[] b) throws IOException {
		return ImageIO.read(new ByteArrayInputStream(b));
	}

	static byte[] encode(BufferedImage img, String format) throws IOException {
		ByteArrayOutputStream bo = new ByteArrayOutputStream();
		assertThat(ImageIO.write(img, format, bo)).as(format).isTrue();
		return bo.toByteArray();
	}

	/** 회색 128 한 색 JPEG(sRGB, ICC 없음). */
	static byte[] jpeg(int w, int h) throws IOException {
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
		Arrays.fill(((DataBufferByte) img.getRaster().getDataBuffer()).getData(), (byte) 128);
		return encode(img, "jpg");
	}

	/** 회색 128 한 색 점진식 JPEG(JDK 쓰개의 점진식 스캔 순서). */
	static byte[] progressive(int w, int h) throws IOException {
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_3BYTE_BGR);
		Arrays.fill(((DataBufferByte) img.getRaster().getDataBuffer()).getData(), (byte) 128);
		ImageWriter wr = ImageIO.getImageWritersByFormatName("jpeg").next();
		ByteArrayOutputStream bo = new ByteArrayOutputStream();
		try (ImageOutputStream o = ImageIO.createImageOutputStream(bo)) {
			ImageWriteParam p = wr.getDefaultWriteParam();
			p.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
			wr.setOutput(o);
			wr.write(null, new IIOImage(img, null, null), p);
		}
		finally {
			wr.dispose();
		}
		return bo.toByteArray();
	}

	/** 마지막 스캔(마지막 SOS 부터 EOI 앞까지)을 n 번 더 붙인다(최종 검토 I-2 의 입력 꼴). */
	static byte[] repeatLastScan(byte[] j, int n) {
		int last = j.length - 2;
		while ((j[last] & 255) != 0xFF || (j[last + 1] & 255) != 0xDA)
			last--;
		byte[] scan = Arrays.copyOfRange(j, last, j.length - 2);
		ByteArrayOutputStream bo = new ByteArrayOutputStream();
		bo.write(j, 0, j.length - 2);
		for (int i = 0; i < n; i++)
			bo.writeBytes(scan);
		bo.write(0xFF);
		bo.write(0xD9);
		return bo.toByteArray();
	}

	/**
	 * 16×16 JPEG 머리: SOI, SOF(표지 sof, 성분마다 표본 계수 hv), 첫 성분 sosComps 개의 SOS, 엔트로피 몇 바이트(채움·RST
	 * 포함), EOI.
	 */
	static byte[] header(int sof, int[] hv, int sosComps) {
		return header(sof, 16, hv, sosComps);
	}

	/** 같은 머리, 폭·높이 size. */
	static byte[] header(int sof, int size, int[] hv, int sosComps) {
		ByteBuffer f = ByteBuffer.allocate(6 + 3 * hv.length).put((byte) 8).putShort((short) size).putShort((short) size)
			.put((byte) hv.length);
		for (int c = 0; c < hv.length; c++)
			f.put((byte) (c + 1)).put((byte) hv[c]).put((byte) 0);
		ByteBuffer s = ByteBuffer.allocate(4 + 2 * sosComps).put((byte) sosComps);
		for (int c = 0; c < sosComps; c++)
			s.put((byte) (c + 1)).put((byte) 0);
		s.put((byte) 0).put((byte) 63).put((byte) 0);
		return concat(new byte[] { (byte) 0xFF, (byte) 0xD8 }, segment(sof, f.array()), segment(0xDA, s.array()),
				new byte[] { 0x12, (byte) 0xFF, 0x00, 0x34, (byte) 0xFF, (byte) 0xD0, 0x56, (byte) 0xFF, (byte) 0xD9 });
	}

	/**
	 * 같은 회색 128 을 CS_LINEAR_RGB ICC 로 내장한 JPEG(Task 1 탐침 — 메타데이터 노드가 아니라 그림의 색 모델이 APP2 ICC 를
	 * 정한다).
	 */
	static byte[] iccJpeg(int w, int h) throws IOException {
		ComponentColorModel cm = new ComponentColorModel(
				new ICC_ColorSpace(ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB)), false, false,
				Transparency.OPAQUE, DataBuffer.TYPE_BYTE);
		WritableRaster r = cm.createCompatibleWritableRaster(w, h);
		Arrays.fill(((DataBufferByte) r.getDataBuffer()).getData(), (byte) 128);
		byte[] j = encode(new BufferedImage(cm, r, false, null), "jpg");
		assertThat(new String(j, StandardCharsets.ISO_8859_1)).contains("ICC_PROFILE");
		return j;
	}

	/** 64×32, 사분면이 왼쪽 위 빨강·오른쪽 위 초록·왼쪽 아래 파랑·오른쪽 아래 흰색. */
	static byte[] quadrants() throws IOException {
		BufferedImage img = new BufferedImage(64, 32, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < 32; y++)
			for (int x = 0; x < 64; x++)
				img.setRGB(x, y, quadrant(x, y).getRGB());
		return encode(img, "jpg");
	}

	static Color quadrant(int x, int y) {
		return y < 16 ? (x < 32 ? Color.RED : Color.GREEN) : (x < 32 ? Color.BLUE : Color.WHITE);
	}

	/** EXIF 방향 o 로 보이는 화면 좌표 (x, y) 가 저장된 64×32 그림의 어느 좌표인가. */
	static int[] stored(int o, int x, int y) {
		int w = 64, h = 32;
		return switch (o) {
			case 1 -> new int[] { x, y };
			case 2 -> new int[] { w - 1 - x, y };
			case 3 -> new int[] { w - 1 - x, h - 1 - y };
			case 4 -> new int[] { x, h - 1 - y };
			case 5 -> new int[] { y, x };
			case 6 -> new int[] { y, h - 1 - x };
			case 7 -> new int[] { w - 1 - y, h - 1 - x };
			case 8 -> new int[] { w - 1 - y, x };
			default -> throw new IllegalArgumentException();
		};
	}

	static void assertClose(int rgb, Color want, String as) {
		int[] got = { (rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255 };
		int[] exp = { want.getRed(), want.getGreen(), want.getBlue() };
		for (int i = 0; i < 3; i++)
			assertThat(Math.abs(got[i] - exp[i])).as("%s 채널 %d %s≠%s", as, i, Arrays.toString(got),
					Arrays.toString(exp))
				.isLessThanOrEqualTo(40);
	}

	/** SOI 뒤에 APP1 Exif(TIFF 머리 + 방향 태그 하나)를 끼운다. */
	static byte[] withExif(byte[] jpeg, int orientation) {
		ByteBuffer t = ByteBuffer.allocate(26);
		t.put((byte) 'M').put((byte) 'M').putShort((short) 42).putInt(8);
		t.putShort((short) 1).putShort((short) 0x0112).putShort((short) 3).putInt(1);
		t.putShort((short) orientation).putShort((short) 0).putInt(0);
		return insertAfterSoi(jpeg, segment(0xE1, concat("Exif\0\0".getBytes(StandardCharsets.US_ASCII), t.array())));
	}

	static byte[] segment(int marker, byte[] payload) {
		int len = payload.length + 2;
		return concat(new byte[] { (byte) 0xFF, (byte) marker, (byte) (len >> 8), (byte) len }, payload);
	}

	static byte[] insertAfterSoi(byte[] jpeg, byte[]... segments) {
		byte[] r = Arrays.copyOf(jpeg, 2);
		for (byte[] s : segments)
			r = concat(r, s);
		return concat(r, Arrays.copyOfRange(jpeg, 2, jpeg.length));
	}

	/** SOS 까지의 표지를 차례로(마커 단위로 걷는다). */
	static List<Integer> markers(byte[] j) {
		List<Integer> m = new ArrayList<>();
		assertThat(j[0] & 255).isEqualTo(0xFF);
		assertThat(j[1] & 255).isEqualTo(0xD8);
		int i = 2;
		while (i + 4 <= j.length && (j[i] & 255) == 0xFF) {
			int k = j[i + 1] & 255;
			m.add(k);
			if (k == 0xDA)
				break;
			i += 2 + (((j[i + 2] & 255) << 8) | (j[i + 3] & 255));
		}
		return m;
	}

	static int indexOfMarker(byte[] j, int marker) {
		int i = 2;
		while ((j[i + 1] & 255) != marker)
			i += 2 + (((j[i + 2] & 255) << 8) | (j[i + 3] & 255));
		return i;
	}

	/** IHDR 은 맞고 IDAT 은 zlib 이 아닌 8비트 RGBA PNG. */
	static byte[] brokenPng(int w, int h) {
		return brokenPng(w, h, 8);
	}

	/** 같은 꼴, 표본 bits 비트 RGBA. */
	static byte[] brokenPng(int w, int h, int bits) {
		byte[] ihdr = ByteBuffer.allocate(13).putInt(w).putInt(h).put(new byte[] { (byte) bits, 6, 0, 0, 0 }).array();
		byte[] junk = new byte[100];
		new Random(3).nextBytes(junk);
		return concat(new byte[] { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n' }, chunk("IHDR", ihdr),
				chunk("IDAT", junk), chunk("IEND", new byte[0]));
	}

	static byte[] chunk(String type, byte[] data) {
		byte[] t = type.getBytes(StandardCharsets.US_ASCII);
		CRC32 crc = new CRC32();
		crc.update(t);
		crc.update(data);
		return ByteBuffer.allocate(12 + data.length)
			.putInt(data.length)
			.put(t)
			.put(data)
			.putInt((int) crc.getValue())
			.array();
	}

	/** 0 으로 찬 PNG(작은 파일 — 줄 필터 0 만). colorType 0 회색·3 팔레트·4 회색+알파. */
	static byte[] zeroPng(int w, int h, int bits, int colorType) {
		int channels = colorType == 4 ? 2 : 1;
		ByteArrayOutputStream raw = new ByteArrayOutputStream();
		byte[] row = new byte[1 + (int) (((long) w * channels * bits + 7) / 8)];
		Deflater d = new Deflater(9);
		byte[] buf = new byte[65536];
		for (int y = 0; y < h; y++) {
			d.setInput(row);
			while (!d.needsInput()) {
				raw.write(buf, 0, d.deflate(buf));
			}
		}
		d.finish();
		while (!d.finished()) {
			raw.write(buf, 0, d.deflate(buf));
		}
		d.end();
		byte[] ihdr = ByteBuffer.allocate(13).putInt(w).putInt(h).put(new byte[] { (byte) bits, (byte) colorType, 0, 0, 0 }).array();
		byte[] plte = colorType == 3 ? chunk("PLTE", new byte[3 << bits]) : new byte[0];
		return concat(new byte[] { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n' }, chunk("IHDR", ihdr), plte,
				chunk("IDAT", raw.toByteArray()), chunk("IEND", new byte[0]));
	}

	/**
	 * 무손실(SOF3) 1성분 JPEG — 허프만 부호 하나(비트 0 = 차분 0)에 예측기 1 이라 모든 표본이 128 이다. TwelveMonkeys 리더는 이 형이면
	 * 영역·축소 샘플링을 무시하고 그림 전체를 돌려준다(3.15.3).
	 */
	static byte[] losslessJpeg(int w, int h) {
		byte[] dht = new byte[17 + 1];
		dht[1] = 1; // 길이 1 부호 한 개, 기호 0
		return concat(new byte[] { (byte) 0xFF, (byte) 0xD8 }, segment(0xC4, dht),
				segment(0xC3, new byte[] { 8, (byte) (h >> 8), (byte) h, (byte) (w >> 8), (byte) w, 1, 1, 0x11, 0 }),
				segment(0xDA, new byte[] { 1, 1, 0x00, 1, 0, 0 }), new byte[(int) (((long) w * h + 7) / 8)],
				new byte[] { (byte) 0xFF, (byte) 0xD9 });
	}

	static byte[] concat(byte[]... parts) {
		ByteArrayOutputStream bo = new ByteArrayOutputStream();
		for (byte[] p : parts)
			bo.writeBytes(p);
		return bo.toByteArray();
	}

}
