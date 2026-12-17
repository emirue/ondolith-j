import type { SiteExtension } from "./types";

/** 코어만의 빌드(기본). ONDOLITHJ_SITE=1 로 빌드할 때만 vite.config.ts 가 @site 를 src/extension/site/index.ts(사이트가 복사해 넣음)로 바꾼다. */
export const SITE: SiteExtension | null = null;
