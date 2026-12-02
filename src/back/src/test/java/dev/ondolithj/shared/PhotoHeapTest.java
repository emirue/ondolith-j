package dev.ondolithj.shared;

import static dev.ondolithj.shared.PhotoTest.encode;
import static dev.ondolithj.shared.PhotoTest.iccJpeg;
import static dev.ondolithj.shared.PhotoTest.jpeg;
import static dev.ondolithj.shared.PhotoTest.withExif;
import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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

	/** 자식 JVM 을 띄워 마지막 줄(결과)이 expected 인지 본다. 실패 메시지에는 자식의 모든 출력이 붙는다. */
	private void run(byte[] in, String held, String expected) throws IOException, InterruptedException {
		Path input = Files.write(dir.resolve("in-" + System.nanoTime()), in, StandardOpenOption.CREATE_NEW);
		Path output = dir.resolve("out-" + System.nanoTime());
		Path log = dir.resolve("log-" + System.nanoTime());
		Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx64m",
				"-Xms8m", "-XX:+UseSerialGC", "-cp", System.getProperty("java.class.path"),
				PhotoHeapChild.class.getName(), input.toString(), output.toString(), held)
			.redirectErrorStream(true)
			.redirectOutput(log.toFile())
			.start();
		if (!p.waitFor(60, TimeUnit.SECONDS)) {
			p.destroyForcibly();
			throw new AssertionError("자식 JVM 이 60초 안에 끝나지 않았다");
		}
		String all = Files.readString(log);
		assertThat(p.exitValue()).as("자식 종료 코드, 출력:%n%s", all).isZero();
		String[] lines = all.strip().split("\\R");
		assertThat(lines[lines.length - 1]).as("자식 출력:%n%s", all).isEqualTo(expected);
	}

}
