package dev.ondolithj.board;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 검색어 → to_tsquery 글자(Phase 2 스펙 7.3, BQ28). 글자·숫자 묶음만 낱말로 보고 그 밖은 모두 구분자다 — tsquery 연산자(& | ! : * ' ( ) \ < - >)가
 * 바인드 값에 남지 않아 구문 오류(500)가 날 수 없다. 낱말마다 접두 :* 를 붙여 & 로 잇는다(「게시판을」이 「게시판」으로 찾힌다 — websearch·plainto 는
 * 접두 질의를 만들지 않는다). 설정 'simple' 은 V14 생성 열 search_vector 와 같은 글자다.
 * <p>
 * ponytail: 검색어만 NFC 로 모은다 — 저장된 글은 정규화하지 않으므로 분해형으로 저장된 글은 조합형 검색어로 찾히지 않는다. 잦으면 저장 때 정규화한다.
 */
final class SearchTerms {

	/** 건수 상한(스펙 7.3): 맞는 글이 이보다 많으면 total 은 이 값이고 capped 가 참이다. */
	static final int CAP = 10_000;

	static final int MAX_WORDS = 10;

	/** 낱말당 코드 포인트 수. */
	static final int MAX_WORD = 50;

	/** 검색 술어. 생성 열을 그대로 써야 GIN(posts_search_idx)을 쓸 수 있다 — to_tsvector 를 다시 계산하지 않는다. 바인드는 tsquery 하나. */
	static final String MATCH = "p.search_vector @@ to_tsquery('simple', ?)";

	private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");

	private SearchTerms() {
	}

	/** 낱말이 없으면(null·빈 값·공백·연산자만) 비어 있다. */
	static Optional<String> tsquery(String raw) {
		if (raw == null) {
			return Optional.empty();
		}
		Matcher m = WORD.matcher(Normalizer.normalize(raw, Normalizer.Form.NFC));
		List<String> words = new ArrayList<>();
		while (words.size() < MAX_WORDS && m.find()) {
			String w = m.group();
			// substring(0, 50) 은 보조 평면 글자의 서로게이트를 가를 수 있다 — 코드 포인트로 자른다
			words.add(w.substring(0, w.offsetByCodePoints(0, Math.min(MAX_WORD, w.codePointCount(0, w.length())))) + ":*");
		}
		return words.isEmpty() ? Optional.empty() : Optional.of(String.join(" & ", words));
	}
}
