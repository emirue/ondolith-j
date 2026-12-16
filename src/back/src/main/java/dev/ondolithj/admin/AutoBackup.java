package dev.ondolithj.admin;

import dev.ondolithj.shared.FileStorage;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 자동 백업(6-E, FR-715). 1분마다 A-604 설정을 읽고, 켜져 있고 서버 시계(clock — JVM 기본 시간대)의 「시」가 정한 시이고 오늘 아직 해 보지 않았으면
 * Backups 에 자동 묶음을 맡긴다(DepositExpiry 꼴 — 데몬 스레드 하나, NFR-103 같은 JVM 스케줄러). 원문 backup.Scheduler.Tick 과 같은 규칙이다:
 * 그 시에 서버가 꺼져 있었으면 그날은 따라잡지 않고, 수동 백업이 도는 중이면 양보해 다음 분에 다시 본다.
 * 「오늘 해 봄」은 이 프로세스가 맡긴 날(메모리)과 설정 표의 마지막 성공·실패 시각을 서버 시계의 날짜로 본 것이다 — 재시작해도 같은 날 다시 만들지 않고,
 * 실패한 날도 다시 하지 않으며, 표 기록이 빠져도 같은 프로세스는 다시 만들지 않는다(원문 A-604).
 * 둘 다 시작 시각이다 — 자정을 넘겨 끝난 백업이 다음 날을 막지 않게(원문 Save 주석). 만드는 중에 앱이 죽으면 아무것도 적히지 않아 그 시 안에 다시 뜨면 다시 한다.
 * 결과는 작업 로그(시스템 주체)와 설정 표에 남는다. 보관(오래된 자동 묶음 지우기)은 Backups 가 새 묶음을 다 만든 뒤에 한다.
 */
@Component
class AutoBackup implements DisposableBean {

	private static final Logger log = LoggerFactory.getLogger(AutoBackup.class);

	static final String ENABLED = "backup.auto";

	static final String HOUR = "backup.hour";

	static final String KEEP = "backup.keep";

	/** 스케줄러만 쓰는 상태 키 — 설정 저장이 덮지 않는다. 마지막 성공의 시작 시각, 마지막 실패의 시작 시각과 원인 요약(화면에 보이는 그대로 — 경로·stderr 없음). */
	static final String LAST = "backup.auto_last_at";

	static final String FAILED = "backup.auto_failed_at";

	static final String FAILURE = "backup.auto_failure";

	/** 마지막 성공 묶음이 간 곳(FR-722, 원문 backup.last_where 와 같은 꼴): local:<파일 이름> 또는 s3:<버킷 키>. */
	static final String WHERE = "backup.last_where";

	private static final List<String> KEYS = List.of(ENABLED, HOUR, KEEP, LAST, FAILED, FAILURE, WHERE);

	/** 고른 적이 없을 때(원문 A-604: 사용이 가장 적은 자정, 7개). 끔이 기본이다. */
	static final int DEFAULT_HOUR = 0;

	static final int DEFAULT_KEEP = 7;

	/** 「오늘」과 「시」의 서버 시계. 시험이 고정한다. */
	volatile Clock clock = Clock.systemDefaultZone();

	/** 이 프로세스가 맡긴 마지막 날(서버 시계의 날짜). 설정 표 기록이 빠져도 그 시 안에서 다시 만들지 않게(원문도 메모리 날짜, 6-E 독립 검토 m-1). */
	volatile LocalDate tried;

	/**
	 * zone 은 서버 시계의 시간대(시각 칸의 기준). lastWhere 는 마지막 성공 묶음이 간 곳(「이 서버 <파일>」·「버킷 <키>」). 실패 둘은 마지막 시도가 실패였을 때만 있다.
	 * stale 은 켜 두었는데 마지막 성공이 48시간보다 오래됐을 때다(FR-722).
	 */
	record AutoView(boolean enabled, int hour, int keep, String zone, Instant lastAt, String lastWhere, Instant nextAt, Instant failedAt,
			String failure, boolean stale) {
	}

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final Backups backups;

	private final OperationLog operationLog;

	private final FileStorage files;

	private final ScheduledExecutorService timer = Executors
		.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("auto-backup").factory());

	AutoBackup(JdbcClient jdbc, TransactionTemplate tx, Backups backups, OperationLog operationLog, FileStorage files) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.backups = backups;
		this.operationLog = operationLog;
		this.files = files;
		timer.scheduleWithFixedDelay(this::tick, 1, 1, TimeUnit.MINUTES);
	}

	void tick() {
		try {
			Map<String, String> s = read();
			ZonedDateTime now = ZonedDateTime.now(clock);
			if (!enabled(s) || now.getHour() != hour(s) || triedOn(s, now.toLocalDate())) {
				return;
			}
			Instant at = now.toInstant();
			// 비면 수동 백업이 도는 중이다 — 아무것도 적지 않고 다음 분에 다시 본다
			if (backups.startAuto(now.toLocalDateTime(), keep(s), files::putBackup, r -> finished(r, at)).isPresent()) {
				tried = now.toLocalDate();
			}
		}
		catch (RuntimeException e) {
			// 던지면 타이머가 멈추므로 삼킨다
			log.warn("자동 백업 확인 실패: {}", e.getClass().getSimpleName());
		}
	}

	/** 실행기 스레드에서 상태가 running 을 벗어나기 전에 불린다 — 다음 tick 은 이 기록을 본다. */
	private void finished(Backups.Status r, Instant at) {
		boolean ok = r.state().equals("done");
		Map<String, String> values = new LinkedHashMap<>();
		if (ok) {
			values.put(LAST, at.toString());
			values.put(WHERE, r.sent() == null ? "local:ondolith-j-backup-" + r.id() + ".zip" : "s3:" + r.sent());
		}
		else {
			values.put(FAILED, at.toString());
			values.put(FAILURE, r.error());
		}
		values.forEach((k, v) -> jdbc.sql(SettingsController.UPSERT).params(k, v).query(String.class).optional());
		// 사람이 아니라 서버가 한 일이다(원문 주체 system — 여기서는 1-E 시스템 주체 행). 요약은 화면과 같은 원인 요약뿐이다(6-D m-6)
		operationLog.recordSystem(Action.BACKUP_AUTO, r.id(), !ok ? "실패: " + r.error() : r.sent() == null ? "만들었습니다" : "버킷 " + r.sent() + " 에 올렸습니다");
	}

	AutoView view() {
		Map<String, String> s = read();
		ZonedDateTime now = ZonedDateTime.now(clock);
		Instant next = null;
		if (enabled(s)) {
			LocalDate day = now.toLocalDate();
			if (triedOn(s, day) || now.getHour() > hour(s)) {
				day = day.plusDays(1);
			}
			next = day.atTime(hour(s), 0).atZone(clock.getZone()).toInstant();
		}
		Instant last = instant(s.get(LAST));
		Instant failed = instant(s.get(FAILED));
		boolean failedLast = failed != null && (last == null || failed.isAfter(last));
		String where = s.getOrDefault(WHERE, "");
		where = where.startsWith("s3:") ? "버킷 " + where.substring(3) : where.startsWith("local:") ? "이 서버 " + where.substring(6) : null;
		// 백업은 조용히 실패하는 것이 가장 위험하다 — 켜 두었는데 이틀 넘게 만든 적이 없으면 알린다(원문 backup.go). 한 번도 없으면 알리지 않는다(켠 첫날)
		boolean stale = enabled(s) && last != null && Duration.between(last, clock.instant()).compareTo(Duration.ofHours(48)) > 0;
		return new AutoView(enabled(s), hour(s), keep(s), clock.getZone().getId(), last, last == null ? null : where, next,
				failedLast ? failed : null, failedLast ? s.get(FAILURE) : null, stale);
	}

	/** 켜기·시·보관 개수를 한 트랜잭션에 쓴다. 값이 하나라도 바뀌었으면 참(SettingsController.UPSERT — 같은 값은 행을 돌려주지 않는다). */
	boolean save(boolean enabled, int hour, int keep) {
		Map<String, String> values = Map.of(ENABLED, String.valueOf(enabled), HOUR, String.valueOf(hour), KEEP, String.valueOf(keep));
		return Boolean.TRUE.equals(tx.execute(st -> {
			boolean changed = false;
			for (Map.Entry<String, String> e : values.entrySet()) {
				changed |= jdbc.sql(SettingsController.UPSERT).params(e.getKey(), e.getValue()).query(String.class).optional().isPresent();
			}
			return changed;
		}));
	}

	private Map<String, String> read() {
		Map<String, String> s = new HashMap<>();
		jdbc.sql("SELECT key, value FROM settings WHERE key IN (:keys)").param("keys", KEYS).query(rs -> {
			s.put(rs.getString(1), rs.getString(2));
		});
		return s;
	}

	/** 오늘(서버 시계의 날짜) 이 프로세스가 맡겼거나, 성공했거나 실패했는가. */
	private boolean triedOn(Map<String, String> s, LocalDate day) {
		return day.equals(tried) || day.equals(date(s.get(LAST))) || day.equals(date(s.get(FAILED)));
	}

	private LocalDate date(String value) {
		Instant at = instant(value);
		return at == null ? null : at.atZone(clock.getZone()).toLocalDate();
	}

	/** SQL 로 들어온 깨진 값은 없는 것으로 본다 — 백업 화면 전체가 500 이 되지 않게(6-E 독립 검토 m-2). */
	private static Instant instant(String value) {
		try {
			return value == null ? null : Instant.parse(value);
		}
		catch (DateTimeParseException e) {
			return null;
		}
	}

	private static boolean enabled(Map<String, String> s) {
		return "true".equals(s.get(ENABLED));
	}

	private static int hour(Map<String, String> s) {
		return number(s.get(HOUR), DEFAULT_HOUR, 0, 23);
	}

	private static int keep(Map<String, String> s) {
		return number(s.get(KEEP), DEFAULT_KEEP, 1, 30);
	}

	/** 저장은 범위를 검사한다(BackupController). SQL 로 들어온 깨진 값은 고른 적이 없는 것과 같게 본다. */
	private static int number(String value, int fallback, int min, int max) {
		try {
			int n = Integer.parseInt(value);
			return n < min || n > max ? fallback : n;
		}
		catch (NumberFormatException e) {
			return fallback;
		}
	}

	/** 자기 타이머만 멈춘다. 만드는 중의 묶음은 Backups.destroy 가 끝낸다. */
	@Override
	public void destroy() throws InterruptedException {
		timer.shutdown();
		timer.awaitTermination(5, TimeUnit.SECONDS);
	}
}
