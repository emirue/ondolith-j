package db.sitejava;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** 사이트 Flyway 는 Java 마이그레이션을 받지 않는다(SiteMigrationsTest). 이 패키지는 그 시험만 위치로 준다. */
public class V1__java_fixture extends BaseJavaMigration {

	@Override
	public void migrate(Context context) {
		throw new AssertionError("돌면 안 된다");
	}
}
