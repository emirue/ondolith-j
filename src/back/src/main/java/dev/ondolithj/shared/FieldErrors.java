package dev.ondolithj.shared;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 애너테이션 밖의 검사로 생긴 칸별 오류. ApiErrors 가 422 로 바꾼다. */
public class FieldErrors extends RuntimeException {

	private final Map<String, String> errors;

	public FieldErrors(Map<String, String> errors) {
		super("입력이 올바르지 않습니다", null, false, false);
		// 넣은 차례를 지킨다 — 화면은 첫 오류 칸에 초점을 준다(Map.copyOf 는 차례가 실행마다 다르다)
		this.errors = Collections.unmodifiableMap(new LinkedHashMap<>(errors));
	}

	public Map<String, String> errors() {
		return errors;
	}
}
