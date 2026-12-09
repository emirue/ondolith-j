package dev.ondolithj.shared;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.FileImageOutputStream;
import javax.imageio.stream.ImageInputStream;

import com.twelvemonkeys.imageio.metadata.Entry;
import com.twelvemonkeys.imageio.metadata.jpeg.JPEG;
import com.twelvemonkeys.imageio.metadata.jpeg.JPEGSegment;
import com.twelvemonkeys.imageio.metadata.jpeg.JPEGSegmentUtil;
import com.twelvemonkeys.imageio.metadata.tiff.TIFF;
import com.twelvemonkeys.imageio.metadata.tiff.TIFFReader;
import com.twelvemonkeys.imageio.stream.ByteArrayImageInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 사진 처리(1-C3 스펙 4절). 형식·화소·메모리 검사는 디코드 전, 축소, EXIF 방향, 메타데이터 없이 다시 인코딩. 순수 함수 — Spring·HTTP 를
 * 모르고 가용 메모리는 호출자가 공급자로 넘긴다.
 * <p>
 * ponytail: 점 샘플링(축소 샘플링) 뒤 이중선형이라 잔무늬가 생길 수 있다 — 화질이 모자라면 띠 단위 면적 평균으로(결정 4.2).
 * <p>
 * ponytail: 처리 시간 상한이 없다(화소 상한과 한 번에 하나가 일의 양을 묶는다) — 오래 걸리는 입력이 보이면 감시 스레드에서
 * {@link ImageReader#abort()}. 띠 읽기의 최악(최종 검토 측정, 같은 호스트·같은 실행에 load average 약 12 라 절대값은 부풀었다):
 * 16비트 RGBA 3839×3839 6.2초, Paeth 필터 5759×5759 PNG(274 KB) 9.6–9.7초(약 1.5배), 같은 크기 인터레이스 8.1–8.5초. 덜
 * 압축되는 10 MiB 입력은 더 느릴 수 있다(미확인). 폭증은 아니다.
 */
public final class Photo {

	private static final Logger log = LoggerFactory.getLogger(Photo.class);

	static final long MAX_PIXELS = 40_000_000L;

	static final int LONG_EDGE = 1920;

	/** 썸네일 긴 변(Phase 2 스펙 6.5, BQ3). */
	static final int THUMB_EDGE = 480;

	static final long SLACK = 8_388_608L;

	/**
	 * JPEG SOS(스캔) 상한(최종 검토 I-2). JDK 리더는 점진식이면 스캔마다 그림 전체를 다시 내보내(imageioJPEG.c 의 buffered_image
	 * 고리) 스캔 수만큼 시간이 든다 — 마지막 스캔을 1000 번 되풀이한 295 KB 가 88 초 걸렸다. 쓰개가 내는 수는 libjpeg
	 * jpeg_simple_progression(jcparam.c) 이 YCbCr 10, 성분 4 개 이하 2 + 4 × 성분 수(최대 18)이고, libjpeg-turbo 의 퍼저가
	 * TJPARAM_SCANLIMIT 로 100 을 쓴다(fuzz/decompress.cc). 넘으면 「읽을 수 없음」.
	 * <p>
	 * ponytail: 상한 안의 스캔으로도 큰 그림이면 수 초는 처리 자리를 쥔다 — 보이면 감시 스레드에서 {@link ImageReader#abort()}.
	 */
	static final int MAX_SCANS = 100;

	public sealed interface Result permits Ok, Bad {

	}

	/** {@code bytes} 는 {@code out} 에 쓴 크기다. */
	public record Ok(String mime, int width, int height, long bytes) implements Result {
	}

	/** 스펙 3.1 의 422 네 문구와 차례로 짝이다. */
	public enum Reason {

		MISMATCH, PIXELS, MEMORY, UNREADABLE

	}

	/** 숫자 셋은 {@code MEMORY} 일 때만 채운다 — 필요량, gc 앞·뒤 가용량(처리기의 WARN 줄). */
	public record Bad(Reason reason, long need, long before, long after) implements Result {
	}

	private Photo() {
	}

	/**
	 * @param declared 처리기가 이미 거른 {@code image/jpeg}·{@code image/png}
	 * @param available 가용 힙 공급자. 검사가 실패하면 {@code System.gc()} 뒤 한 번 더 부른다
	 * @param out 이미 있는 0600 파일. 그 위에 덮어 쓴다
	 * @param thumbOut 썸네일을 쓸 이미 있는 0600 파일. 거부되면 쓰지 않는다
	 */
	public static Result process(byte[] in, String declared, LongSupplier available, Path out, Path thumbOut) {
		ImageReader reader = null;
		// ImageIO.createImageInputStream 을 쓰지 않는다 — useCache 면 원본(EXIF 포함)을 임시 폴더 파일로 쓴다(스펙 4.1)
		try (ImageInputStream iis = new ByteArrayImageInputStream(in)) {
			Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
			if (!readers.hasNext())
				return bad(Reason.UNREADABLE);
			reader = readers.next();
			String mime = switch (reader.getFormatName().toLowerCase(Locale.ROOT)) {
				case "jpeg", "jpg" -> "image/jpeg";
				case "png" -> "image/png";
				default -> null;
			};
			if (!declared.equals(mime))
				return bad(Reason.MISMATCH);
			boolean jpeg = mime.equals("image/jpeg");
			// 메타데이터 무시 — PNG zTXt·iCCP 를 펼치지 않는다
			reader.setInput(iis, false, true);
			int w = reader.getWidth(0), h = reader.getHeight(0);
			if ((long) w * h > MAX_PIXELS)
				return bad(Reason.PIXELS);
			JpegScan scan = jpeg ? jpegScan(in) : null;
			if (jpeg && (scan.scans() < 0 || scan.scans() > MAX_SCANS))
				return bad(Reason.UNREADABLE);

			Geo g = geo(reader, w, h);
			int dw = g.dw(), dh = g.dh(), bpp = g.bpp();
			int rw = g.rw(), rh = g.rh();

			// 디코더가 원본 크기로 잡는 것: JPEG 는 계수 버퍼(힙 밖), PNG 는 JDK 리더 decodePass 의 원본 폭 줄 셋(curr·prior·1줄
			// 래스터 — 최종 검토 m-3). 계수 버퍼가 있는 JPEG 는 한 띠(전체)로 읽는다 — render 와 같은 bandRows
			long coefficients = jpeg ? scan.coefficients() : 0;
			long need = need((long) dw * bandRows(dw, dh, g.bandBpp(), coefficients, BAND_BYTES) * g.bandBpp(),
					jpeg ? jpegCopies(reader) : 1, (long) rw * rh, jpeg ? coefficients : 3L * w * bpp);
			long before = available.getAsLong();
			if (need * 5 > before * 4) {
				System.gc();
				long after = available.getAsLong();
				if (need * 5 > after * 4)
					return new Bad(Reason.MEMORY, need, before, after);
			}

			BufferedImage dst = render(reader, jpeg, jpeg ? orientation(in) : 1, coefficients, BAND_BYTES).image();
			write(dst, jpeg, out);
			write(thumb(dst), jpeg, thumbOut);
			return new Ok(mime, dst.getWidth(), dst.getHeight(), Files.size(out));
		}
		catch (IOException | RuntimeException | OutOfMemoryError e) {
			// 망가진 입력에서 디코더가 IOException 밖의 런타임 예외를 내기도 한다 — 500 이 아니라 「읽을 수 없음」.
			// ponytail: 힙 고갈(식이 모자라게 센 형)이 처리기 밖으로 나가 500 이 되지 않게 하는 방어 한 겹 — 식을 대신하지 못한다
			// (같은 힙의 다른 요청이 함께 OOM 을 맞을 수 있다). 모자라게 센 형이 보이면 필요량 식을 고친다
			// 클래스 이름만 남긴다 — 메시지·스택에 입력에서 온 값이 섞일 수 있다(최종 검토 m-4). 「사진 거부」 꼴이라 M7 의
			// photo-log.txt(measure.sh 의 grep)에 함께 잡힌다
			log.warn("사진 거부(읽기): {}", e.getClass().getName());
			return bad(Reason.UNREADABLE);
		}
		finally {
			if (reader != null)
				reader.dispose();
		}
	}

	/** 띠 한 벌(화소당 바이트 × 폭 × 줄). */
	static final long BAND_BYTES = 4L * 1024 * 1024;

	/** 읽기·그리기 결과와 읽은 띠 수(시험이 띠가 켜졌음을 본다). */
	record Rendered(BufferedImage image, int bands) {
	}

	/** 축소 샘플링 {@code s}, 줄여 읽은 크기, 결과 크기, 화소당 바이트. */
	private record Geo(int s, int dw, int dh, int rw, int rh, int bpp) {

		/**
		 * 띠 줄 수·필요량이 세는 화소당 바이트. Java2D 가 직접 변환하지 못하는 형(저비트 회색·팔레트·회색+알파·16비트 회색 — 화소당
		 * 2바이트 이하)의 띠는 {@code drawImage} 가 띠 전체를 int 화소(4바이트)로 한 벌 더 만든다(최종 검토 I-1).
		 * <p>
		 * ponytail: 화소당 3바이트 이상은 그대로 센다 — 잰 것: 16비트 회색+알파 3839² 는 가용량이 필요량 100% 면 OOM, 검사 문턱(125%)
		 * 에서 OK(PhotoHeapTest). 16비트 RGB 는 재지 않았다. 문턱 바로 위에서 OOM 이 나는 형이 보이면 그 형도 +4.
		 */
		int bandBpp() {
			return bpp <= 2 ? bpp + 4 : bpp;
		}

	}

	private static Geo geo(ImageReader reader, int w, int h) throws IOException {
		int s = Math.max(1, Math.max(w, h) / LONG_EDGE);
		int dw = Math.ceilDiv(w, s), dh = Math.ceilDiv(h, s);
		double k = Math.min(1.0, (double) LONG_EDGE / Math.max(dw, dh));
		ImageTypeSpecifier type = reader.getImageTypes(0).next();
		int bits = 0;
		for (int i = 0; i < type.getNumBands(); i++)
			bits += type.getBitsPerBand(i);
		return new Geo(s, dw, dh, Math.max(1, (int) Math.round(dw * k)), Math.max(1, (int) Math.round(dh * k)),
				Math.max(1, Math.ceilDiv(bits, 8)));
	}

	/** 줄여 읽은 영역 기준 띠 줄 수(1..dh). 계수 버퍼가 있는 JPEG 는 한 띠. */
	static int bandRows(int dw, int dh, int bytesPerPixel, long coefficients, long bandBytes) {
		return coefficients > 0 ? dh : (int) Math.clamp(bandBytes / ((long) dw * bytesPerPixel), 1, dh);
	}

	/**
	 * 줄여 읽은 그림을 띠로 읽어 결과 한 벌(처음부터 최종 방향의 크기)에 누적한다(스펙 4.4.1). 방향은 띠마다 변환과 클립으로 넣는다.
	 */
	static Rendered render(ImageReader reader, boolean jpeg, int o, long coefficients, long bandBytes)
			throws IOException {
		int w = reader.getWidth(0), h = reader.getHeight(0);
		Geo g = geo(reader, w, h);
		int s = g.s(), dh = g.dh(), rw = g.rw(), rh = g.rh();
		BufferedImage dst = new BufferedImage(o >= 5 ? rh : rw, o >= 5 ? rw : rh,
				jpeg ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
		double fy = (double) dh / rh;
		int rowsPer = Math.max(1, (int) Math.round(bandRows(g.dw(), dh, g.bandBpp(), coefficients, bandBytes) / fy));
		AffineTransform base = orient(o, rw, rh);
		ImageReadParam param = reader.getDefaultReadParam();
		param.setSourceSubsampling(s, s, 0, 0);
		int bands = 0;
		Graphics2D g2 = dst.createGraphics();
		try {
			g2.setComposite(AlphaComposite.Src);
			g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			for (int r0 = 0; r0 < rh; r0 += rowsPer) {
				int r1 = Math.min(rh, r0 + rowsPer);
				// 이중선형이 이웃 한 줄을 쓰므로 위아래로 한 줄씩 걸쳐 읽는다 — 안 걸치면 띠 경계에 줄무늬가 생긴다
				int a = Math.max(0, (int) Math.floor((r0 + 0.5) * fy - 0.5));
				int b = Math.min(dh - 1, (int) Math.floor((r1 - 0.5) * fy - 0.5) + 1);
				param.setSourceRegion(new Rectangle(0, a * s, w, (b - a) * s + 1));
				BufferedImage band = reader.read(0, param);
				// 리더가 영역·축소 샘플링을 무시하면(무손실 JPEG 는 그림 전체를 돌려준다) 틀린 그림이 저장된다(최종 검토 I-2)
				if (band.getWidth() != g.dw() || band.getHeight() != b - a + 1)
					throw new IOException("띠 크기가 요청과 다르다");
				AffineTransform t = new AffineTransform(base);
				t.scale((double) rw / band.getWidth(), (double) rh / dh);
				t.translate(0, a);
				g2.setClip(base.createTransformedShape(new Rectangle(0, r0, rw, r1 - r0)));
				g2.drawImage(band, t, null);
				bands++;
			}
		}
		finally {
			g2.dispose();
		}
		return new Rendered(dst, bands);
	}

	/**
	 * 필요량(스펙 4.4.3) = 띠 바이트 × 벌 수 + 결과 화소 × 4(결과 한 벌) + 디코더가 원본 크기로 잡는 바이트 + 8 MiB. 검사는
	 * {@code need * 5 <= available * 4}.
	 */
	static long need(long bandBytes, int copies, long resultPixels, long decoder) {
		return bandBytes * copies + resultPixels * 4 + decoder + SLACK;
	}

	/**
	 * TwelveMonkeys 가 대상 그림과 원 래스터를 따로 잡는 갈래(JPEGImageReader 3.15.3 339~348·417·498행)면 2. 원 형이 3밴드
	 * sRGB 면 위임 갈래라 1, 그 밖(회색·4성분·비 sRGB ICC·PhotoYCC)은 2.
	 * <p>
	 * ponytail: 성분 수가 안 맞는 ICC·잘못된 Adobe APP14·비표준 component id YCbCr 도 그 갈래를 타지만 1 로 센다(드묾) — 보이면
	 * 원 래스터 크기를 따로 센다.
	 */
	private static int jpegCopies(ImageReader reader) throws IOException {
		ImageTypeSpecifier raw = reader.getRawImageType(0);
		return raw != null && raw.getNumBands() == 3 && raw.getColorModel().getColorSpace().isCS_sRGB() ? 1 : 2;
	}

	/**
	 * JPEG 표지를 훑은 값 — 디코더가 원본 크기로 잡는 계수 버퍼 바이트와 SOS(스캔) 수(상한 {@link #MAX_SCANS}). 스캔 수 -1 은 길이
	 * 2 미만 세그먼트 — 거부한다.
	 */
	record JpegScan(long coefficients, int scans) {
	}

	/**
	 * 디코드 전에 표지를 한 번 훑는다(최종 검토 I-1·I-2). 세그먼트는 길이로 건너뛰고(APP1 안 EXIF 작은 그림의 SOF·SOS 를 세지 않는다)
	 * SOS 뒤 엔트로피 구간만 바이트로 훑는다({@code FF00}·채움은 표지가 아니고 SOI·RST·TEM 에는 길이가 없다). 첫 EOI, 잘린 끝,
	 * 길이가 파일 밖이면 거기서 멈춘다(뒤에 스캔이 올 수 없다 — 읽을 수 있는지는 디코더가 판정한다). 길이 2 미만은 멈추지 않고 스캔
	 * 수 -1 — libjpeg 는 COM·APPn 의 그런 길이를 넘기고 계속 읽어(시험으로 확인) 멈추면 뒤의 스캔을 세지 못한다.
	 * <p>
	 * 계수 버퍼: JDK 의 libjpeg 는 점진식이거나 첫 스캔의 성분이 SOF 보다 적으면(jdinput.c has_multiple_scans) 성분마다
	 * 블록(표본 계수 배수로 올림) × 128 바이트를 힙 밖에 잡는다(jdcoefct.c jinit_d_coef_controller) — 축소 샘플링과 무관하게 원본
	 * 크기다. 4:2:0 이면 원본 화소 × 약 3, 4:4:4 면 × 6.
	 */
	static JpegScan jpegScan(byte[] j) {
		int scans = 0, firstScanComps = 0, w = 0, h = 0;
		boolean progressive = false;
		int[] hs = null, vs = null;
		int i = 2;
		while (i + 1 < j.length) {
			int m = j[i + 1] & 255;
			if ((j[i] & 255) != 0xFF || m == 0xFF) {
				i++;
				continue;
			}
			if (m == 0x00 || m == 0x01 || (m >= 0xD0 && m <= 0xD8)) {
				i += 2;
				continue;
			}
			if (m == 0xD9 || i + 4 > j.length)
				break;
			int len = u16(j, i + 2);
			if (len < 2)
				return new JpegScan(0, -1);
			if (i + 2 + len > j.length)
				break;
			boolean sof = m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC;
			if (sof && hs == null && len >= 8 && len >= 8 + 3 * (j[i + 9] & 255)) {
				progressive = m == 0xC2 || m == 0xC6 || m == 0xCA || m == 0xCE;
				h = u16(j, i + 5);
				w = u16(j, i + 7);
				hs = new int[j[i + 9] & 255];
				vs = new int[hs.length];
				for (int c = 0; c < hs.length; c++) {
					hs[c] = (j[i + 11 + 3 * c] & 255) >> 4;
					vs[c] = j[i + 11 + 3 * c] & 15;
				}
			}
			if (m == 0xDA && scans++ == 0 && len >= 3)
				firstScanComps = j[i + 4] & 255;
			i += 2 + len;
		}
		long coef = 0;
		if (hs != null && hs.length > 0 && (progressive || firstScanComps < hs.length)) {
			int hmax = Arrays.stream(hs).max().getAsInt(), vmax = Arrays.stream(vs).max().getAsInt();
			// 표본 계수 0 은 libjpeg 가 거부한다(JERR_BAD_SAMPLING) — 세지 않는다
			if (Arrays.stream(hs).min().getAsInt() > 0 && Arrays.stream(vs).min().getAsInt() > 0)
				for (int c = 0; c < hs.length; c++)
					coef += roundUp(Math.ceilDiv((long) w * hs[c], hmax * 8L), hs[c])
							* roundUp(Math.ceilDiv((long) h * vs[c], vmax * 8L), vs[c]) * 128;
		}
		return new JpegScan(coef, scans);
	}

	private static int u16(byte[] b, int i) {
		return ((b[i] & 255) << 8) | (b[i + 1] & 255);
	}

	private static long roundUp(long v, int k) {
		return Math.ceilDiv(v, k) * k;
	}

	/** EXIF 방향(1~8). 없거나 범위 밖이거나 읽다가 실패하면 1 — 방향을 버릴 뿐 거부하지 않는다. */
	private static int orientation(byte[] in) {
		try (ImageInputStream iis = new ByteArrayImageInputStream(in)) {
			List<JPEGSegment> exif = JPEGSegmentUtil.readSegments(iis, JPEG.APP1, "Exif");
			if (exif.isEmpty())
				return 1;
			DataInputStream data = new DataInputStream(exif.get(0).data());
			data.skipNBytes(1); // "Exif\0" 뒤 채움 1바이트
			try (ImageInputStream tiff = new ByteArrayImageInputStream(data.readAllBytes())) {
				Entry e = new TIFFReader().read(tiff).getEntryById(TIFF.TAG_ORIENTATION);
				if (e != null && e.getValue() instanceof Number n && n.intValue() >= 1 && n.intValue() <= 8)
					return n.intValue();
			}
		}
		catch (IOException | RuntimeException e) {
			// 깨진 EXIF — 1
		}
		return 1;
	}

	/** 축소한 w×h 그림을 방향 o 로 보이게 놓는 변환(원점 왼쪽 위, 화면 좌표). */
	private static AffineTransform orient(int o, int w, int h) {
		return switch (o) {
			case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
			case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
			case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
			case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
			case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
			case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
			case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
			default -> new AffineTransform();
		};
	}

	/**
	 * 썸네일(Phase 2 스펙 6.5): 본문용 결과(방향 반영 뒤)를 긴 변 {@link #THUMB_EDGE} 이하로 한 번 더 줄인다. 원본을 다시 읽지 않는다. 이미
	 * 그 이하면 그 결과를 그대로 다시 인코딩한다. 짧은 변은 1 이상이다(0 이면 BufferedImage 가 던져 정상 사진이 거부된다).
	 * <p>
	 * ponytail: 한 번의 이중선형이라 4배 축소에서 잔무늬가 생길 수 있다 — 화질이 모자라면 반씩 두 번 줄인다.
	 * <p>
	 * ponytail: 썸네일 버퍼(최대 480 × 480 × 4 = 921,600 바이트)는 필요량 식에 넣지 않았다 — SLACK 8 MiB 안이다. Phase 2 끝 측정(R2-10)에서 본다.
	 */
	static BufferedImage thumb(BufferedImage dst) {
		int w = dst.getWidth(), h = dst.getHeight();
		double k = (double) THUMB_EDGE / Math.max(w, h);
		if (k >= 1.0)
			return dst;
		int tw = Math.max(1, (int) Math.round(w * k)), th = Math.max(1, (int) Math.round(h * k));
		BufferedImage t = new BufferedImage(tw, th, dst.getType());
		Graphics2D g = t.createGraphics();
		try {
			g.setComposite(AlphaComposite.Src);
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.drawImage(dst, 0, 0, tw, th, null);
		}
		finally {
			g.dispose();
		}
		return t;
	}

	/** 메타데이터 없이(IIOImage 의 메타데이터 null) {@code out} 파일에 바로 쓴다 — 결과가 힙의 바이트 배열로 머물지 않는다. */
	private static void write(BufferedImage img, boolean jpeg, Path out) throws IOException {
		ImageWriter w = ImageIO.getImageWritersByFormatName(jpeg ? "jpeg" : "png").next();
		try (RandomAccessFile f = new RandomAccessFile(out.toFile(), "rw")) {
			f.setLength(0);
			try (FileImageOutputStream o = new FileImageOutputStream(f)) {
				ImageWriteParam p = w.getDefaultWriteParam();
				if (jpeg) {
					p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
					p.setCompressionQuality(0.85f);
				}
				w.setOutput(o);
				w.write(null, new IIOImage(img, null, null), p);
			}
		}
		finally {
			w.dispose();
		}
	}

	private static Bad bad(Reason r) {
		return new Bad(r, 0, 0, 0);
	}

	/** ImageIO 가 고른 JPEG 리더의 클래스 이름(처리기 INFO 줄과 시험). */
	public static String jpegReaderName() {
		return ImageIO.getImageReadersByFormatName("jpeg").next().getClass().getName();
	}

}
