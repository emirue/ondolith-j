package dev.ondolithj.ops;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 루프백 가짜 S3(4-D 스펙 2절). 받은 요청의 경로·If-None-Match 를 적고, 답은 시험이 reply 로 정한다. 요청마다 가상 스레드라 늦은 답이 다른 요청을
 * 막지 않는다. 다른 패키지의 시험도 껍데기를 켜려고 쓴다(ThemeScreensApiTest).
 */
public final class FakeS3 implements AutoCloseable {

	record Seen(String path, String ifNoneMatch) {
	}

	interface Reply {
		void send(HttpExchange x) throws Exception;
	}

	/** 손으로 만든 껍데기. CSP <meta> 가 head 첫 자식이고 판 <meta> 가 있다. */
	static final String SHELL = "<!doctype html>\n<html lang=\"ko\">\n  <head>\n"
			+ "    <meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'self'\">\n    <meta charset=\"UTF-8\" />\n"
			+ "    <title>ondolith-j</title>\n    <meta name=\"ondolith-version\" content=\"1.2.3\">\n"
			+ "    <script type=\"module\" crossorigin src=\"/assets/index-x.js\"></script>\n  </head>\n"
			+ "  <body>\n    <div id=\"root\"></div>\n  </body>\n</html>\n";

	final List<Seen> seen = new CopyOnWriteArrayList<>();

	volatile Reply reply = html(SHELL, "\"e1\"");

	private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

	private final HttpServer server;

	public FakeS3() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(threads);
		server.createContext("/", x -> {
			seen.add(new Seen(x.getRequestURI().getRawPath(), x.getRequestHeaders().getFirst("If-None-Match")));
			try {
				reply.send(x);
			}
			catch (Exception e) {
				// 받는 쪽이 끊었다(시한·상한 시험)
			}
			finally {
				x.close();
			}
		});
		server.start();
	}

	int port() {
		return server.getAddress().getPort();
	}

	/** 껍데기 주소(설정 값). 판 마디와 index.html 은 ShellSource 가 붙인다. */
	public String base() {
		return "http://127.0.0.1:" + port() + "/assets/t/";
	}

	static Reply html(String body, String etag) {
		return bytes(200, "text/html; charset=utf-8", body.getBytes(StandardCharsets.UTF_8), etag);
	}

	static Reply bytes(int status, String type, byte[] body, String etag) {
		return x -> {
			if (type != null) {
				x.getResponseHeaders().set("Content-Type", type);
			}
			if (etag != null) {
				x.getResponseHeaders().set("ETag", etag);
			}
			x.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
			try (OutputStream out = x.getResponseBody()) {
				out.write(body);
			}
		};
	}

	static Reply status(int status) {
		return bytes(status, null, new byte[0], null);
	}

	static Reply delayed(long millis, Reply then) {
		return x -> {
			Thread.sleep(millis);
			then.send(x);
		};
	}

	@Override
	public void close() {
		server.stop(0);
		threads.shutdownNow();
	}
}
