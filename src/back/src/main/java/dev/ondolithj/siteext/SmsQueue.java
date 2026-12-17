package dev.ondolithj.siteext;

import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.shared.OperationLog;
import dev.ondolithj.shared.OperationLog.Action;
import dev.ondolithj.shared.Seal;
import dev.ondolithj.site.Phones;
import dev.ondolithj.site.SiteExtension;
import dev.ondolithj.site.SmsSender;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 인증번호 문자(사이트 확장 스펙 3.3). 응답 밖의 전용 실행기(스레드 1, 대기 50, 넘치면 버리고 로그)에서 Lookup → 인증번호 → 발송을 한다 — 응답 전에 하는 일이
 * 번호와 관계없이 같아야 걸리는 시간으로 등록된 번호를 가려낼 수 없다. Lookup·발송·사이트 코드의 예외는 응답에 드러나지 않고 로그와 작업 로그 sms.failed 에만
 * 남는다(번호는 가리고, 오류 문구의 인증번호·번호 원문은 지운다). 인증번호는 어떤 로그에도 남기지 않는다.
 * ponytail: 대기열은 메모리다 — 재시작·재조립 때 대기 중인 요청은 사라진다(앱은 다시 요청한다). 사이트 발송 함수가 막히면 뒤 요청이 밀린다(시한은 그 함수의 몫).
 */
@Component
class SmsQueue {

	private static final Logger log = LoggerFactory.getLogger(SmsQueue.class);

	/** SENS 의 SMS 본문 상한(공식 문서 sens-sms-send content 행 「SMS: 0-90」 바이트, EUC-KR). */
	static final int SMS_BYTES = 90;

	static final int CAPACITY = 50;

	private final SiteExtension ext;

	private final AppLoginCodes codes;

	private final JdbcClient jdbc;

	private final Seal seal;

	private final SensSms sens;

	private final OperationLog operationLog;

	/**
	 * 번호별 하루 문자 수(원문 §8 의 하루 10통). Lookup 이 대상을 돌려준 번호만 센다 — 응답 앞의 하루 상한기는 미등록 번호로 공짜로 채울 수 있어 가득 차면 열리고,
	 * 여기는 문자를 실제로 보낼 번호만 들어오므로 가득 차면 닫는다(그 날 새 등록 번호의 문자는 버린다).
	 */
	volatile RateLimiter daily;

	private final ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(CAPACITY), r -> {
		Thread t = new Thread(r, "sms-queue");
		t.setDaemon(true);
		return t;
	});

	SmsQueue(ObjectProvider<SiteExtension> site, AppLoginCodes codes, JdbcClient jdbc, Seal seal, SensSms sens, OperationLog operationLog) {
		this.ext = site.getIfAvailable();
		this.codes = codes;
		this.jdbc = jdbc;
		this.seal = seal;
		this.sens = sens;
		this.operationLog = operationLog;
		clock(Clock.systemUTC());
	}

	/** 시험이 시계를 바꿔 끼운다. */
	void clock(Clock clock) {
		daily = new RateLimiter(clock, Duration.ofDays(1), 10_000);
	}

	/** 응답과 떨어져 돈다. 대기열이 차면 버리고 로그만 남긴다 — 응답은 같은 202 다. phone 은 정규화한 꼴이고 SiteExtension.phone 이 있다. */
	void submit(String phone) {
		try {
			pool.execute(() -> sendCode(phone));
		}
		catch (RejectedExecutionException e) {
			log.warn("문자 대기열({}건)이 차서 인증번호 요청 하나를 버렸습니다: 받는 번호 {}", CAPACITY, Phones.mask(phone));
		}
	}

	private void sendCode(String phone) {
		String code = null;
		try {
			if (ext.phone().subject(phone).isEmpty()) {
				return;
			}
			if (!daily.hit(phone, AppLoginController.CODES_PER_PHONE_DAY).allowed()) {
				log.warn("번호별 하루 {}통을 넘어 인증번호 문자를 보내지 않았습니다: 받는 번호 {}", AppLoginController.CODES_PER_PHONE_DAY, Phones.mask(phone));
				return;
			}
			code = codes.issue(phone);
			send(phone, loginText(jdbc.sql("SELECT value FROM settings WHERE key = 'site.name'").query(String.class).optional().orElse(""), code));
		}
		catch (SensSms.NotConfigured e) {
			// 원문 smsFailureEntry: 설정이 빈 것은 작업 로그에 남기지 않는다 — 기동 경고와 A-215 가 말한다
			log.warn("인증번호 문자를 보내지 못했습니다: 받는 번호 {} — {}", Phones.mask(phone), e.getMessage());
		}
		catch (Exception e) {
			String reason = scrub(e, phone, code);
			log.error("인증번호 문자를 보내지 못했습니다: 받는 번호 {} — {}", Phones.mask(phone), reason);
			operationLog.recordSystem(Action.SMS_FAILED, Phones.mask(phone), "인증번호 문자를 보내지 못했습니다 — " + cut(reason, 300));
		}
	}

	/** 인증번호와 A-215 시험 발송의 한 길: 사이트 발송 함수가 있으면 그것, 아니면 저장된 SENS 설정(보낼 때 읽는다 — 저장하면 다음 문자부터 쓴다). */
	void send(String to, String text) throws Exception {
		SmsSender custom = ext == null ? null : ext.sms();
		if (custom != null) {
			custom.send(to, text);
		}
		else {
			sens.send(SensSms.config(SensSms.read(jdbc), seal), to, text);
		}
	}

	/** 문자 로그인이 켜졌는데 보낼 길이 없다 — 인증번호 요청은 늘 202 라 기동 경고와 A-215 가 아니면 모른다(원문 §8). */
	static boolean noSender(SiteExtension ext, Map<String, String> settings) {
		return ext != null && ext.phone() != null && ext.sms() == null && !SensSms.configured(settings);
	}

	boolean noSender() {
		return noSender(ext, SensSms.read(jdbc));
	}

	@EventListener(ApplicationReadyEvent.class)
	void warnWithoutSender() {
		if (noSender()) {
			log.warn("문자 로그인이 켜졌는데 보낼 길이 없습니다 — 인증번호 요청은 202 인데 문자가 나가지 않습니다. 관리자 「문자(SMS)」(A-215)에서 SENS 를 설정하세요");
		}
	}

	@PreDestroy
	void stop() {
		pool.shutdownNow();
	}

	/** 업체 SDK 가 요청을 오류 문구에 담는 일이 있고, 이 문구는 작업 로그(지워지지 않는다)와 서버 로그로 간다(원문 scrubbed). */
	static String scrub(Exception e, String phone, String code) {
		String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
		if (code != null) {
			m = m.replace(code, "******");
		}
		return m.replace(phone, Phones.mask(phone));
	}

	static String cut(String s, int max) {
		return s.codePointCount(0, s.length()) <= max ? s : s.substring(0, s.offsetByCodePoints(0, max)) + "…";
	}

	/** 「[사이트 이름] 인증번호 123456 (5분)」. 90바이트를 넘으면 사이트 이름만 코드포인트 단위로 줄인다(원문 LoginText). */
	static String loginText(String site, String code) {
		String tail = "인증번호 " + code + " (5분)";
		String name = site == null ? "" : site.strip();
		int room = SMS_BYTES - euckrLength(tail) - "[] ".length();
		while (!name.isEmpty() && euckrLength(name) > room) {
			name = name.substring(0, name.offsetByCodePoints(name.length(), -1));
		}
		return name.isEmpty() ? tail : "[" + name + "] " + tail;
	}

	/** EUC-KR 문자처럼 센다: ASCII 1바이트, 그 밖 2바이트(원문 EUCKRLen — 문자셋을 쓰지 않는다). */
	static int euckrLength(String s) {
		return s.codePoints().map(c -> c < 0x80 ? 1 : 2).sum();
	}
}
