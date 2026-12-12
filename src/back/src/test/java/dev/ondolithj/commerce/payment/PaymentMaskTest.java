package dev.ondolithj.commerce.payment;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 결제 원문 가림(3-D 스펙 PD-20, P3D-3, 14절 M-4). 앱 없이 돈다. 값은 모두 누가 봐도 가짜다. */
class PaymentMaskTest {

	static final JsonMapper json = JsonMapper.builder().build();

	static JsonNode masked(String raw) {
		return json.readTree(PaymentController.mask(json, raw));
	}

	@Test
	void P3D_3_카드_키_아홉은_대소문자와_중첩과_배열_안에서도_가린다() {
		JsonNode n = masked("""
				{"cardNumber":"4330000000000000","NUMBER":"4330****0000000*","Pan":4330000000000000,"cvc":"123","CVV":"456",
				 "expiryDate":"12/30","expYear":"30","expMonth":"12","secret":"fake-secret-0001",
				 "card":{"inner":{"number":"4330000000000000","cvc":{"a":"1"}}},
				 "list":[{"cardnumber":"4330000000000000"},{"deep":[{"Secret":"fake-secret-0002","pan":["4330000000000000"]}]}],
				 "status":"DONE"}
				""");
		for (String p : new String[] { "/cardNumber", "/NUMBER", "/Pan", "/cvc", "/CVV", "/expiryDate", "/expYear", "/expMonth",
				"/secret", "/card/inner/number", "/card/inner/cvc", "/list/0/cardnumber", "/list/1/deep/0/Secret",
				"/list/1/deep/0/pan" }) {
			assertThat(n.at(p).isString()).as(p).isTrue();
			assertThat(n.at(p).stringValue()).as(p).isEqualTo(PaymentController.MASKED);
		}
		assertThat(n.at("/status").stringValue()).isEqualTo("DONE");
		assertThat(n.toString()).doesNotContain("4330", "fake-secret", "123", "456", "12/30");
	}

	@Test
	void P3D_3_다른_칸의_숫자_13자리와_19자리_연속은_가리고_12자리와_20자리는_그대로() {
		JsonNode n = masked("""
				{"memo":"메모 1234567890123 끝","m19":"앞1234567890123456789뒤","m12":"x123456789012y","m20":"12345678901234567890",
				 "spaced":"4330 0000 0000 0000","arr":["1234567890123", "a-4330000000000000-b"],"obj":{"note":"9999999999999"},
				 "num":12345678901234,"totalAmount":2000000000}
				""");
		assertThat(n.at("/memo").stringValue()).isEqualTo("메모 [가림] 끝");
		assertThat(n.at("/m19").stringValue()).isEqualTo("앞[가림]뒤");
		assertThat(n.at("/m12").stringValue()).isEqualTo("x123456789012y");
		assertThat(n.at("/m20").stringValue()).isEqualTo("12345678901234567890");
		// 띄어 쓴 네 자리 묶음은 숫자 줄이 13자에 닿지 않는다(스펙 M-4 의 좁힌 꼴 — 카드 칸은 키로 가린다)
		assertThat(n.at("/spaced").stringValue()).isEqualTo("4330 0000 0000 0000");
		assertThat(n.at("/arr/0").stringValue()).isEqualTo("[가림]");
		assertThat(n.at("/arr/1").stringValue()).isEqualTo("a-[가림]-b");
		assertThat(n.at("/obj/note").stringValue()).isEqualTo("[가림]");
		// 문자열이 아닌 값은 키로만 가린다(스펙 PD-20 「문자열 값에서」)
		assertThat(n.at("/num").longValue()).isEqualTo(12345678901234L);
		assertThat(n.at("/totalAmount").longValue()).isEqualTo(2_000_000_000L);
	}

	@Test
	void P3D_3_주문번호와_키_칸은_숫자가_많아도_그대로() {
		JsonNode n = masked("""
				{"orderId":"20261212-3467934679","paymentKey":"tpay-FAKE-1234567890123456",
				 "lastTransactionKey":"B7103F2049988134567890123C77C043","status":"DONE",
				 "cancels":[{"transactionKey":"1234567890123456789"}],"ORDERID":"1234567890123","mId":"1234567890123"}
				""");
		assertThat(n.at("/orderId").stringValue()).isEqualTo("20261212-3467934679");
		assertThat(n.at("/paymentKey").stringValue()).isEqualTo("tpay-FAKE-1234567890123456");
		assertThat(n.at("/lastTransactionKey").stringValue()).isEqualTo("B7103F2049988134567890123C77C043");
		assertThat(n.at("/status").stringValue()).isEqualTo("DONE");
		assertThat(n.at("/cancels/0/transactionKey").stringValue()).isEqualTo("1234567890123456789");
		assertThat(n.at("/ORDERID").stringValue()).isEqualTo("1234567890123");
		// 키 칸이 아니면 가린다
		assertThat(n.at("/mId").stringValue()).isEqualTo("[가림]");
	}

	/** 3-E 14절 M-5: 가상계좌의 계좌번호·예금주는 숫자 길이와 무관하게 키로 가린다. */
	@Test
	void P3E_11_accountNumber_와_customerName_은_대소문자와_중첩에서도_가린다() {
		JsonNode n = masked("""
				{"virtualAccount":{"accountNumber":"X6000000","customerName":"시험 예금주","bank":"88","dueDate":"2026-12-13T00:00:00+09:00"},
				 "ACCOUNTNUMBER":"12345","list":[{"CustomerName":"가짜 손님"},{"deep":{"accountnumber":["12"]}}],"status":"WAITING_FOR_DEPOSIT"}
				""");
		for (String p : new String[] { "/virtualAccount/accountNumber", "/virtualAccount/customerName", "/ACCOUNTNUMBER",
				"/list/0/CustomerName", "/list/1/deep/accountnumber" }) {
			assertThat(n.at(p).isString()).as(p).isTrue();
			assertThat(n.at(p).stringValue()).as(p).isEqualTo(PaymentController.MASKED);
		}
		assertThat(n.at("/virtualAccount/bank").stringValue()).isEqualTo("88");
		assertThat(n.at("/virtualAccount/dueDate").stringValue()).isEqualTo("2026-12-13T00:00:00+09:00");
		assertThat(n.toString()).doesNotContain("X6000000", "시험 예금주", "12345", "가짜 손님");
	}

	@Test
	void P3D_3_파싱_실패는_대체_글자() {
		assertThat(PaymentController.mask(json, "not json")).isEqualTo(PaymentController.UNPARSED);
		assertThat(PaymentController.mask(json, "{\"cardNumber\":\"4330000000000000\"")).isEqualTo(PaymentController.UNPARSED);
		assertThat(PaymentController.mask(json, "")).isEqualTo(PaymentController.UNPARSED);
		assertThat(PaymentController.mask(json, null)).isEqualTo(PaymentController.UNPARSED);
		assertThat(json.readTree(PaymentController.UNPARSED).at("/masked").stringValue()).isEqualTo("파싱 실패로 원문을 버렸습니다");
	}
}
