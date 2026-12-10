package dev.ondolithj.shared;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 운영 컨텍스트를 닫고 다시 띄우는 동작(3-A1 스펙 A1-6). Launcher 가 컨텍스트마다 하나를 빈 restart 로 둔다.
 * 같은 포트에 컨텍스트 둘을 띄울 수 없으니 컨텍스트마다 한 번만 돈다. 걸려 있는 재기동은 그 사이의 마지막 커밋을 읽는다.
 */
public final class Restart {

	private final Runnable action;

	private final AtomicBoolean requested = new AtomicBoolean();

	public Restart(Runnable action) {
		this.action = action;
	}

	/** 첫 호출만 비데몬 스레드로 동작을 시작하고 참이다 — 요청 스레드가 끝나도 두 컨텍스트 사이에 JVM 이 끝나지 않게. 그 뒤는 거짓. */
	public boolean request() {
		if (!requested.compareAndSet(false, true)) {
			return false;
		}
		Thread.ofPlatform().name("ondolith-restart").daemon(false).start(action);
		return true;
	}
}
