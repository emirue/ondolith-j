package dev.ondolithj.shared;

import dev.ondolithj.auth.RateLimiter;
import dev.ondolithj.auth.Reauth;
import dev.ondolithj.ops.ShellController;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingPathVariableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 오류 응답은 Problem Details. 폼 칸 오류는 422 + errors{칸(snake_case): 메시지}.
 * 처리하지 못한 예외는 500 이고 본문에 예외 이름·메시지·스택을 내보내지 않는다(스펙 3절).
 */
@RestControllerAdvice
public class ApiErrors extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

	private static final URI REAUTH_REQUIRED = URI.create("urn:ondolithj:problem:reauth-required");

	/** 운영 컨텍스트에만 있다(ops 스캔). 설치 컨텍스트는 비어 있어 모르는 경로가 지금처럼 Problem Details 404 다. */
	private final ObjectProvider<ShellController> shell;

	public ApiErrors(ObjectProvider<ShellController> shell) {
		this.shell = shell;
	}

	/**
	 * 모르는 경로(4-D 스펙 PD-4). /api 아래·GET·HEAD 밖·껍데기 없는 컨텍스트는 지금 그대로 Problem Details 다. 그 밖의 문서 요청은 404 껍데기다.
	 * /** 처리기를 두지 않는 까닭: /api/admin/… 의 모르는 경로까지 받는 처리기가 GuardCheck 의 경계 밖에 생긴다.
	 */
	@Override
	protected ResponseEntity<Object> handleNoResourceFoundException(NoResourceFoundException ex, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		ShellController documents = shell.getIfAvailable();
		HttpServletRequest r = ((ServletWebRequest) request).getRequest();
		if (documents == null || SecurityConfig.API_PATHS.matches(r) || !("GET".equals(r.getMethod()) || "HEAD".equals(r.getMethod()))) {
			return super.handleNoResourceFoundException(ex, headers, status, request);
		}
		ResponseEntity<byte[]> page = documents.notFound();
		return new ResponseEntity<>(page.getBody(), page.getHeaders(), page.getStatusCode());
	}

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		Map<String, String> errors = new LinkedHashMap<>();
		for (FieldError f : ex.getBindingResult().getFieldErrors()) {
			errors.putIfAbsent(snake(f.getField()), f.getDefaultMessage());
		}
		return ResponseEntity.unprocessableContent().body(unprocessable(errors));
	}

	@ExceptionHandler(FieldErrors.class)
	ResponseEntity<ProblemDetail> fieldErrors(FieldErrors ex) {
		return ResponseEntity.unprocessableContent().body(unprocessable(ex.errors()));
	}

	/** 경로 변수가 형식에 맞지 않으면(UUID 가 아님) 그런 자원이 없는 것이다 — 404(1-B2 스펙 7절, D86 2.7). 질의 매개변수는 그대로 400. */
	@Override
	protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		if (ex instanceof MethodArgumentTypeMismatchException m && m.getParameter().hasParameterAnnotation(PathVariable.class)) {
			return notFound();
		}
		return super.handleTypeMismatch(ex, headers, status, request);
	}

	/** 공백뿐인 경로 마디(%20)는 UUID 변환이 null 을 내 「변환 뒤 없음」이 된다 — 이것도 형식이 틀린 경로다. */
	@Override
	protected ResponseEntity<Object> handleMissingPathVariable(MissingPathVariableException ex, HttpHeaders headers,
			HttpStatusCode status, WebRequest request) {
		if (ex.isMissingAfterConversion()) {
			return notFound();
		}
		return super.handleMissingPathVariable(ex, headers, status, request);
	}

	private static ResponseEntity<Object> notFound() {
		return ResponseEntity.status(HttpStatus.NOT_FOUND)
			.body(ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "찾을 수 없습니다"));
	}

	/** 429 + {@code Retry-After}(창 끝까지 초). 로그인·재인증·P-109·시험 발송·P-104 가 함께 쓴다(1-E2 계획 해석 10). */
	public static ResponseEntity<ProblemDetail> tooMany(long retryAfterSeconds) {
		return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
			.header("Retry-After", Long.toString(retryAfterSeconds))
			.body(ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, "잠시 뒤 다시 시도하세요"));
	}

	/** 429 를 예외로 내는 길 — 반환형이 레코드인 처리기용(4-B 스펙 M-1). 스택을 만들지 않는다. */
	public static final class TooMany extends RuntimeException {

		private final long retryAfterSeconds;

		TooMany(long retryAfterSeconds) {
			super(null, null, false, false);
			this.retryAfterSeconds = retryAfterSeconds;
		}
	}

	/** 한도를 넘었으면 TooMany 를 던진다. */
	public static void within(RateLimiter.Decision d) {
		if (!d.allowed()) {
			throw new TooMany(d.retryAfterSeconds());
		}
	}

	@ExceptionHandler(TooMany.class)
	ResponseEntity<ProblemDetail> limited(TooMany ex) {
		return tooMany(ex.retryAfterSeconds);
	}

	@ExceptionHandler(Refused.class)
	ResponseEntity<ProblemDetail> refused(Refused ex) {
		return ResponseEntity.status(ex.status()).body(ProblemDetail.forStatusAndDetail(ex.status(), ex.getMessage()));
	}

	/** 재인증 전용 403(1-B2 스펙 3.2). 프런트는 type 만 보고 가른다. 다른 403 은 about:blank 그대로. */
	@ExceptionHandler(Reauth.Required.class)
	ResponseEntity<ProblemDetail> reauthRequired() {
		ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "비밀번호를 다시 입력하세요");
		p.setType(REAUTH_REQUIRED);
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body(p);
	}

	/**
	 * 질의 문자열의 퍼센트 인코딩·UTF-8 이 깨졌다(%ZZ·%E0%A4 등). Tomcat 11 은 처리기가 매개변수를 처음 읽을 때 이 예외를 던진다 — 요청 형식
	 * 오류라 400 이다(500 이 아니다, 2-F Review Focus 2). 값은 깨져 있을 수 있고 검색어일 수 있어 로그에 남기지 않는다.
	 */
	@ExceptionHandler(InvalidParameterException.class)
	ResponseEntity<ProblemDetail> badParameter() {
		return ResponseEntity.badRequest()
			.body(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "요청 형식이 올바르지 않습니다"));
	}

	@ExceptionHandler(Exception.class)
	ResponseEntity<ProblemDetail> unexpected(Exception ex) throws Exception {
		// 메서드 보안의 거부는 컨트롤러 호출 안에서 예외로 나온다. 같은 예외를 다시 던지면 Spring 이 조용히 넘기고,
		// 보안 필터가 401(익명)·403(권한 없음)으로 바꾼다(1-A 스펙 9절)
		if (ex instanceof AccessDeniedException || ex instanceof AuthenticationException) {
			throw ex;
		}
		log.error("처리하지 못한 예외", ex);
		return ResponseEntity.internalServerError()
			.body(ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 났습니다. 서버 로그를 확인하세요"));
	}

	private static ProblemDetail unprocessable(Map<String, String> errors) {
		ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, "입력이 올바르지 않습니다");
		p.setProperty("errors", errors);
		return p;
	}

	static String snake(String camel) {
		return camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(java.util.Locale.ROOT);
	}
}
