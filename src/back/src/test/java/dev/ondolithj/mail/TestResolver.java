package dev.ondolithj.mail;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.spi.InetAddressResolver;
import java.net.spi.InetAddressResolverProvider;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * 시험 JVM 의 이름 해석기(1-E 스펙 13.1, {@code META-INF/services} 로 등록). {@code .test} 로 끝나는 이름만 가로채고 나머지는
 * 기본 해석기에 넘긴다. 같은 이름의 둘째 조회가 여기까지 오는 것은 surefire 의 주소 캐시 끔({@code sun.net.inetaddr.ttl=0}) 덕이다.
 * 못 푼 이름은 JDK 가 따로 10초 캐시하므로({@code networkaddress.cache.negative.ttl}) 보내기 전에 늘 답을 넣는다.
 * AWS 이름({@code amazonaws.com}·{@code amazonaws.com.cn} 으로 끝남)은 조회를 세고 늘 못 푼다 — 시험이 실제 AWS 로 나갈 수 없다(6-F2).
 * ServiceLoader 가 만들므로 public 이고, 초기화에서 {@code InetAddress} 를 부르지 않는다. 다른 패키지 시험(S3 저장소)도 쓴다.
 */
public final class TestResolver extends InetAddressResolverProvider {

	private static final Map<String, List<InetAddress>> ANSWERS = new ConcurrentHashMap<>();
	private static final Map<String, AtomicInteger> LOOKUPS = new ConcurrentHashMap<>();

	/**
	 * 조회 차례마다 다음 답, 마지막 답을 되풀이한다. 답에는 조회 이름을 단다. 답이 없는 {@code .test} 이름은
	 * {@code UnknownHostException}.
	 */
	public static void answer(String name, InetAddress... each) {
		ANSWERS.put(name, List.of(each));
	}

	public static int lookups(String name) {
		AtomicInteger n = LOOKUPS.get(name);
		return n == null ? 0 : n.get();
	}

	public static void reset() {
		ANSWERS.clear();
		LOOKUPS.clear();
	}

	@Override
	public InetAddressResolver get(Configuration configuration) {
		InetAddressResolver builtin = configuration.builtinResolver();
		return new InetAddressResolver() {

			@Override
			public Stream<InetAddress> lookupByName(String host, LookupPolicy policy) throws UnknownHostException {
				if (host.endsWith(".amazonaws.com") || host.endsWith(".amazonaws.com.cn")) {
					LOOKUPS.computeIfAbsent(host, k -> new AtomicInteger()).getAndIncrement();
					throw new UnknownHostException(host);
				}
				if (!host.endsWith(".test")) {
					return builtin.lookupByName(host, policy);
				}
				int n = LOOKUPS.computeIfAbsent(host, k -> new AtomicInteger()).getAndIncrement();
				List<InetAddress> a = ANSWERS.get(host);
				if (a == null || a.isEmpty()) {
					throw new UnknownHostException(host);
				}
				InetAddress x = a.get(Math.min(n, a.size() - 1));
				// 기본 해석기처럼 조회 이름을 단다 — 받은 주소의 getHostString() 이 이름이 되어, 판정 뒤 그 이름으로 다시
				// 푸는 구현을 시험이 잡는다. 사상 IPv6 는 Inet6Address 로 둔다(InetAddress.getByAddress 는 IPv4 로 접는다)
				return Stream.of(x instanceof Inet6Address ? Inet6Address.getByAddress(host, x.getAddress(), -1)
						: InetAddress.getByAddress(host, x.getAddress()));
			}

			@Override
			public String lookupByAddress(byte[] addr) throws UnknownHostException {
				return builtin.lookupByAddress(addr);
			}
		};
	}

	@Override
	public String name() {
		return "ondolithj-test";
	}
}
