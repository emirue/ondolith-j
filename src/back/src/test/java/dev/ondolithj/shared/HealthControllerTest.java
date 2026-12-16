package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import dev.ondolithj.Launcher;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HealthControllerTest {

	@TempDir
	Path dir;

	@Test
	void 설치_컨텍스트의_헬스는_install_하나() throws Exception {
		try (var ctx = Launcher.startInstall(dir.resolve("ondolith-j.properties"), "--server.port=0")) {
			String port = ctx.getEnvironment().getProperty("local.server.port");
			HttpResponse<String> r = HttpClient.newHttpClient().send(
					HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/health")).build(),
					HttpResponse.BodyHandlers.ofString());
			assertThat(r.statusCode()).isEqualTo(200);
			// 4-D1(PD-13, U8 (나) — 사용자 확인 전): 판은 싣지 않는다. A-602 가 jar 판과 껍데기 판을 보인다
			assertThat(r.body()).isEqualTo("{\"state\":\"install\"}");
		}
	}
}
