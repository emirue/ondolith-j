package dev.ondolithj.site;

/**
 * 인증번호 문자를 보내는 함수(사이트 확장 스펙 2.3 — 약속, 원문 Extension.SMS). 주면 A-215 의 SENS 설정 대신 쓴다(다른 업체, 개발용 로그 발송). A-215 의
 * 시험 발송도 이것으로 보낸다. 코어의 발송 스레드 하나에서 차례로 불리므로 오래 막히면 뒤의 인증번호가 밀린다 — 시한은 이 함수가 건다. 던지면 작업 로그
 * sms.failed 에 남는다(번호는 가리고, 오류 문구의 인증번호·번호 원문은 지운다).
 * 오류 문구에 번호를 다른 꼴(하이픈·+82·띄어 쓴 번호 등)로 넣지 않는다 — 코어는 받은 꼴({@code to}) 그대로만 찾아 지우므로 다른 꼴은 로그에 남는다.
 */
@FunctionalInterface
public interface SmsSender {

	void send(String to, String text) throws Exception;
}
