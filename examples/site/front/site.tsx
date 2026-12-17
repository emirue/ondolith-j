import type { SiteExtension } from "@/extension/types";
import { HelloPage } from "./HelloPage";

/** 사이트 화면 목록. perm 은 OutsideSite 의 SiteExtension 에 적은 키다. */
export const SITE: SiteExtension = {
  screens: [{ path: "hello", name: "인사말", perm: "site.hello", menu: true, element: <HelloPage /> }],
};
