package dev.ondolithj.shared;

import dev.ondolithj.auth.Actor;
import java.sql.SQLException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 작업 로그 기록기(1-B1 스펙 4.1). 운영 컨텍스트에만 있다. 본 작업이 끝난 뒤 문장 하나로 남기고, 실패해도 요청을 실패시키지 않는다 —
 * 부르는 곳에 @Transactional 을 달지 않는다(같은 트랜잭션이면 기록 실패가 일을 되돌린다). 요청 객체를 받지 않는다(4.3).
 * ponytail: 일과 기록 사이에 프로세스가 죽으면 기록이 빠진다 — 돈·재고 작업은 recordInTx(같은 트랜잭션, 3-A2 A2-9)이다. 나머지는 지금처럼
 * 커밋 뒤 record 다.
 */
@Component
public class OperationLog {

	private static final Logger log = LoggerFactory.getLogger(OperationLog.class);

	/** 동작 이름과 target_type 을 함께 정한다. */
	public enum Action {
		AUTH_LOGIN("auth.login", "user"), AUTH_PASSWORD_CHANGE("auth.password_change", "user"),
		AUTH_PASSWORD_RESET("auth.password_reset", "user"),
		SETTINGS_UPDATE("settings.update", "settings"), SETTINGS_DENIED("settings.denied", "settings"),
		USER_CREATE("user.create", "user"), USER_DEACTIVATE("user.deactivate", "user"), USER_ACTIVATE("user.activate", "user"), USER_UPDATE("user.update", "user"), USER_DENIED("user.denied", "user"),
		USER_RESET_PASSWORD("user.reset_password", "user"), USER_DELETE("user.delete", "user"),
		USER_GRANT_ROLE("user.grant_role", "user"), USER_REVOKE_ROLE("user.revoke_role", "user"),
		ROLE_GRANT_PERMISSION("role.grant_permission", "role"), ROLE_REVOKE_PERMISSION("role.revoke_permission", "role"),
		ROLE_DENIED("role.denied", "role"),
		PAGE_CREATE("page.create", "page"), PAGE_UPDATE("page.update", "page"), PAGE_DELETE("page.delete", "page"),
		PAGE_PUBLISH("page.publish", "page"), PAGE_UNPUBLISH("page.unpublish", "page"),
		MENU_CREATE("menu.create", "menu"), MENU_UPDATE("menu.update", "menu"), MENU_DELETE("menu.delete", "menu"),
		CATEGORY_CREATE("category.create", "category"), CATEGORY_UPDATE("category.update", "category"),
		CATEGORY_DELETE("category.delete", "category"),
		PRODUCT_CREATE("product.create", "product"), PRODUCT_UPDATE("product.update", "product"),
		PRODUCT_DELETE("product.delete", "product"), PRODUCT_OPTIONS("product.options", "product"),
		PRODUCT_VARIANT_UPDATE("product.variant_update", "product_variant"), PRODUCT_IMAGE_ADD("product.image_add", "product"),
		PRODUCT_IMAGE_DELETE("product.image_delete", "product"),
		TERMS_CREATE("terms.create", "terms"),
		THEME_ACTIVATE("theme.activate", "theme"), THEME_UPLOAD("theme.upload", "theme"), THEME_DELETE("theme.delete", "theme"),
		THEME_EDIT_CONTENT("theme.edit_content", "theme_screen"),
		BOARD_CREATE("board.create", "board"), BOARD_UPDATE("board.update", "board"), BOARD_DELETE("board.delete", "board"),
		BOARD_DENIED("board.denied", "board"),
		BOARD_FIELD_CREATE("board.field_create", "board_field"), BOARD_FIELD_UPDATE("board.field_update", "board_field"),
		BOARD_FIELD_DELETE("board.field_delete", "board_field"),
		USER_FIELD_CREATE("user.field_create", "user_field"), USER_FIELD_UPDATE("user.field_update", "user_field"),
		USER_FIELD_DELETE("user.field_delete", "user_field"),
		COMMENT_DELETE("comment.delete", "comment"), COMMENT_DENIED("comment.denied", "comment"),
		ATTACHMENT_DELETE("attachment.delete", "attachment"), ATTACHMENT_DENIED("attachment.denied", "attachment"),
		POST_HIDE("post.hide", "post"), POST_SHOW("post.show", "post"), POST_PIN("post.pin", "post"), POST_UNPIN("post.unpin", "post"),
		POST_DELETE("post.delete", "post"), POST_MOVE("post.move", "post"), POST_DENIED("post.denied", "post"),
		MAIL_FAILED("mail.failed", "user"),
		PAYMENT_RESOLVE("payment.resolve", "payment"),
		ORDER_TRANSITION("order.transition", "order"), ORDER_SHIPMENT("order.shipment", "order"),
		ORDER_CANCEL("order.cancel", "order"), ORDER_REFUND("order.refund", "order"), ORDER_RETURN("order.return", "order"),
		ORDER_PICK("order.pick", "order"),
		BACKUP_CREATE("backup.create", "backup"), BACKUP_DOWNLOAD("backup.download", "backup"),
		BACKUP_AUTO("backup.auto", "backup"), BACKUP_SETTINGS("backup.settings", "backup"),
		API_TOGGLE("api.toggle", "settings"), API_KEY_CREATE("api.key_create", "api_key"), API_KEY_REVOKE("api.key_revoke", "api_key"),
		SMS_FAILED("sms.failed", "sms");

		private final String key;

		private final String targetType;

		Action(String key, String targetType) {
			this.key = key;
			this.targetType = targetType;
		}

		public String key() {
			return key;
		}

		public String targetType() {
			return targetType;
		}
	}

	// inet 으로 읽을 수 없는 IP(영역 ID 가 붙은 IPv6 등)는 NULL — 캐스트 실패로 행을 잃지 않게.
	// CASE 안에 ?::inet 을 바로 두면 플래너가 바인드 값을 상수로 접어 캐스트를 먼저 평가한다(22P02).
	// MATERIALIZED CTE 의 칸은 상수가 아니라 접히지 않는다
	private static final String SQL = """
			WITH v AS MATERIALIZED (SELECT ?::text AS ip)
			INSERT INTO operation_logs (actor_user_id, actor_email, action, target_type, target_id, summary, ip)
			SELECT ?, ?, ?, ?, ?, ?, CASE WHEN pg_input_is_valid(v.ip, 'inet') THEN v.ip::inet END FROM v
			""";

	private final JdbcClient jdbc;

	OperationLog(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public void record(Actor actor, Action action, String targetId, String summary, String ip) {
		record(actor.id(), actor.email(), action, targetId, summary, ip);
	}

	/**
	 * 같은 트랜잭션 기록(3-A2 스펙 A2-9, CQ13): 가격·재고 칸을 싣는 저장이 TransactionTemplate 안에서 부른다. 예외를 삼키지 않는다 — 실패하면
	 * 원인을 뗀 예외를 던져 저장을 되돌린다(CHECK 위반 메시지의 「Failing row contains (…)」에 이메일이 들고, 500 은 예외를 스택째 로그에 쓴다).
	 */
	public void recordInTx(Actor actor, Action action, String targetId, String summary, String ip) {
		try {
			jdbc.sql(SQL).params(ip, actor.id(), actor.email(), action.key(), action.targetType(), targetId, summary).update();
		}
		catch (DataAccessException e) {
			log.error("작업 로그를 남기지 못했습니다: 동작={} SQLState={}", action.key(), sqlState(e));
			throw new IllegalStateException("작업 로그를 남기지 못해 저장을 되돌립니다");
		}
	}

	/** 시스템 주체 행(1-E 스펙 3.6): actor_user_id NULL, actor_email {@code ''}, ip NULL. 발송 스레드처럼 요청 밖의 일이 남긴다. */
	public void recordSystem(Action action, String targetId, String summary) {
		record(null, "", action, targetId, summary, null);
	}

	/** 세션 없는 주체(1-E 스펙 3.6): P-105 는 토큰의 계정 id·이메일 스냅샷으로 남긴다. */
	public void record(UUID actorId, String actorEmail, Action action, String targetId, String summary, String ip) {
		insert(actorId, actorEmail, action.key(), action.targetType(), targetId, summary, ip);
	}

	/**
	 * 사이트 관리자 처리기의 한 줄(사이트 확장 스펙 2.3 SiteAdminTools.log). 대상 종류는 site 다. 동작 이름(site.한마디)은 부르는 SiteAdminTools 가
	 * 본다 — 코어 코드는 Action 을 쓴다.
	 */
	public void recordSite(Actor actor, String siteAction, String targetId, String summary, String ip) {
		insert(actor.id(), actor.email(), siteAction, "site", targetId, summary, ip);
	}

	private void insert(UUID actorId, String actorEmail, String action, String targetType, String targetId, String summary,
			String ip) {
		try {
			jdbc.sql(SQL).params(ip, actorId, actorEmail, action, targetType, targetId, summary).update();
		}
		// 예외 메시지에는 「Failing row contains (…)」처럼 이메일·IP 가 들어간다 — 동작 이름과 SQLState 만 남긴다
		catch (DataAccessException e) {
			log.error("작업 로그를 남기지 못했습니다: 동작={} SQLState={}", action, sqlState(e));
		}
	}

	/** 가장 안쪽 SQLException 의 SQLState. 없으면 "-". */
	private static String sqlState(Throwable e) {
		String state = "-";
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof SQLException s && s.getSQLState() != null) {
				state = s.getSQLState();
			}
		}
		return state;
	}
}
