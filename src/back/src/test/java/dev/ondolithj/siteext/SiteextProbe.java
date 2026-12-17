package dev.ondolithj.siteext;

import dev.ondolithj.auth.AdminPermission;
import dev.ondolithj.auth.Permission;

/** 기동 점검 단위 시험용 siteext 처리기 모양. 컴포넌트 표시가 없어 SiteExtensionModule 스캔에 잡히지 않는다. */
public class SiteextProbe {

	@AdminPermission(Permission.SETTINGS_UPDATE)
	public String m() {
		return "";
	}
}
