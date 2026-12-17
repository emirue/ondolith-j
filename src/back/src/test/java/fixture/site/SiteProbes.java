package fixture.site;

import dev.ondolithj.auth.Permission;
import dev.ondolithj.auth.PublicApi;
import dev.ondolithj.auth.RequiresPermission;
import dev.ondolithj.site.AppApi;
import dev.ondolithj.site.Auth;

/** 기동 점검 단위 시험용 사이트 처리기 모양(패키지 fixture.site — dev.ondolithj 밖). 컴포넌트 표시가 없어 스캔에 잡히지 않는다. */
public final class SiteProbes {

	private SiteProbes() {
	}

	public static class App {
		@AppApi(Auth.APP)
		public String m() {
			return "";
		}
	}

	public static class Public {
		@PublicApi
		public String m() {
			return "";
		}
	}

	public static class None {
		public String m() {
			return "";
		}
	}

	public static class AppAndPermission {
		@AppApi(Auth.APP)
		@RequiresPermission(Permission.ADMIN_ACCESS)
		public String m() {
			return "";
		}
	}
}
