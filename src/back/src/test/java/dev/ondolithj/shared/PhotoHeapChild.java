package dev.ondolithj.shared;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.ref.Reference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.function.LongSupplier;
import javax.imageio.ImageIO;

/**
 * {@link PhotoHeapTest} 가 작은 힙으로 띄우는 자식 JVM 의 {@code main}. 인자: 입력 파일, 출력 파일, 붙잡을 바이트 또는
 * {@code edge}. 숫자면 그만큼 붙잡고 가용량 공급자로 사전 검사를 우회해(디코더만 본다) 처리한다. {@code edge} 면 가용량 공급자가
 * 처리기와 같은 {@code Runtime} 식이고, 붙잡는 양은 가용량이 필요량의 5/4 바로 위가 되게 역산한다(식이 통과시킨 직후의 힙). 마지막
 * 줄은 {@code OK 폭 높이}·{@code FAIL 이유}·{@code OOM} 중 하나다. 네 번째 인자가 있으면 붙잡은 것을 놓고 작은 JPEG 를 한 번 더
 * 처리해 그 결과를 마지막 줄로 쓴다(처리 뒤에 리더·힙이 정리됐는지).
 */
public final class PhotoHeapChild {

	/** 처리기가 검사 전에 잡는 작은 객체(리더·스트림)와 gc 로 못 줄이는 오차를 덮는 값. */
	static final long MARGIN = 256 * 1024;

	private PhotoHeapChild() {
	}

	private static void warmUp(Path out, Path thumb) throws Exception {
		for (boolean png : new boolean[] { false, true }) {
			ByteArrayOutputStream bo = new ByteArrayOutputStream();
			ImageIO.write(new BufferedImage(64, 64, png ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB),
					png ? "png" : "jpg", bo);
			Photo.process(bo.toByteArray(), png ? "image/png" : "image/jpeg", () -> 1L << 40, out, thumb);
		}
	}

	public static void main(String[] args) throws Exception {
		byte[] in = Files.readAllBytes(Path.of(args[0]));
		Path out = Path.of(args[1]);
		Path thumb = Path.of(args[1] + "-thumb");
		String declared = (in[0] & 255) == 0xFF ? "image/jpeg" : "image/png";
		Runtime rt = Runtime.getRuntime();
		LongSupplier available = () -> 1L << 40;
		byte[] held;
		if (args[2].equals("edge")) {
			// 가용량 0 이면 처리기가 디코드 없이 필요량을 Bad 에 실어 돌려준다 — 식을 다시 쓰지 않고 그 숫자를 쓴다
			if (!(Photo.process(in, declared, () -> 0L, out, thumb) instanceof Photo.Bad b) || b.reason() != Photo.Reason.MEMORY) {
				System.out.println("FAIL probe");
				return;
			}
			long target = Math.ceilDiv(b.need() * 5, 4L) + MARGIN;
			System.gc();
			held = new byte[(int) (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory()) - target)];
			Arrays.fill(held, (byte) 1);
			System.gc();
			System.out.println("INFO need=" + b.need() + " target=" + target + " max=" + rt.maxMemory());
			available = () -> {
				long v = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory());
				System.out.println("AVAIL " + v);
				return v;
			};
		}
		else {
			// 시작 때 사용 힙이 (서버의 유휴 힙 H) + 입력이 되게 한다 — 디코더·ImageIO 클래스를 먼저 올려 그 몫을 H 안에 넣고 붙잡는
			// 양에서 뺀다(조사 탐침의 방법, 결정 문서 「조사 결과 — 줄 단위(띠) 읽기」). 안 빼면 그 몫(약 2 MB)만큼 H 를 더 쥐는 셈이다
			warmUp(out, thumb);
			System.gc();
			long start = Integer.parseInt(args[2]) + in.length;
			held = new byte[(int) (start - (rt.totalMemory() - rt.freeMemory()))];
			Arrays.fill(held, (byte) 1);
		}
		String result;
		try {
			result = switch (Photo.process(in, declared, available, out, thumb)) {
				case Photo.Ok ok -> "OK " + ok.width() + " " + ok.height();
				case Photo.Bad bad -> "FAIL " + bad.reason();
			};
		}
		catch (OutOfMemoryError e) {
			result = "OOM";
		}
		Reference.reachabilityFence(held);
		System.out.println(result);
		if (args.length > 3) {
			held = null;
			System.gc();
			ByteArrayOutputStream bo = new ByteArrayOutputStream();
			ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "jpg", bo);
			Photo.Result again = Photo.process(bo.toByteArray(), "image/jpeg", () -> 1L << 40, out, thumb);
			System.out.println(again instanceof Photo.Ok ok ? "OK " + ok.width() + " " + ok.height() : "FAIL " + again);
		}
	}

}
