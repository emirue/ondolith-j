package dev.ondolithj.shared;

import static dev.ondolithj.shared.PhotoTest.encode;
import static dev.ondolithj.shared.PhotoTest.iccJpeg;
import static dev.ondolithj.shared.PhotoTest.jpeg;
import static dev.ondolithj.shared.PhotoTest.withExif;
import static dev.ondolithj.shared.PhotoTest.zeroPng;
import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 띠 읽기가 작은 힙에서 실제로 이득인지 본다(스펙 4.4.6-6) — 「전체를 읽은 뒤 띠만 그리는」 변이처럼 화소는 같고 메모리만 다른 변이는
 * 이 시험과 M7 만 잡는다. 자식 JVM 이라 느리다.
 * <p>
 * ponytail: -Xmx64m 은 맥 JDK 25 에서 맞춘 값이고 Linux CI 에서 안정적인지는 컨테이너 한 번만 확인했다 — CI 에서 흔들리면 값을
 * 키우지 말고 입력·붙잡는 양을 다시 본다.
 */
class PhotoHeapTest {

	/** 관문 진단의 유휴 Full GC 뒤 힙(스펙 4.4.6-6). */
	static final String HELD = "28747237";

	@TempDir
	Path dir;

	@Test
	void 작은_힙에서_네_입력이_모두_처리된다() throws Exception {
		run(withExif(iccJpeg(3264, 2448), 6), HELD, "OK 1440 1920");
		run(jpeg(3264, 2448), HELD, "OK 1920 1440");
		run(iccJpeg(4000, 3000), HELD, "OK 1920 1440");
		run(encode(new BufferedImage(3839, 3839, BufferedImage.TYPE_INT_ARGB), "png"), HELD, "OK 1920 1920");
	}

	/** 가용량이 필요량의 5/4 바로 위일 때 — 식이 통과시킨 입력을 디코더가 실제로 처리해야 한다(스펙 4.4.8). */
	@Test
	void 가용량이_필요량_5_4_바로_위여도_처리된다() throws Exception {
		run(jpeg(6000, 4000), "edge", "OK 1920 1281");
		run(iccJpeg(4000, 3000), "edge", "OK 1920 1440");
	}

	/**
	 * Java2D 가 직접 변환하지 못하는 형(저비트 회색·팔레트·회색+알파·16비트 회색)은 drawImage 가 띠를 int 화소로 한 벌 더 만든다
	 * (최종 검토 I-1) — 식이 띠를 화소당 바이트로만 세면 통과한 뒤 힙이 모자란다. 마지막 줄(16비트 회색+알파, 화소당 4바이트라 +4 를 세지
	 * 않는 쪽)은 고치기 전에도 통과한다 — 25% 여유가 그 한 벌을 덮는다는 것을 묶어 둔 경계다(Red 없음).
	 */
	@ParameterizedTest
	@CsvSource({ "1,0", "2,3", "8,4", "16,0", "16,4" })
	void 저비트_회색_PNG_도_가용량이_필요량_5_4_바로_위면_처리된다(int bits, int colorType) throws Exception {
		run(zeroPng(3839, 3839, bits, colorType), "edge", "OK 1920 1920");
	}

	/**
	 * 처리 중 힙이 바닥나면 {@code OutOfMemoryError} 가 처리기 밖으로 나가 500 이 되지 않고 「읽을 수 없음」이며, 리더가 정리돼 이어서
	 * 처리된다(최종 검토 I-1 의 방어 한 겹). 붙잡는 양이 입력(4000×3000 ICC)에 모자랄 만큼 크다.
	 */
	@Test
	void 힙이_바닥나면_UNREADABLE_이고_이어서_처리된다() throws Exception {
		String all = run(iccJpeg(4000, 3000), "38000000", "OK 64 64", "again");
		assertThat(all).as("첫 처리").contains("\nFAIL UNREADABLE\n");
	}

	/** 자식 JVM 을 띄워 마지막 줄(결과)이 expected 인지 본다. 실패 메시지에는 자식의 모든 출력이 붙고, 그 출력 전체(앞에 줄바꿈 하나)를 돌려준다. */
	private String run(byte[] in, String held, String expected, String... more) throws IOException, InterruptedException {
		Path input = Files.write(dir.resolve("in-" + System.nanoTime()), in, StandardOpenOption.CREATE_NEW);
		Path output = dir.resolve("out-" + System.nanoTime());
		Path log = dir.resolve("log-" + System.nanoTime());
		List<String> cmd = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
				"-Xmx64m", "-Xms8m", "-XX:+UseSerialGC", "-cp", System.getProperty("java.class.path"),
				PhotoHeapChild.class.getName(), input.toString(), output.toString(), held));
		cmd.addAll(List.of(more));
		Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log.toFile()).start();
		if (!p.waitFor(60, TimeUnit.SECONDS)) {
			p.destroyForcibly();
			throw new AssertionError("자식 JVM 이 60초 안에 끝나지 않았다");
		}
		String all = Files.readString(log);
		assertThat(p.exitValue()).as("자식 종료 코드, 출력:%n%s", all).isZero();
		String[] lines = all.strip().split("\\R");
		assertThat(lines[lines.length - 1]).as("자식 출력:%n%s", all).isEqualTo(expected);
		return "\n" + all;
	}

}
