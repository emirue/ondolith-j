package dev.ondolithj.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.Inet6Address;
import java.net.InetAddress;
import org.junit.jupiter.api.Test;

/**
 * 인스턴스 메타데이터 대역 판정(6-F2). SMTP 접속 직전과 S3 이름 해석이 같은 함수를 쓴다. 사설·루프백은 막지 않는다 — 같은 서버·사설망의
 * 메일 릴레이·MinIO 를 쓰는 설치처가 있다.
 */
class MetadataAddressTest {

	/** IPv6 리터럴의 Inet6Address. */
	static InetAddress v6(String literal) throws Exception {
		return Inet6Address.getByAddress(null, InetAddress.getByName(literal).getAddress(), -1);
	}

	static byte[] mapped(byte[] v4) {
		byte[] b = new byte[16];
		b[10] = (byte) 0xff;
		b[11] = (byte) 0xff;
		System.arraycopy(v4, 0, b, 12, 4);
		return b;
	}

	@Test
	void IPv4_169_254_대역과_그_사상_IPv6_는_막는다() throws Exception {
		for (String a : new String[] { "169.254.169.254", "169.254.0.1", "169.254.255.255" }) {
			assertThat(MetadataAddress.is(InetAddress.getByName(a))).as(a).isTrue();
			// 해석기가 준 사상 IPv6(::ffff:a.b.c.d)는 IPv4 로 접속된다
			assertThat(MetadataAddress.is(Inet6Address.getByAddress(null, mapped(InetAddress.getByName(a).getAddress()), -1)))
				.as("::ffff:" + a).isTrue();
		}
	}

	@Test
	void IPv6_링크_로컬과_AWS_IPv6_메타데이터_주소는_막는다() throws Exception {
		for (String a : new String[] { "fe80::1", "fe80::a9fe:a9fe", "febf:ffff::1", "fd00:ec2::254" }) {
			assertThat(MetadataAddress.is(v6(a))).as(a).isTrue();
		}
	}

	@Test
	void 루프백_사설_공인_그리고_이웃_주소는_막지_않는다() throws Exception {
		for (String a : new String[] { "127.0.0.1", "10.0.0.1", "172.16.0.1", "192.168.1.1", "169.253.255.255", "169.255.0.0",
				"203.0.113.10" }) {
			assertThat(MetadataAddress.is(InetAddress.getByName(a))).as(a).isFalse();
		}
		// fd00:ec2::254 옆 주소·다른 ULA·fec0(옛 사이트 로컬)·문서용 주소. IPv4 호환(::a.b.c.d)·NAT64(64:ff9b::/96)는 아래 시험
		for (String a : new String[] { "::1", "fd00:ec2::253", "fd00:ec2::255", "fd12:3456::1", "fec0::1", "2001:db8::1" }) {
			assertThat(MetadataAddress.is(v6(a))).as(a).isFalse();
		}
	}

	/**
	 * IPv4 호환(::a9fe:a9fe)·NAT64(64:ff9b::a9fe:a9fe)는 막지 않는다. 앞의 것은 폐기된 꼴이라 OS 가 IPv4 로 보내지 않고, 뒤의 것은 NAT64
	 * 게이트웨이가 제 쪽에서 IPv4 로 잇는다 — 169.254 는 링크 로컬이라 게이트웨이 밖으로 나가지 않는다. 판정을 넓힐 때 이 시험을 바꾼다.
	 */
	@Test
	void IPv4_호환과_NAT64_꼴은_막지_않는다() throws Exception {
		assertThat(MetadataAddress.is(v6("::a9fe:a9fe"))).isFalse();
		assertThat(MetadataAddress.is(v6("64:ff9b::a9fe:a9fe"))).isFalse();
	}
}
