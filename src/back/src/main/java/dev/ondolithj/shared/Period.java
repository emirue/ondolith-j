package dev.ondolithj.shared;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 기간 조회(FR-712, 3-F 스펙 PF-18). 「시작일 ~ 종료일」(둘 다 그날 포함)을 받은 시간대의 반열린 구간 [start, end) 로 바꾼다. 빈 쪽은 null 이고 열림이다.
 * 기본 기간·상한은 없다(원문 19 0.6 — A-504·A-601·A-603). A-508 은 기본 1주·상한 31일이라 이것을 쓰지 않는다.
 * SQL 술어 글자: {@code (?::timestamptz IS NULL OR 칸 >= ?) AND (?::timestamptz IS NULL OR 칸 < ?)} — 인자는 start, start, end, end.
 */
public record Period(LocalDate from, LocalDate to, OffsetDateTime start, OffsetDateTime end) {

	/** 네 자리 연도만 — LocalDate.parse 는 +999999999 같은 연도도 받아 DB 시각 범위를 넘긴다. */
	private static final Pattern DATE = Pattern.compile("^[0-9]{4}-[0-9]{2}-[0-9]{2}$");

	/** 오류는 errors.from·errors.to 에 넣는다(부르는 쪽이 다른 칸 오류와 함께 422). */
	public static Period read(String from, String to, ZoneId zone, Map<String, String> errors) {
		LocalDate f = date(from, "from", errors);
		LocalDate t = date(to, "to", errors);
		if (f != null && t != null && f.isAfter(t)) {
			errors.put("from", "시작일이 종료일보다 늦습니다");
		}
		return new Period(f, t, f == null ? null : f.atStartOfDay(zone).toOffsetDateTime(),
				t == null ? null : t.plusDays(1).atStartOfDay(zone).toOffsetDateTime());
	}

	private static LocalDate date(String value, String field, Map<String, String> errors) {
		if (value == null) {
			return null;
		}
		try {
			if (DATE.matcher(value).matches()) {
				return LocalDate.parse(value);
			}
		}
		catch (DateTimeParseException e) {
			// 2026-13-01 같은 없는 날 — 아래와 같은 칸 오류
		}
		errors.put(field, "날짜 꼴이 아닙니다");
		return null;
	}
}
