package dev.ondolithj.commerce.orderview;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

/**
 * 택배사 허용 목록(3-F 스펙 PF-12·2.3). 조회 주소는 서버 상수에 URL 인코딩한 송장번호를 넣어 만든다 — 관리자가 손님에게 임의 주소를 보이는 길이 없다.
 * 주소 틀은 기억에서 옮긴 것이고 이 저장소에서 열어 보지 않았다(미확인 — 운영 전 사람이 실제 송장으로 연다). 틀리면 이 enum 한 줄을 고친다.
 * DB 는 코드의 꼴만 본다(V26) — 목록에서 빠진 코드가 DB 에 있으면 이름은 코드 글자, 링크는 없다.
 */
public enum Carrier {
	CJ("cj", "CJ대한통운", "https://trace.cjlogistics.com/next/tracking.html?wblNo={n}"),
	EPOST("epost", "우체국택배", "https://service.epost.go.kr/trace.RetrieveDomRigiTraceList.comm?sid1={n}"),
	HANJIN("hanjin", "한진택배", "https://www.hanjin.com/kor/CMS/DeliveryMgr/WaybillResult.do?mCode=MN038&schLang=KR&wblnumText2={n}"),
	LOTTE("lotte", "롯데택배", "https://www.lotteglogis.com/home/reservation/tracking/linkView?InvNo={n}"),
	LOGEN("logen", "로젠택배", "https://www.ilogen.com/web/personal/trace/{n}"),
	/** 목록에 없는 택배·퀵·직접 전달. 링크를 그리지 않는다. */
	ETC("etc", "기타", null);

	private final String code;

	private final String label;

	private final String template;

	Carrier(String code, String label, String template) {
		this.code = code;
		this.label = label;
		this.template = template;
	}

	public String code() {
		return code;
	}

	public String label() {
		return label;
	}

	public static Optional<Carrier> of(String code) {
		return Arrays.stream(values()).filter(c -> c.code.equals(code)).findFirst();
	}

	/** 목록에 없는 코드는 코드 글자 그대로. */
	public static String label(String code) {
		return of(code).map(Carrier::label).orElse(code);
	}

	/** 조회 주소. 목록에 없거나 기타면 null. */
	public static String url(String code, String trackingNo) {
		return of(code).filter(c -> c.template != null)
			.map(c -> c.template.replace("{n}", URLEncoder.encode(trackingNo, StandardCharsets.UTF_8)))
			.orElse(null);
	}
}
