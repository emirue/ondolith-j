package dev.ondolithj.board;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.tika.Tika;

/**
 * 첨부 형식 대조표와 내용 판별(2-E2 스펙 6.4, BQ23). 확장자 아홉마다 받는 Tika 판별 값·선언 MIME 집합·저장 MIME 이다.
 * 판별은 이름 힌트 없이 내용만 본다 — 이름을 주면 Tika 가 모르는 바이너리에 이름의 형식을 돌려준다.
 */
final class AttachmentTypes {

	record Type(Set<String> detected, Set<String> declared, String stored) {

		/** 내용 판별 값이 이 확장자의 판별 집합 안인가. */
		boolean accepts(String detected) {
			return this.detected.contains(detected);
		}
	}

	// 텍스트 둘만 octet-stream 도 받는다(BQ23 Ruling 1, 사용자 확인 전): Tika 3.3.1 은 CP949 텍스트를 크기에 따라
	// octet-stream 으로 낸다. octet-stream 은 「아는 시그니처가 없음」이라 exe·html·svg·pdf·zip·이미지는 여전히 거절된다.
	// ponytail: Tika 도 모르는 바이너리는 .txt·.csv 로 들어온다 — 내려받기가 attachment·nosniff 라 받아들임
	private static final Set<String> TEXT = Set.of("text/plain", "application/octet-stream");

	static final Map<String, Type> TYPES = Map.of(
			"jpg", new Type(Set.of("image/jpeg"), Set.of("image/jpeg"), "image/jpeg"),
			"jpeg", new Type(Set.of("image/jpeg"), Set.of("image/jpeg"), "image/jpeg"),
			"png", new Type(Set.of("image/png"), Set.of("image/png"), "image/png"),
			"gif", new Type(Set.of("image/gif"), Set.of("image/gif"), "image/gif"),
			"webp", new Type(Set.of("image/webp"), Set.of("image/webp"), "image/webp"),
			"pdf", new Type(Set.of("application/pdf"), Set.of("application/pdf"), "application/pdf"),
			"zip", new Type(Set.of("application/zip"), Set.of("application/zip", "application/x-zip-compressed"),
					"application/zip"),
			"txt", new Type(TEXT, Set.of("text/plain"), "text/plain"),
			// application/vnd.ms-excel 은 현재 Chromium·Firefox 소스에 나오는 경로가 없다 — 옛 판을 위해 남긴다(BQ23 Ruling 2)
			"csv", new Type(TEXT, Set.of("text/csv", "application/vnd.ms-excel"), "text/csv"));

	/** 판별에 쓰는 앞부분 바이트 수(파일이 작으면 전부). */
	static final int PREFIX = 65_536;

	// 빈 상태 없이 판별기만 쥔다 — detect 는 부를 때마다 새 스트림을 감싼다(결정 문서 BQ23 절)
	private static final Tika TIKA = new Tika();

	private AttachmentTypes() {
	}

	/** 확장자가 표에 있고 선언(소문자)이 그 집합 안일 때만. */
	static Optional<Type> of(String name, String declared) {
		int dot = name.lastIndexOf('.');
		if (dot < 0 || declared == null) {
			return Optional.empty();
		}
		var type = TYPES.get(name.substring(dot + 1).toLowerCase(Locale.ROOT));
		return type != null && type.declared().contains(declared.toLowerCase(Locale.ROOT))
				? Optional.of(type)
				: Optional.empty();
	}

	static String detect(byte[] prefix) {
		return TIKA.detect(prefix);
	}
}
