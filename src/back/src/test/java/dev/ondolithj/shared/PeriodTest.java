package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 기간 읽기(3-F 스펙 PF-18, P3F-13) — 앱 없이. 둘 다 그날을 포함하는 반열린 구간이고 하루 경계는 받은 zone 이다. */
class PeriodTest {

	static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

	@Test
	void P3F_13_서울의_하루는_그날_0시부터_다음_날_0시_전까지() {
		Map<String, String> errors = new HashMap<>();
		Period p = Period.read("2026-12-13", "2026-12-13", SEOUL, errors);
		assertThat(errors).isEmpty();
		assertThat(p.from()).isEqualTo(LocalDate.of(2026, 12, 13));
		assertThat(p.to()).isEqualTo(LocalDate.of(2026, 12, 13));
		assertThat(p.start()).isEqualTo(OffsetDateTime.parse("2026-12-13T00:00+09:00"));
		assertThat(p.end()).isEqualTo(OffsetDateTime.parse("2026-12-14T00:00+09:00"));
	}

	@Test
	void P3F_13_같은_날짜를_UTC_로_읽으면_9시간_다른_구간() {
		Period seoul = Period.read("2026-12-13", "2026-12-14", SEOUL, new HashMap<>());
		Period utc = Period.read("2026-12-13", "2026-12-14", ZoneOffset.UTC, new HashMap<>());
		assertThat(utc.start()).isEqualTo(OffsetDateTime.parse("2026-12-13T00:00Z"));
		assertThat(utc.end()).isEqualTo(OffsetDateTime.parse("2026-12-15T00:00Z"));
		assertThat(Duration.between(seoul.start(), utc.start())).isEqualTo(Duration.ofHours(9));
		assertThat(Duration.between(seoul.end(), utc.end())).isEqualTo(Duration.ofHours(9));
	}

	@Test
	void P3F_13_한쪽만_오면_다른_쪽은_열림_둘_다_없으면_둘_다_열림() {
		Map<String, String> errors = new HashMap<>();
		Period fromOnly = Period.read("2026-12-13", null, SEOUL, errors);
		assertThat(fromOnly.start()).isEqualTo(OffsetDateTime.parse("2026-12-13T00:00+09:00"));
		assertThat(fromOnly.to()).isNull();
		assertThat(fromOnly.end()).isNull();
		Period toOnly = Period.read(null, "2026-12-13", SEOUL, errors);
		assertThat(toOnly.from()).isNull();
		assertThat(toOnly.start()).isNull();
		assertThat(toOnly.end()).isEqualTo(OffsetDateTime.parse("2026-12-14T00:00+09:00"));
		assertThat(Period.read(null, null, SEOUL, errors)).isEqualTo(new Period(null, null, null, null));
		assertThat(errors).isEmpty();
	}

	@Test
	void P3F_13_날짜_꼴이_아니면_그_칸_오류() {
		for (String bad : new String[] { "2026-13-01", "20261213", "", "2026-02-30", "+10000-01-01", "2026-12-13T00:00", " 2026-12-13" }) {
			Map<String, String> errors = new HashMap<>();
			Period.read(bad, "2026-12-13", SEOUL, errors);
			assertThat(errors).as(bad).containsExactly(Map.entry("from", "날짜 꼴이 아닙니다"));
			errors.clear();
			Period.read("2026-12-13", bad, SEOUL, errors);
			assertThat(errors).as(bad).containsExactly(Map.entry("to", "날짜 꼴이 아닙니다"));
		}
	}

	@Test
	void P3F_13_시작이_종료보다_늦으면_from_오류_같은_날은_된다() {
		Map<String, String> errors = new HashMap<>();
		Period.read("2026-12-14", "2026-12-13", SEOUL, errors);
		assertThat(errors).containsExactly(Map.entry("from", "시작일이 종료일보다 늦습니다"));
		errors.clear();
		Period.read("2026-12-13", "2026-12-13", SEOUL, errors);
		assertThat(errors).isEmpty();
	}
}
