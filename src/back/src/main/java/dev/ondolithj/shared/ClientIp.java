package dev.ondolithj.shared;

import jakarta.servlet.http.HttpServletRequest;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Enumeration;

/**
 * 클라이언트 IP 한 곳(1-B1 스펙 4.4). 로그인 횟수 제한·관리자 횟수 제한·작업 로그가 모두 이것을 부른다.
 * X-Forwarded-For 는 원본 확인(OriginCheck)을 통과한 요청에서만 읽는다(4-A 스펙 PA-5). 그 밖에는 TCP 피어다.
 */
public final class ClientIp {

	/** 원본 확인을 통과한 요청의 방문자 IP. OriginCheck 가 trust 로 단다. */
	static final String VISITOR = ClientIp.class.getName() + ".visitor";

	private ClientIp() {
	}

	/** 기록용 전체 주소(작업 로그의 inet 칸). */
	public static String of(HttpServletRequest request) {
		return request.getAttribute(VISITOR) instanceof String ip ? ip : request.getRemoteAddr();
	}

	/** 한도 키(PA-6): IPv6 는 아래 64비트를 0 으로 한 「…/64」, IPv4 는 그대로, 읽지 못하는 값은 원래 글자다. */
	public static String key(HttpServletRequest request) {
		String ip = of(request);
		try {
			InetAddress a = InetAddress.ofLiteral(ip);
			if (a instanceof Inet6Address) {
				byte[] b = a.getAddress();
				Arrays.fill(b, 8, 16, (byte) 0);
				return InetAddress.getByAddress(b).getHostAddress() + "/64";
			}
			return a.getHostAddress();
		}
		catch (IllegalArgumentException | UnknownHostException e) {
			return ip;
		}
	}

	/**
	 * PA-5 ①~③: X-Forwarded-For 줄이 정확히 하나이고 그 마지막 조각이 IP 글자면 방문자 IP 를 달고 참이다. DNS 는 조회하지 않는다.
	 * split 은 끝의 빈 조각을 버려서 쓰지 않는다. 마지막 조각은 CloudFront 가 덧붙인 TCP 주소이고 그 앞은 방문자가 쓴 값이다.
	 * ponytail: 마지막 값은 CloudFront 가 원본에 바로 붙을 때만 방문자다 — 앞에 LB 를 두면 끝에서 둘째로 고친다(4-A 스펙 RA-1).
	 */
	static boolean trust(HttpServletRequest request) {
		Enumeration<String> lines = request.getHeaders("X-Forwarded-For");
		if (lines == null || !lines.hasMoreElements()) {
			return false;
		}
		String line = lines.nextElement();
		if (lines.hasMoreElements()) {
			return false;
		}
		try {
			request.setAttribute(VISITOR, InetAddress.ofLiteral(line.substring(line.lastIndexOf(',') + 1).strip()).getHostAddress());
			return true;
		}
		catch (IllegalArgumentException e) {
			return false;
		}
	}
}
