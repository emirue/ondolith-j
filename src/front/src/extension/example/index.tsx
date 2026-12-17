import type { SiteExtension } from "../types";
import { NotesPage } from "./NotesPage";

/** 시험용 사이트 확장(사이트 확장 스펙 PR2). 코어 빌드에는 들어가지 않는다 — 시험만 가져다 쓴다. 실제 사이트는 자기 front/index.tsx 에서 SITE 를 내보낸다. */
export const SITE: SiteExtension = {
  screens: [{ path: "notes", name: "메모", perm: "site.notes_view", menu: true, element: <NotesPage /> }],
};
