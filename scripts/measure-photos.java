import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/**
 * M7 입력 사진(1-C3 스펙 11.2). JDK 만 쓴다: {@code java measure-photos.java <폴더>} → {@code <이름>.jpg|.png} 열한 장,
 * stdout 에 {@code 이름 형식 폭 높이 바이트}(measure.sh 의 photo_inputs_ok 가 본다). 씨앗이 고정이라 회차마다 같은 바이트다.
 */
class MeasurePhotos {

	/** JPEG 품질과 잡음 폭. photos.txt 를 보고 정했다 — main 이 3~6 MB, big(2,400만 화소)이 10 MiB 안. */
	static final float QUALITY = 0.9f;

	static final int NOISE = 14;

	public static void main(String[] args) throws IOException {
		Path dir = Path.of(args[0]);
		WritableRaster main = field(4000, 3000, 1);
		jpeg(dir, "main", main, false, false, 6);
		jpeg(dir, "icc", main, true, false, 6);
		jpeg(dir, "p8m", field(3264, 2448, 2), false, false, 6);
		jpeg(dir, "p5m", field(2560, 1920, 3), false, false, 0);
		jpeg(dir, "big", field(6000, 4000, 4), false, false, 6);
		jpeg(dir, "w43j", field(3839, 2879, 5), false, false, 6);
		jpeg(dir, "w11j", field(3839, 3839, 6), false, false, 6);
		png(dir, "w43p", 3839, 2879, 8);
		png(dir, "w11p", 3839, 3839, 8);
		png(dir, "w11p16", 3839, 3839, 16);
		// 점진식(최종 검토 I-1): main 과 같은 픽셀, JDK 쓰개의 점진식 스캔 순서
		jpeg(dir, "prog", main, false, true, 6);
	}

	/** 매끈한 색면 + 고정 씨앗 잡음, 화소 순서 RGB. */
	static WritableRaster field(int w, int h, long seed) {
		WritableRaster r = Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, w, h, 3, null);
		byte[] d = ((DataBufferByte) r.getDataBuffer()).getData();
		Random rnd = new Random(seed);
		int i = 0;
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int[] c = { 60 + 140 * x / w, 60 + 140 * y / h, 200 - 140 * (x + y) / (w + h) };
				for (int v : c) {
					d[i++] = (byte) Math.clamp(v + rnd.nextInt(2 * NOISE + 1) - NOISE, 0, 255);
				}
			}
		}
		return r;
	}

	/**
	 * icc 면 색 모델이 CS_LINEAR_RGB ICC 인 그림을 메타데이터 없이 쓴다 — 그래야 APP2 에 비 sRGB 프로파일이 들어간다(Task 1 탐침:
	 * sRGB 그림에 app2ICC 노드를 달면 sRGB 가 써진다). progressive 면 점진식(SOF2). orientation 이 0 이 아니면 EXIF 방향을 SOI 뒤에
	 * 넣는다(PhotoTest.withExif 꼴).
	 */
	static void jpeg(Path dir, String name, WritableRaster r, boolean icc, boolean progressive, int orientation)
			throws IOException {
		ColorSpace cs = icc ? new ICC_ColorSpace(ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB))
				: ColorSpace.getInstance(ColorSpace.CS_sRGB);
		BufferedImage img = new BufferedImage(
				new ComponentColorModel(cs, false, false, Transparency.OPAQUE, DataBuffer.TYPE_BYTE), r, false, null);
		ImageWriter w = ImageIO.getImageWritersByFormatName("jpeg").next();
		ImageWriteParam p = w.getDefaultWriteParam();
		p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
		p.setCompressionQuality(QUALITY);
		if (progressive) {
			p.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
		}
		ByteArrayOutputStream bo = new ByteArrayOutputStream();
		try (ImageOutputStream o = ImageIO.createImageOutputStream(bo)) {
			w.setOutput(o);
			w.write(null, new IIOImage(img, null, null), p);
		}
		w.dispose();
		byte[] j = bo.toByteArray();
		// 조용히 sRGB 로 써지면 icc 줄이 가짜로 통과한다 — 여기서 멈춘다
		if (new String(j, StandardCharsets.ISO_8859_1).contains("ICC_PROFILE") != icc) {
			throw new IllegalStateException(name + ": ICC_PROFILE 있음 ≠ " + icc);
		}
		// 점진식 줄도 조용히 기본식으로 써지면 가짜로 통과한다 — SOF2(FFC2) 유무를 본다
		if (sof2(j) != progressive) {
			throw new IllegalStateException(name + ": SOF2 있음 ≠ " + progressive);
		}
		if (orientation != 0) {
			j = withExif(j, orientation);
		}
		write(dir, name, "jpeg", r.getWidth(), r.getHeight(), j);
	}

	/** 압축이 잘 되는 매끈한 색면, RGBA(알파는 불투명), 표본 bits 비트. */
	static void png(Path dir, String name, int w, int h, int bits) throws IOException {
		ComponentColorModel cm = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB), true, false,
				Transparency.TRANSLUCENT, bits == 8 ? DataBuffer.TYPE_BYTE : DataBuffer.TYPE_USHORT);
		WritableRaster r = cm.createCompatibleWritableRaster(w, h);
		// 16비트는 8비트 값 × 257(위·아래 바이트가 같다) — 그래야 10 MiB 안에 든다(곧은 16비트 기울기는 37 MB 였다)
		int k = bits == 8 ? 1 : 257;
		int[] px = new int[4];
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				px[0] = 255 * x / (w - 1) * k;
				px[1] = 255 * y / (h - 1) * k;
				px[2] = (255 - 255 * x / (w - 1)) * k;
				px[3] = 255 * k;
				r.setPixel(x, y, px);
			}
		}
		ByteArrayOutputStream bo = new ByteArrayOutputStream();
		if (!ImageIO.write(new BufferedImage(cm, r, false, null), "png", bo)) {
			throw new IllegalStateException(name + ": PNG 쓰개 없음");
		}
		byte[] b = bo.toByteArray();
		// IHDR 의 비트 깊이(24)·색 형(25, 6 = RGBA)
		if (b[24] != bits || b[25] != 6) {
			throw new IllegalStateException(name + ": IHDR 비트 " + b[24] + " 색 형 " + b[25]);
		}
		write(dir, name, "png", w, h, b);
	}

	static void write(Path dir, String name, String format, int w, int h, byte[] b) throws IOException {
		Files.write(dir.resolve(name + (format.equals("jpeg") ? ".jpg" : ".png")), b);
		System.out.println(name + " " + format + " " + w + " " + h + " " + b.length);
	}

	/** SOI 뒤 세그먼트를 길이로 걸어 SOS 전에 SOF2 가 있으면 참. */
	static boolean sof2(byte[] j) {
		for (int i = 2; i + 4 <= j.length && (j[i] & 255) == 0xFF; i += 2 + (((j[i + 2] & 255) << 8) | (j[i + 3] & 255))) {
			int m = j[i + 1] & 255;
			if (m == 0xC2) {
				return true;
			}
			if (m == 0xDA) {
				return false;
			}
		}
		return false;
	}

	static byte[] withExif(byte[] jpeg, int orientation) {
		ByteBuffer t = ByteBuffer.allocate(26);
		t.put((byte) 'M').put((byte) 'M').putShort((short) 42).putInt(8);
		t.putShort((short) 1).putShort((short) 0x0112).putShort((short) 3).putInt(1);
		t.putShort((short) orientation).putShort((short) 0).putInt(0);
		byte[] payload = concat("Exif\0\0".getBytes(StandardCharsets.US_ASCII), t.array());
		int len = payload.length + 2;
		byte[] seg = concat(new byte[] { (byte) 0xFF, (byte) 0xE1, (byte) (len >> 8), (byte) len }, payload);
		return concat(concat(Arrays.copyOf(jpeg, 2), seg), Arrays.copyOfRange(jpeg, 2, jpeg.length));
	}

	static byte[] concat(byte[] a, byte[] b) {
		byte[] r = Arrays.copyOf(a, a.length + b.length);
		System.arraycopy(b, 0, r, a.length, b.length);
		return r;
	}

}
