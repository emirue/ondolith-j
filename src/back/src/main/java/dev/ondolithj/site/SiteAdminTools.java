package dev.ondolithj.site;

import dev.ondolithj.auth.Actor;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.OperationLog;
import jakarta.servlet.http.HttpServletRequest;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 사이트 관리자 처리기(@SiteAdmin)가 쓰는 코어 도구(사이트 확장 스펙 2.3 — 약속). 사이트 모듈이 있을 때 코어가 빈으로 둔다 — 사이트는 주입받아 쓴다.
 */
public final class SiteAdminTools {

	private static final Logger log = LoggerFactory.getLogger(SiteAdminTools.class);

	/** 작업 로그 동작 이름: site. 다음 한 마디. 사이트가 코어 동작(role.grant_permission 등)의 이름으로 남기지 못하게 한다. */
	private static final Pattern ACTION = Pattern.compile("^site\\.[a-z][a-z0-9_]*$");

	private final Reauth reauth;

	private final OperationLog operationLog;

	/** 코어(SiteExtensionModule)가 만든다. */
	public SiteAdminTools(Reauth reauth, OperationLog operationLog) {
		this.reauth = reauth;
		this.operationLog = operationLog;
	}

	/**
	 * 비밀번호 재확인 창(코어와 같은 15분 창). 닫혀 있으면 재인증 403 을 던진다 — 프런트의 확인 단추가 비밀번호를 묻고 같은 요청을 다시 보낸다.
	 * 돈·자격증명·되돌릴 수 없는 삭제를 하는 처리기의 첫 줄에 부른다.
	 */
	public void requireReauth(HttpServletRequest request) {
		reauth.require(request);
	}

	/**
	 * 작업 로그(A-601)에 한 줄. 주체는 지금 로그인한 관리자, 대상 종류는 site 다. action 은 site.한마디여야 한다. targetId 는 255자, summary 는
	 * 2000자(코드포인트)에서 자르고 NUL 은 뺀다. summary 가 null 이면 빈 글자다. 기록 실패(틀린 action·관리자 요청 밖·DB 오류)는 요청을 망치지 않고
	 * 오류 로그만 남긴다 — 일은 이미 끝났다. 부른 쪽 트랜잭션 안이면 그 트랜잭션에 든다(docs/deploy.md 14절).
	 */
	public void log(HttpServletRequest request, String action, String targetId, String summary) {
		if (action == null || !ACTION.matcher(action).matches()) {
			log.error("사이트 작업 로그를 남기지 않았습니다: 동작 이름은 site. 다음 한 마디여야 합니다");
			return;
		}
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		if (!(auth != null && auth.getPrincipal() instanceof Actor actor)) {
			log.error("사이트 작업 로그를 남기지 않았습니다: 관리자 요청 밖에서 불렀습니다(동작={})", action);
			return;
		}
		operationLog.recordSite(actor, action, targetId == null ? null : fit(targetId, 255), summary == null ? "" : fit(summary, 2000),
				ClientIp.of(request));
	}

	/**
	 * 작업 로그 표의 CHECK(대상 255자·요약 2000자)와 PostgreSQL 의 NUL 거부에 맞춘다 — 어기면 기록 실패를 삼켜 로그가 없다. 글자 수는 PostgreSQL length 와
	 * 같은 코드포인트로 세고, 서로게이트 쌍을 가르지 않게 자른다.
	 */
	private static String fit(String s, int max) {
		String t = s.replace("\0", "");
		return t.codePointCount(0, t.length()) <= max ? t : t.substring(0, t.offsetByCodePoints(0, max));
	}
}
