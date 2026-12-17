package dev.ondolithj.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.ondolithj.TestHttp;
import dev.ondolithj.auth.AuthFixture;
import dev.ondolithj.shared.FakeBucket;
import dev.ondolithj.shared.FileStorage;
import dev.ondolithj.shared.OperationLog;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 자동 백업(6-E, FR-715). 스케줄러 타이머는 멈추고 tick 을 직접 부른다 — 시계는 주입하고 실제 시간을 기다리지 않는다(만들기가 끝나기만 기다린다).
 * pg_dump 는 가짜 셸 스크립트다: 부를 때마다 한 줄 적고, 문 파일이 있는 동안 기다리고, 실패 파일이 있으면 stderr 에 적고 3 으로 끝난다.
 * 묶음 안의 덤프·업로드는 BackupsTest·BackupApiTest 가 본다.
 */
class AutoBackupTest {

	static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

	static final JsonMapper JSON = JsonMapper.builder().build();

	static final AtomicInteger SEQ = new AtomicInteger();

	static AuthFixture f;

	static AutoBackup auto;

	static Backups backups;

	static Path dir;

	static Path calls;

	static Path gate;

	static Path fail;

	/** 6-F4: 파일 저장소가 S3 일 때 자동 묶음을 받는 루프백 가짜 버킷. */
	static FakeBucket bucket;

	/** 이 시험이 시작한 DB 시각 — 작업 로그는 지울 수 없어(V3 트리거) 이 뒤의 행만 센다. */
	static java.sql.Timestamp since;

	@BeforeAll
	static void start() throws Exception {
		Path work = Files.createTempDirectory("auto-backup");
		calls = work.resolve("calls");
		gate = work.resolve("gate");
		fail = work.resolve("fail");
		Path script = work.resolve("pg_dump");
		Files.writeString(script, "#!/bin/sh\necho call >> '" + calls + "'\nwhile [ -f '" + gate + "' ]; do sleep 0.05; done\n"
				+ "if [ -f '" + fail + "' ]; then echo boom-stderr >&2; exit 3; fi\nprintf 'PGDMP-fake'\n");
		Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
		f = new AuthFixture().start(false, "--ondolithj.backup.pg-dump=" + script);
		auto = f.ctx.getBean(AutoBackup.class);
		auto.destroy();
		backups = f.ctx.getBean(Backups.class);
		dir = f.config.backupDir();
		bucket = new FakeBucket("backups-6f4", "fake-access-key-6f4", "ap-northeast-2");
	}

	@AfterAll
	static void stop() {
		bucket.close();
		f.close();
	}

	@BeforeEach
	void clean() throws Exception {
		Files.deleteIfExists(gate);
		Files.deleteIfExists(fail);
		Files.deleteIfExists(calls);
		f.sql("DELETE FROM settings WHERE key LIKE 'backup.%'");
		f.sql("DELETE FROM settings WHERE key LIKE 'storage.%'");
		bucket.rejectCode = null;
		bucket.rejectOnly = null;
		bucket.truncate = false;
		auto.tried = null;
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT clock_timestamp()"); ResultSet r = s.executeQuery()) {
			r.next();
			since = r.getTimestamp(1);
		}
		if (Files.isDirectory(dir)) {
			try (Stream<Path> s = Files.list(dir)) {
				for (Path p : s.toList()) {
					Files.delete(p);
				}
			}
		}
	}

	@AfterEach
	void idle() throws Exception {
		Files.deleteIfExists(gate);
		awaitIdle();
	}

	static void at(String local, ZoneId zone) {
		auto.clock = Clock.fixed(ZonedDateTime.of(java.time.LocalDateTime.parse(local), zone).toInstant(), zone);
	}

	static void at(String local) {
		at(local, SEOUL);
	}

	static void settings(boolean enabled, int hour, int keep) throws Exception {
		f.sql("INSERT INTO settings (key, value) VALUES ('backup.auto', ?), ('backup.hour', ?), ('backup.keep', ?) "
				+ "ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value", String.valueOf(enabled), String.valueOf(hour), String.valueOf(keep));
	}

	static Backups.Status awaitIdle() throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (backups.status().state().equals("running")) {
			assertThat(System.nanoTime()).as("백업이 30초 안에 끝나지 않았다").isLessThan(deadline);
			Thread.sleep(20);
		}
		return backups.status();
	}

	/** tick 한 번 뒤 만들기가 끝날 때까지. */
	static void tick(AutoBackup a) throws InterruptedException {
		a.tick();
		awaitIdle();
	}

	static long called() throws Exception {
		return Files.exists(calls) ? Files.readAllLines(calls).size() : 0;
	}

	static List<String> autoIds() {
		return backups.list().stream().filter(Backups.BackupFile::auto).map(Backups.BackupFile::id).toList();
	}

	/** 시스템 주체(사람 없음 — actor_user_id NULL, actor_email '')의 backup.auto 행: target_id → summary. */
	static Map<String, String> systemRows() throws Exception {
		Map<String, String> out = new TreeMap<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT target_id, summary FROM operation_logs WHERE action = 'backup.auto' "
						+ "AND target_type = 'backup' AND actor_user_id IS NULL AND actor_email = '' AND ip IS NULL AND created_at >= ?")) {
			s.setTimestamp(1, since);
			try (ResultSet r = s.executeQuery()) {
				while (r.next()) {
					out.put(r.getString(1), r.getString(2));
				}
			}
		}
		return out;
	}

	static long rows(String action) throws Exception {
		try (Connection c = f.db(); PreparedStatement s = c.prepareStatement("SELECT count(*) FROM operation_logs WHERE action = ?")) {
			s.setString(1, action);
			try (ResultSet r = s.executeQuery()) {
				r.next();
				return r.getLong(1);
			}
		}
	}

	static AutoBackup restarted() {
		AutoBackup a = new AutoBackup(f.ctx.getBean(JdbcClient.class), f.ctx.getBean(TransactionTemplate.class), backups,
				f.ctx.getBean(OperationLog.class), f.ctx.getBean(FileStorage.class));
		a.clock = auto.clock;
		return a;
	}

	static Instant instant(String local) {
		return ZonedDateTime.of(java.time.LocalDateTime.parse(local), SEOUL).toInstant();
	}

	@Test
	void 켜고_정한_시가_되면_자동_묶음을_하나_만들고_시스템_주체로_남긴다() throws Exception {
		settings(true, 3, 7);
		// 오늘 만든 수동 묶음은 「오늘 만들었다」로 세지 않는다
		Files.createDirectories(dir);
		Files.writeString(dir.resolve("ondolith-j-backup-20261216-010000-000.zip"), "manual");
		at("2026-12-16T02:59:59");
		tick(auto);
		assertThat(called()).isZero();
		assertThat(auto.view().nextAt()).isEqualTo(instant("2026-12-16T03:00:00"));
		at("2026-12-16T03:00:00");
		tick(auto);
		assertThat(called()).isEqualTo(1);
		assertThat(autoIds()).containsExactly("20261216-030000-000-auto");
		assertThat(systemRows()).isEqualTo(Map.of("20261216-030000-000-auto", "만들었습니다"));
		AutoBackup.AutoView v = auto.view();
		assertThat(v).isEqualTo(new AutoBackup.AutoView(true, 3, 7, "Asia/Seoul", instant("2026-12-16T03:00:00"),
				"이 서버 ondolith-j-backup-20261216-030000-000-auto.zip", instant("2026-12-17T03:00:00"), null, null, false));
	}

	@Test
	void 같은_날에는_다시_만들지_않고_재시작해도_그렇다() throws Exception {
		settings(true, 3, 7);
		at("2026-12-16T03:00:00");
		tick(auto);
		at("2026-12-16T03:59:00");
		tick(auto);
		tick(restarted());
		assertThat(called()).isEqualTo(1);
		// 다음 날 같은 시
		at("2026-12-17T03:00:00");
		tick(restarted());
		assertThat(called()).isEqualTo(2);
		assertThat(autoIds()).containsExactly("20261217-030000-000-auto", "20261216-030000-000-auto");
	}

	@Test
	void 실패한_날은_다시_시도하지_않고_이전_자동_묶음이_그대로이고_실패_요약만_보인다() throws Exception {
		settings(true, 3, 1);
		at("2026-12-15T03:00:00");
		tick(auto);
		byte[] kept = Files.readAllBytes(dir.resolve("ondolith-j-backup-20261215-030000-000-auto.zip"));
		Files.createFile(fail);
		at("2026-12-16T03:00:00");
		tick(auto);
		assertThat(called()).isEqualTo(2);
		assertThat(autoIds()).containsExactly("20261215-030000-000-auto");
		assertThat(Files.readAllBytes(dir.resolve("ondolith-j-backup-20261215-030000-000-auto.zip"))).isEqualTo(kept);
		String why = "pg_dump 가 실패했습니다(종료 3). 자세한 내용은 서버 로그를 보세요";
		assertThat(auto.view()).isEqualTo(new AutoBackup.AutoView(true, 3, 1, "Asia/Seoul", instant("2026-12-15T03:00:00"),
				"이 서버 ondolith-j-backup-20261215-030000-000-auto.zip", instant("2026-12-17T03:00:00"), instant("2026-12-16T03:00:00"), why,
				false));
		assertThat(systemRows()).containsEntry("20261216-030000-000-auto", "실패: " + why);
		assertThat(systemRows().toString()).doesNotContain("boom-stderr").doesNotContain(dir.toString());
		// 원인을 고쳐도 그날은 다시 하지 않는다(재시작해도) — 다음 날 만들고, 실패 요약은 사라진다
		Files.delete(fail);
		at("2026-12-16T03:30:00");
		tick(auto);
		tick(restarted());
		assertThat(called()).isEqualTo(2);
		at("2026-12-17T03:00:00");
		tick(auto);
		assertThat(autoIds()).containsExactly("20261217-030000-000-auto");
		assertThat(auto.view().failure()).isNull();
		assertThat(auto.view().failedAt()).isNull();
	}

	@Test
	void 자정_경계와_시는_서버_시계의_시간대로_가른다() throws Exception {
		settings(true, 0, 7);
		at("2026-12-16T23:59:59");
		tick(auto);
		assertThat(called()).isZero();
		assertThat(auto.view().nextAt()).isEqualTo(instant("2026-12-17T00:00:00"));
		// 같은 순간(2026-12-16T15:00Z)이라도 UTC 시계면 15시라 만들지 않는다
		at("2026-12-16T15:00:00", ZoneId.of("UTC"));
		tick(auto);
		assertThat(called()).isZero();
		assertThat(auto.view().zone()).isEqualTo("UTC");
		at("2026-12-17T00:00:00");
		tick(auto);
		assertThat(autoIds()).containsExactly("20261217-000000-000-auto");
		// 그 날(서울 17일)에는 다시 하지 않고, 서울 18일 0시에 한다
		at("2026-12-17T00:59:59");
		tick(auto);
		assertThat(called()).isEqualTo(1);
		at("2026-12-18T00:00:00");
		tick(auto);
		assertThat(called()).isEqualTo(2);
	}

	@Test
	void 그_시에_꺼져_있었으면_그날은_따라잡지_않는다() throws Exception {
		settings(true, 3, 7);
		at("2026-12-16T04:00:00");
		tick(auto);
		assertThat(called()).isZero();
		assertThat(auto.view().nextAt()).isEqualTo(instant("2026-12-17T03:00:00"));
	}

	@Test
	void 보관_개수를_넘으면_새_묶음을_다_만든_뒤_오래된_자동_묶음부터_지운다() throws Exception {
		settings(true, 3, 2);
		for (String day : List.of("2026-12-13", "2026-12-14", "2026-12-15")) {
			at(day + "T03:00:00");
			tick(auto);
		}
		assertThat(autoIds()).containsExactly("20261215-030000-000-auto", "20261214-030000-000-auto");
		Files.writeString(dir.resolve("ondolith-j-backup-20261201-010000-000.zip"), "manual");
		settings(true, 3, 1);
		at("2026-12-16T03:00:00");
		tick(auto);
		assertThat(autoIds()).containsExactly("20261216-030000-000-auto");
		assertThat(backups.list()).extracting(Backups.BackupFile::id).containsExactly("20261216-030000-000-auto", "20261201-010000-000");
	}

	@Test
	void 끄면_정한_시에도_만들지_않고_고른_적이_없으면_꺼짐_0시_7개다() throws Exception {
		at("2026-12-16T00:00:00");
		tick(auto);
		assertThat(auto.view()).isEqualTo(new AutoBackup.AutoView(false, 0, 7, "Asia/Seoul", null, null, null, null, null, false));
		settings(false, 0, 7);
		tick(auto);
		assertThat(called()).isZero();
		assertThat(autoIds()).isEmpty();
	}

	@Test
	void 수동_백업이_도는_중이면_양보하고_다음_분에_만든다() throws Exception {
		settings(true, 3, 7);
		Files.createFile(gate);
		String manual = backups.start().orElseThrow();
		at("2026-12-16T03:00:00");
		auto.tick();
		assertThat(backups.status()).isEqualTo(new Backups.Status("running", manual, null));
		Files.delete(gate);
		awaitIdle();
		assertThat(autoIds()).isEmpty();
		at("2026-12-16T03:01:00");
		tick(auto);
		assertThat(autoIds()).containsExactly("20261216-030100-000-auto");
	}

	@Test
	void 끝_기록을_설정_표에_쓰지_못해도_그_시_안에서_다시_만들지_않는다() throws Exception {
		// 6-E 독립 검토 m-1 — 기록이 빠지면 매분 다시 만들고 보관 정리가 옛 묶음을 갈아 치운다
		settings(true, 3, 1);
		f.sql("CREATE FUNCTION p6e_state_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'p6e'; END $$");
		try {
			f.sql("CREATE TRIGGER p6e_state_fail BEFORE INSERT OR UPDATE ON settings FOR EACH ROW "
					+ "WHEN (NEW.key IN ('backup.auto_last_at', 'backup.auto_failed_at', 'backup.auto_failure')) EXECUTE FUNCTION p6e_state_fail()");
			at("2026-12-16T03:00:00");
			tick(auto);
			at("2026-12-16T03:01:00");
			tick(auto);
		}
		finally {
			f.sql("DROP TRIGGER IF EXISTS p6e_state_fail ON settings");
			f.sql("DROP FUNCTION IF EXISTS p6e_state_fail()");
		}
		assertThat(called()).isEqualTo(1);
		assertThat(autoIds()).containsExactly("20261216-030000-000-auto");
		assertThat(auto.view().nextAt()).isEqualTo(instant("2026-12-17T03:00:00"));
		at("2026-12-17T03:00:00");
		tick(auto);
		assertThat(autoIds()).containsExactly("20261217-030000-000-auto");
	}

	@Test
	void 깨진_상태_시각은_없는_것으로_보고_화면과_자동_백업이_멈추지_않는다() throws Exception {
		// 6-E 독립 검토 m-2 — SQL 로 들어온 값이 시각 꼴이 아니어도 백업 화면 전체가 500 이 되지 않게
		settings(true, 3, 7);
		f.sql("INSERT INTO settings (key, value) VALUES ('backup.auto_last_at', 'not-a-time'), ('backup.auto_failed_at', '2026-12-16'), "
				+ "('backup.auto_failure', 'x')");
		at("2026-12-16T02:00:00");
		HttpResponse<String> r = as("admin").get("/api/admin/backups");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		JsonNode a = JSON.readTree(r.body()).get("auto");
		assertThat(a.get("last_at").isNull()).isTrue();
		assertThat(a.get("failed_at").isNull()).isTrue();
		assertThat(a.get("failure").isNull()).isTrue();
		assertThat(Instant.parse(a.get("next_at").asString())).isEqualTo(instant("2026-12-16T03:00:00"));
		at("2026-12-16T03:00:00");
		tick(auto);
		assertThat(autoIds()).containsExactly("20261216-030000-000-auto");
	}

	// --- A-604 API ---

	static TestHttp as(String role) throws Exception {
		String email = "auto" + SEQ.incrementAndGet() + "@ondolith.test";
		f.user(email, role);
		return f.loginAs(email);
	}

	static Map<String, String> stored() throws Exception {
		Map<String, String> out = new TreeMap<>();
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT key, value FROM settings WHERE key IN ('backup.auto', 'backup.hour', 'backup.keep')");
				ResultSet r = s.executeQuery()) {
			while (r.next()) {
				out.put(r.getString(1), r.getString(2));
			}
		}
		return out;
	}

	@Test
	void 목록에_자동_백업_설정과_서버_시간대와_다음_예정이_있다() throws Exception {
		settings(true, 5, 3);
		at("2026-12-16T06:00:00");
		TestHttp http = as("admin");
		HttpResponse<String> r = http.get("/api/admin/backups");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
		JsonNode a = JSON.readTree(r.body()).get("auto");
		assertThat(a.get("enabled").asBoolean()).isTrue();
		assertThat(a.get("hour").asInt()).isEqualTo(5);
		assertThat(a.get("keep").asInt()).isEqualTo(3);
		assertThat(a.get("zone").asString()).isEqualTo("Asia/Seoul");
		assertThat(Instant.parse(a.get("next_at").asString())).isEqualTo(instant("2026-12-17T05:00:00"));
		assertThat(a.get("last_at").isNull()).isTrue();
		assertThat(a.get("failure").isNull()).isTrue();
	}

	@Test
	void 설정은_superuser_가_재인증_뒤_저장하고_바뀌었을_때만_작업_로그_한_줄() throws Exception {
		TestHttp http = as("admin");
		long before = rows("backup.settings");
		HttpResponse<String> r = http.post("/api/admin/backups/auto", "{\"enabled\": true, \"hour\": 3, \"keep\": 5}");
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
		assertThat(stored()).isEqualTo(Map.of("backup.auto", "true", "backup.hour", "3", "backup.keep", "5"));
		assertThat(rows("backup.settings")).isEqualTo(before + 1);
		try (Connection c = f.db();
				PreparedStatement s = c.prepareStatement("SELECT summary FROM operation_logs WHERE action = 'backup.settings' "
						+ "AND target_type = 'backup' AND actor_user_id IS NOT NULL ORDER BY created_at DESC LIMIT 1");
				ResultSet rs = s.executeQuery()) {
			rs.next();
			assertThat(rs.getString(1)).isEqualTo("켜짐 · 매일 3시 · 5개 보관");
		}
		// 같은 값은 기록하지 않는다. 끄는 것도 남긴다(원문 D15 — 끈 사람이 남아야 한다)
		assertThat(http.post("/api/admin/backups/auto", "{\"enabled\": true, \"hour\": 3, \"keep\": 5}").statusCode()).isEqualTo(204);
		assertThat(rows("backup.settings")).isEqualTo(before + 1);
		assertThat(http.post("/api/admin/backups/auto", "{\"enabled\": false, \"hour\": 3, \"keep\": 5}").statusCode()).isEqualTo(204);
		assertThat(stored()).containsEntry("backup.auto", "false");
		assertThat(rows("backup.settings")).isEqualTo(before + 2);
		// 재인증 창이 닫히면 403 이고 그대로다
		f.reauthAt(http, null);
		BackupApiTest.reauthRequired(http.post("/api/admin/backups/auto", "{\"enabled\": true, \"hour\": 4, \"keep\": 6}"));
		assertThat(stored()).containsEntry("backup.hour", "3");
		assertThat(rows("backup.settings")).isEqualTo(before + 2);
	}

	@Test
	void 범위_밖_시각과_보관_개수는_422_이고_저장하지_않는다() throws Exception {
		settings(true, 3, 5);
		TestHttp http = as("admin");
		for (String body : List.of("{\"enabled\": true, \"hour\": -1, \"keep\": 5}", "{\"enabled\": true, \"hour\": 24, \"keep\": 5}",
				"{\"enabled\": true, \"keep\": 5}", "{\"enabled\": true, \"hour\": null, \"keep\": 5}")) {
			HttpResponse<String> r = http.post("/api/admin/backups/auto", body);
			assertThat(r.statusCode()).as(body).isEqualTo(422);
			JsonNode errors = JSON.readTree(r.body()).get("errors");
			assertThat(errors.get("hour").asString()).as(body).isEqualTo("0~23시 중 하나를 고르세요");
		}
		for (String body : List.of("{\"enabled\": true, \"hour\": 3, \"keep\": 0}", "{\"enabled\": true, \"hour\": 3, \"keep\": 31}",
				"{\"enabled\": true, \"hour\": 3}")) {
			HttpResponse<String> r = http.post("/api/admin/backups/auto", body);
			assertThat(r.statusCode()).as(body).isEqualTo(422);
			assertThat(JSON.readTree(r.body()).get("errors").get("keep").asString()).as(body).isEqualTo("1~30개 사이로 정하세요");
		}
		// 경계값은 받는다
		assertThat(http.post("/api/admin/backups/auto", "{\"enabled\": true, \"hour\": 0, \"keep\": 1}").statusCode()).isEqualTo(204);
		assertThat(http.post("/api/admin/backups/auto", "{\"enabled\": true, \"hour\": 23, \"keep\": 30}").statusCode()).isEqualTo(204);
		assertThat(stored()).isEqualTo(Map.of("backup.auto", "true", "backup.hour", "23", "backup.keep", "30"));
	}

	// --- 6-F4: 파일 저장소가 S3 면 자동 묶음은 버킷으로(FR-722) ---

	/** A-210 저장(가짜 버킷, 경로 방식). S3 면 연결 확인을 지난 뒤 저장된다. */
	static void storage(String backend) throws Exception {
		HttpResponse<String> r = as("admin").post("/api/admin/storage", JSON.writeValueAsString(Map.of("backend", backend, "endpoint",
				bucket.endpoint(), "region", "ap-northeast-2", "bucket", "backups-6f4", "access_key", "fake-access-key-6f4", "secret_key",
				"fake-secret-key-6f4-not-real", "path_style", true)));
		assertThat(r.statusCode()).as(r.body()).isEqualTo(204);
	}

	static long puts(int from) {
		return bucket.seen.subList(from, bucket.seen.size()).stream().filter(s -> s.method().equals("PUT")).count();
	}

	/** 버킷으로 간 날은 서버에 남기지 않고 서버의 옛 자동 묶음도 지우지 않는다(원문 Save — 보관 개수는 서버에 남긴 것에만). 버킷의 백업은 앱이 지우지 않는다. */
	@Test
	void S3_면_자동_묶음을_버킷_backups_에_올리고_서버에는_남기지_않는다() throws Exception {
		settings(true, 3, 1);
		Files.createDirectories(dir);
		for (String old : List.of("20261201-030000-000-auto", "20261202-030000-000-auto")) {
			Files.writeString(dir.resolve("ondolith-j-backup-" + old + ".zip"), "old");
		}
		storage("s3");
		Set<String> before = bucket.keys();
		at("2026-12-17T03:00:00");
		tick(auto);
		String key = "backups/ondolith-j-backup-20261217-030000-000-auto.zip";
		assertThat(backups.status()).isEqualTo(new Backups.Status("done", "20261217-030000-000-auto", null, key));
		Set<String> added = new TreeSet<>(bucket.keys());
		added.removeAll(before);
		// 묶음 하나만 간다 — 설정 파일·seal.key 는 따로 올리지 않는다(묶음 안에도 없다 — BackupApiTest)
		assertThat(added).containsExactly(key);
		byte[] zip = bucket.object(key).orElseThrow();
		try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
			assertThat(in.getNextEntry().getName()).isEqualTo("db.dump");
		}
		assertThat(autoIds()).containsExactly("20261202-030000-000-auto", "20261201-030000-000-auto");
		assertThat(auto.view().lastAt()).isEqualTo(instant("2026-12-17T03:00:00"));
		assertThat(auto.view().lastWhere()).isEqualTo("버킷 " + key);
		assertThat(systemRows()).containsEntry("20261217-030000-000-auto", "버킷 " + key + " 에 올렸습니다");
		// 같은 날은 다시 만들지 않는다
		at("2026-12-17T03:30:00");
		tick(auto);
		assertThat(called()).isEqualTo(1);
	}

	/** 버킷이 거부한 날은 서버에 남기고(보관 개수대로 정리) 작업 로그에 실패 — 그날은 다시 하지 않는다. 화면·작업 로그에 서버의 문장은 없다. */
	@Test
	void 버킷이_거부하면_서버에_남기고_실패로_적고_그날은_다시_하지_않는다() throws Exception {
		settings(true, 3, 2);
		Files.createDirectories(dir);
		for (String old : List.of("20261201-030000-000-auto", "20261202-030000-000-auto")) {
			Files.writeString(dir.resolve("ondolith-j-backup-" + old + ".zip"), "old");
		}
		storage("s3");
		bucket.rejectCode = "AccessDenied";
		bucket.rejectOnly = "PUT";
		at("2026-12-17T03:00:00");
		tick(auto);
		String why = "버킷에 올리지 못해 이 서버에 남겼습니다(IOException). 자세한 내용은 서버 로그를 보세요";
		assertThat(backups.status()).isEqualTo(new Backups.Status("failed", "20261217-030000-000-auto", why));
		assertThat(autoIds()).containsExactly("20261217-030000-000-auto", "20261202-030000-000-auto");
		assertThat(auto.view().failure()).isEqualTo(why);
		assertThat(systemRows()).containsEntry("20261217-030000-000-auto", "실패: " + why);
		assertThat(systemRows().toString()).doesNotContain(FakeBucket.MESSAGE);
		at("2026-12-17T03:30:00");
		tick(auto);
		assertThat(called()).isEqualTo(1);
	}

	/** 버킷이 2xx 로 답해도 둔 크기가 묶음과 다르면 올리지 못한 날이다 — 서버에 남기고 실패(6-F3 검토 I-1). */
	@Test
	void 버킷이_짧게_저장하면_자동_묶음을_서버에_남기고_실패다() throws Exception {
		settings(true, 3, 7);
		storage("s3");
		bucket.truncate = true;
		// 다른 시험과 버킷 키가 겹치지 않는 날
		at("2026-12-18T03:00:00");
		tick(auto);
		String why = "버킷에 올리지 못해 이 서버에 남겼습니다(IOException). 자세한 내용은 서버 로그를 보세요";
		assertThat(backups.status()).isEqualTo(new Backups.Status("failed", "20261218-030000-000-auto", why));
		assertThat(autoIds()).containsExactly("20261218-030000-000-auto");
		assertThat(systemRows()).containsEntry("20261218-030000-000-auto", "실패: " + why);
	}

	/**
	 * FR-722: 켜 두었는데 마지막 자동 백업이 48시간을 넘으면 stale(원문 backup.go — 켜져 있고, 마지막이 있고, 48시간 초과). 한 번도 없으면 알리지 않는다(켠 첫날).
	 * 실패한 날은 마지막을 바꾸지 않으므로 실패가 이틀 이어지면 stale 이다.
	 */
	@Test
	void 켜_두었는데_마지막_자동_백업이_48시간을_넘으면_stale_이다() throws Exception {
		settings(true, 3, 7);
		at("2026-12-14T03:00:00");
		assertThat(auto.view().stale()).as("한 번도 없음").isFalse();
		tick(auto);
		Files.createFile(fail);
		at("2026-12-15T03:00:00");
		tick(auto);
		at("2026-12-16T03:00:00");
		tick(auto);
		assertThat(called()).isEqualTo(3);
		assertThat(auto.view().stale()).as("정확히 48시간").isFalse();
		at("2026-12-16T03:00:01");
		assertThat(auto.view().stale()).isTrue();
		assertThat(auto.view().lastAt()).isEqualTo(instant("2026-12-14T03:00:00"));
		settings(false, 3, 7);
		assertThat(auto.view().stale()).as("꺼 두면 알리지 않는다").isFalse();
	}

	@Test
	void 저장_위치가_로컬이면_버킷_칸이_있어도_버킷에_가지_않는다() throws Exception {
		settings(true, 3, 7);
		storage("local");
		int from = bucket.seen.size();
		at("2026-12-17T03:00:00");
		tick(auto);
		assertThat(backups.status()).isEqualTo(new Backups.Status("done", "20261217-030000-000-auto", null));
		assertThat(autoIds()).containsExactly("20261217-030000-000-auto");
		assertThat(bucket.seen).hasSize(from);
		assertThat(systemRows()).containsEntry("20261217-030000-000-auto", "만들었습니다");
		assertThat(auto.view().lastWhere()).isEqualTo("이 서버 ondolith-j-backup-20261217-030000-000-auto.zip");
	}

	/** 한 번의 PutObject 상한(5 GiB)을 넘는 묶음은 보내지 않는다 — 버킷에 닿기 전에 실패다(빈 공간 파일이라 디스크를 쓰지 않는다). */
	@Test
	void 묶음이_5GiB_를_넘으면_버킷에_보내지_않는다() throws Exception {
		storage("s3");
		Path big = Files.createTempFile("ondolith-j-backup-", "-auto.zip");
		try {
			try (RandomAccessFile file = new RandomAccessFile(big.toFile(), "rw")) {
				file.setLength((5L << 30) + 1);
			}
			int from = bucket.seen.size();
			assertThatThrownBy(() -> f.ctx.getBean(FileStorage.class).putBackup(big)).isInstanceOf(IOException.class)
				.hasMessageContaining("5 GiB");
			assertThat(puts(from)).isZero();
		}
		finally {
			Files.delete(big);
		}
	}

	@Test
	void superuser_가_아니면_설정_403() throws Exception {
		settings(true, 3, 5);
		BackupApiTest.refused(as("operator").post("/api/admin/backups/auto", "{\"enabled\": false, \"hour\": 3, \"keep\": 5}"), 403,
				BackupController.SUPERUSER_ONLY);
		assertThat(as("editor").post("/api/admin/backups/auto", "{\"enabled\": false, \"hour\": 3, \"keep\": 5}").statusCode()).isEqualTo(403);
		assertThat(stored()).containsEntry("backup.auto", "true");
	}
}
