package dev.ondolithj.board;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 검색어 → to_tsquery 글자(Phase 2 스펙 7.3, BQ28). 공백·제어 문자·따옴표·역슬래시로 나눈 덩어리를 낱말로 보고, 낱말마다 따옴표 구절 '…':* 로 감싸
 * & 로 잇는다. 구절 안은 V14 생성 열 search_vector 를 만든 PG 파서('simple')가 가른다 — 2026-12-10 은 '2026':* <-> '-12':* <-> '-10':*,
 * node.js·메일·판 번호는 한 낱말이 되어 글에 있는 그대로 찾힌다. 구절 안에서 뜻이 있는 글자는 ' 와 \ 뿐이라 둘을 구분자로 빼면 연산자(& | ! : * ( ) < - >)는
 * 글자일 뿐이고, NUL(바인드 오류)·홀로 선 서로게이트도 구분자다. 접두 :* 는 구절의 낱말마다 걸린다(「게시판을」이 「게시판」으로 찾힌다).
 * 글자·숫자가 없는 덩어리는 버린다.
 * <p>
 * ponytail: 검색어만 NFC 로 모은다 — 저장된 글은 정규화하지 않으므로 분해형으로 저장된 글은 조합형 검색어로 찾히지 않는다. 잦으면 저장 때 정규화한다.
 */
public final class SearchTerms {

	/** 건수 상한(스펙 7.3): 맞는 글이 이보다 많으면 total 은 이 값이고 capped 가 참이다. */
	static final int CAP = 10_000;

	static final int MAX_WORDS = 10;

	/** 낱말당 코드 포인트 수. */
	static final int MAX_WORD = 50;

	/** 검색 술어. 생성 열을 그대로 써야 GIN(posts_search_idx)을 쓸 수 있다 — to_tsvector 를 다시 계산하지 않는다. 바인드는 tsquery 하나. */
	static final String MATCH = "p.search_vector @@ to_tsquery('simple', ?)";

	private static final Pattern WORD = Pattern.compile("[^\\p{Z}\\p{Cc}\\p{Cs}'\\\\]+");

	private static final Pattern LETTER = Pattern.compile("[\\p{L}\\p{N}]");

	private SearchTerms() {
	}

	/** 낱말이 없으면(null·빈 값·공백·연산자만) 비어 있다. */
	public static Optional<String> tsquery(String raw) {
		if (raw == null) {
			return Optional.empty();
		}
		Matcher m = WORD.matcher(Normalizer.normalize(raw, Normalizer.Form.NFC));
		List<String> words = new ArrayList<>();
		while (words.size() < MAX_WORDS && m.find()) {
			String w = m.group();
			// substring(0, 50) 은 보조 평면 글자의 서로게이트를 가를 수 있다 — 코드 포인트로 자른다
			w = w.substring(0, w.offsetByCodePoints(0, Math.min(MAX_WORD, w.codePointCount(0, w.length()))));
			if (LETTER.matcher(w).find()) {
				words.add("'" + w + "':*");
			}
		}
		return words.isEmpty() ? Optional.empty() : Optional.of(String.join(" & ", words));
	}
}
