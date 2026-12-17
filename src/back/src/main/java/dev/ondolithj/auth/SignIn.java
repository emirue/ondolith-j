package dev.ondolithj.auth;

import dev.ondolithj.account.EmailVerification;
import dev.ondolithj.shared.ClientIp;
import dev.ondolithj.shared.OperationLog;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Component;

/**
 * 계정을 확인한 뒤의 로그인 성공 차례(1-A 스펙 3.1). 비밀번호 로그인(LoginController)과 소셜 로그인(SocialController)이 함께 지난다 —
 * 미인증 → 계정 읽기 → 세션 ID 새로 받기 → 컨텍스트 저장 → 재인증 창 → 장바구니 합치기 → 새 CSRF 토큰 → 관리자 작업 로그.
 */
@Component
class SignIn {

	private static final Logger log = LoggerFactory.getLogger(SignIn.class);

	enum Result {
		DONE, UNVERIFIED, FAILED
	}

	private final SessionAuthenticationStrategy sessionStrategy;

	private final SecurityContextRepository contexts;

	private final ActorQuery actors;

	private final OperationLog operationLog;

	private final Reauth reauth;

	private final EmailVerification verification;

	private final ApplicationEventPublisher events;

	SignIn(SessionAuthenticationStrategy sessionStrategy, SecurityContextRepository contexts, ActorQuery actors,
			OperationLog operationLog, Reauth reauth, EmailVerification verification, ApplicationEventPublisher events) {
		this.sessionStrategy = sessionStrategy;
		this.contexts = contexts;
		this.actors = actors;
		this.operationLog = operationLog;
		this.reauth = reauth;
		this.verification = verification;
		this.events = events;
	}

	/**
	 * validFrom 은 계정을 확인한 질의에서 함께 읽은 sessions_valid_from 이다(앱 시계가 아니다, D15 5.4). openReauth 가 거짓이면 재인증 창을 열지 않는다
	 * (소셜 로그인은 비밀번호 없는 계정에만 연다 — 소셜 로그인 스펙).
	 */
	Result complete(UUID id, Instant validFrom, boolean verified, boolean openReauth, HttpServletRequest request,
			HttpServletResponse response) {
		// 대조가 맞은 뒤·세션 앞이다(1-E 스펙 7.3). 공유 관리자에 넣지 않는다 — 확인 API·재인증·P-109 가 같은 관리자로 대조한다
		if (!verified && verification.loginBlocked(id)) {
			log.info("이메일 확인 전 로그인");
			return Result.UNVERIFIED;
		}
		Optional<Actor> actor = actors.load(id, validFrom);
		if (actor.isEmpty()) {
			log.info("로그인 실패");
			return Result.FAILED;
		}
		Authentication token = SessionContextRepository.token(actor.get());
		sessionStrategy.onAuthentication(token, request, response);
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(token);
		SecurityContextHolder.setContext(context);
		contexts.saveContext(context, request, response);
		// 재인증 창을 연다(1-B2 스펙 3.1). 열지 않으면 닫는다 — 세션 ID 를 바꿔도 속성은 옮겨 가 같은 세션의 앞 계정이 연 창이 남는다
		if (openReauth) {
			reauth.stamp(request);
		}
		else {
			request.getSession(false).removeAttribute(Reauth.AT);
		}
		events.publishEvent(new LoginSucceeded(id, request.getSession(false)));
		// 새 CSRF 토큰을 이 응답의 쿠키로 바로 낸다(다음 요청이 옛 토큰을 쓰지 않게)
		if (request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken csrf) {
			csrf.getToken();
		}
		log.info("로그인 성공: 사용자 {}", id);
		// 세션 저장 뒤 따로 남긴다 — 기록 실패는 로그인을 되돌리지 않는다(실패 경로는 남기지 않는다, 1-B1 스펙 4.2).
		// admin.access 보유자만(superuser 포함) 남긴다 — 회원 로그인은 지울 수 없는 표를 회원 수만큼 불린다(1-E 스펙 7.7).
		// ponytail: 회원 로그인 시각·IP 는 남지 않는다 — 회원이 글·주문을 갖는 Phase 2·3 에서 다시 본다
		if (actor.get().permissions().contains(Permission.ADMIN_ACCESS)) {
			operationLog.record(actor.get(), OperationLog.Action.AUTH_LOGIN, actor.get().id().toString(), "", ClientIp.of(request));
		}
		return Result.DONE;
	}
}
