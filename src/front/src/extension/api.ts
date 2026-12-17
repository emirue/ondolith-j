import { api } from "@/shared/api/client";

/*
 * 사이트 화면이 기댈 수 있는 코어 부품(사이트 확장 스펙 2.7 — 약속). 사이트는 이 파일과 ./types 만 가져다 쓴다.
 * 비호환으로 바꾸면 CHANGELOG.md 의 표시 규칙에 따라 적는다.
 * - request: CSRF 머리글을 붙여 보내는 요청(코어 클라이언트의 미들웨어를 그대로 지난다)
 * - useSave: 저장 알림·두 번 누르기 방지·재인증 403 이면 비밀번호를 묻고 같은 요청을 다시 보내는 흐름
 * - ConfirmButton: 묻는 단추이자 재확인 대화상자. SaveAlert: 저장 실패 알림
 */
export { useSave, SaveAlert, type Save, type SaveFailure } from "@/shared/api/useSave";
export { ConfirmButton } from "@/shared/ui/confirm";

/** 사이트 관리자 API 경로. 서버 기동 점검이 사이트 관리자 처리기를 이 아래에만 둔다. */
export type SitePath = `/api/admin/site/${string}`;

export type SiteResponse<R> = { response: Response; data?: R; error?: unknown };

type Untyped = (method: string, url: string, init?: { body: unknown }) => Promise<SiteResponse<unknown>>;

/** 본문은 JSON 으로 보낸다. 돌려주는 꼴이 useSave 의 send 와 같다 — 그대로 넘기면 된다. */
export function request<R = unknown>(method: "get" | "post" | "put" | "patch" | "delete", path: SitePath, body?: unknown): Promise<SiteResponse<R>> {
  // 코어 클라이언트의 타입(paths)에는 사이트 경로가 없다 — 경로 꼴은 SitePath 가 좁힌다
  return (api.request as unknown as Untyped)(method, path, body === undefined ? undefined : { body }) as Promise<SiteResponse<R>>;
}
