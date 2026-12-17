import { useLayoutEffect } from "react";
import { useLocation } from "react-router";
import { useSite } from "@/features/home/useSite";

declare global {
  interface Window {
    dataLayer?: unknown[];
    gtag?: (...args: unknown[]) => void;
  }
}

/** 싣지 않는 화면: 관리자·내 정보 아래, 계정 토큰 화면(확인·재설정). 라우터처럼 대소문자를 가리지 않는다. 설치·대기 화면은 Running 밖이라 닿지 않는다. */
const PRIVATE = /^\/(admin|me)(\/|$)|^\/(password\/new|verify)\/?$/i;

const decoded = (path: string) => {
  try {
    return decodeURI(path);
  } catch {
    return path;
  }
};

/**
 * GA4(6-G, FR-714). 측정 ID 가 있고 공개 화면일 때만 gtag.js 를 한 번 싣는다. 자동 page_view 는 끄고(send_page_view: false)
 * 화면을 옮길 때마다 경로만(질의·조각 없이 — 결제 키·검색어가 실리지 않게) page_view 로 보낸다.
 * 이미 실린 뒤 막는 화면으로 가면 GA 의 공식 끄기(window['ga-disable-<ID>'])를 켠다. 부트스트랩은 번들 안이다 — CSP 가 인라인 스크립트를 막는다.
 * 향상된 측정의 「브라우저 기록 기반 페이지 변경」은 GA 속성에서 꺼야 한다(켜 두면 전체 주소로 한 번 더 간다) — A-211 안내.
 */
export function useAnalytics() {
  const id = useSite({ retryOnMount: false }).data?.ga4_id;
  const { pathname } = useLocation();
  const blocked = PRIVATE.test(decoded(pathname));

  // 그리기 전에 끈다 — 막는 화면에서 자동 이벤트가 나가지 않게
  useLayoutEffect(() => {
    if (!id) return;
    const off = `ga-disable-${id}`;
    // 측정 ID 가 바뀌거나 빠지면 앞 ID 는 꺼진 채로 둔다
    const disable = () => void Reflect.set(window, off, true);
    Reflect.set(window, off, blocked);
    if (blocked) return disable;
    if (!window.gtag) {
      window.dataLayer = window.dataLayer ?? [];
      // gtag.js 는 arguments 객체를 받는다(배열이면 무시한다)
      window.gtag = function gtag() {
        window.dataLayer!.push(arguments);
      };
      window.gtag("js", new Date());
      window.gtag("config", id, { send_page_view: false });
      const s = document.createElement("script");
      s.async = true;
      s.src = `https://www.googletagmanager.com/gtag/js?id=${encodeURIComponent(id)}`;
      document.head.append(s);
    }
    const page_location = location.origin + pathname;
    // set 은 뒤따르는 모든 이벤트(자동 이벤트 포함)의 주소를 경로만으로 덮는다
    window.gtag("set", { page_location });
    window.gtag("event", "page_view", { page_location });
    return disable;
  }, [id, pathname, blocked]);
}
