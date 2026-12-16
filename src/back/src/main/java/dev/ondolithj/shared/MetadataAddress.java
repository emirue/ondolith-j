package dev.ondolithj.shared;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;

/**
 * 인스턴스 메타데이터 대역 판정(6-F2). SMTP 접속 직전(SmtpTransport)과 S3 이름 해석(S3Storage)이 같은 이 함수를 쓴다. 막는 것은 링크 로컬
 * (IPv4 169.254.0.0/16 — IPv4 사상 IPv6 포함, IPv6 fe80::/10)과 AWS 의 IPv6 메타데이터 주소 fd00:ec2::254 다. 사설·루프백은 막지 않는다.
 * IPv4 호환(::a.b.c.d)·NAT64(64:ff9b::/96) 꼴은 막지 않는다(MetadataAddressTest 에 까닭).
 */
public final class MetadataAddress {

	private static final byte[] AWS_V6 = { (byte) 0xfd, 0, 0x0e, (byte) 0xc2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x02, 0x54 };

	private MetadataAddress() {
	}

	public static boolean is(InetAddress a) {
		try {
			// IPv4 사상 IPv6(::ffff:a.b.c.d)는 리터럴이면 JDK 가 Inet4Address 로 접지만 해석기가 준 Inet6Address 는 그대로 오고 IPv4 로
			// 접속된다 — 바이트로 다시 만들어 접는다. isLinkLocalAddress 는 IPv4 면 169.254/16, IPv6 면 fe80::/10 이다
			InetAddress x = InetAddress.getByAddress(a.getAddress());
			return x.isLinkLocalAddress() || Arrays.equals(x.getAddress(), AWS_V6);
		}
		catch (UnknownHostException e) {
			// 4·16 바이트가 아닌 주소는 InetAddress 에 없다
			throw new IllegalStateException(e);
		}
	}
}
