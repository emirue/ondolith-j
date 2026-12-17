import { createElement } from "react";
import type { SiteExtension } from "@/extension/types";
import { HelloPage } from "./HelloPage";

/**
 * 사이트 화면(사이트 확장 스펙 2.7). mise run site-example 이 이 폴더를 코어의 src/front/src/extension/site/ 에 복사하고 ONDOLITHJ_SITE=1 로 빌드한다.
 * 코어 부품은 @/extension/api 와 @/extension/types 만 쓴다(약속). perm 은 OutsideSite 의 SiteExtension 에 적은 키다.
 */
export const SITE: SiteExtension = {
  screens: [{ path: "hello", name: "인사말", perm: "site.hello", menu: true, element: createElement(HelloPage) }],
};
