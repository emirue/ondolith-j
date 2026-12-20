package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 배포하는 사람이 관리자 「테마」 화면에 올려 쓰는 예제(examples/themes)는 업로드 검증을 그대로 통과해야 한다. */
class ExampleThemesTest {

	private static final Path DIR = Path.of("../../examples/themes");

	@Test
	void 예제_테마는_업로드_검증을_통과한다() throws IOException {
		List<Path> files;
		try (var s = Files.list(DIR)) {
			files = s.filter(p -> p.toString().endsWith(".json")).sorted().toList();
		}
		assertThat(files).as("examples/themes 에 예제 테마가 있어야 한다").isNotEmpty();
		JsonMapper json = JsonMapper.builder().build();
		for (Path p : files) {
			ThemeSpec.Result r = ThemeSpec.parse(json.readTree(Files.readString(p)), true);
			assertThat(r).as(p.getFileName().toString()).isInstanceOf(ThemeSpec.Ok.class);
		}
	}
}
