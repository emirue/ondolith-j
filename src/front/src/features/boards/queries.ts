import { useQuery } from "@tanstack/react-query";
import { api } from "@/shared/api/client";
import { LoadError } from "@/shared/api/load";

// 서버 BoardController.badSlug 와 같다(SLUG_MAX 64, Slug.FORMAT). 맞는 값만 경로에 들어가므로 인코딩할 글자가 없다
export const validSlug = (s: string) => s.length <= 64 && /^[a-z0-9][a-z0-9-]*$/.test(s);
// 링크는 서버가 준 id(소문자)다. 그 밖은 요청하지 않는다
export const validId = (s: string) => /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(s);

// 키는 모두 ["boards", …] 아래다 — 게시판·글은 요청자마다 달라 로그인·로그아웃이 통째로 지운다(해석 19)

/** 게시판 정의. 404 면 null — 없는 게시판·못 읽는 게시판이 같은 몸이다. */
export function useBoard(slug: string) {
  return useQuery({
    queryKey: ["boards", slug],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/boards/{slug}", { params: { path: { slug } } });
      if (response.status === 404) return null;
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
}

/** 글 한 쪽. 주소의 page·sort·q 를 그대로 보낸다 — 고쳐 받기·검색어 벗기기는 서버가 한다(S-9, 2-F 해석 3). 404 면 null. */
export function usePosts(slug: string, page: string | null, sort: string | null, q: string | null = null) {
  return useQuery({
    queryKey: ["boards", slug, "posts", page ?? "", sort ?? "", q ?? ""],
    queryFn: async () => {
      const query = { page: page ?? undefined, sort: sort ?? undefined, q: q ?? undefined };
      const { data, response } = await api.GET("/api/boards/{slug}/posts", { params: { path: { slug }, query } });
      if (response.status === 404) return null;
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
}

/** 통합 검색 한 쪽(P-212). 빈 검색어는 요청하지 않는다. 422(낱말 없음)면 서버 errors.q 를 { invalid } 로 돌려준다. */
export function useSearch(q: string, page: string | null) {
  return useQuery({
    queryKey: ["boards", "search", q, page ?? ""],
    enabled: q.trim() !== "",
    queryFn: async () => {
      const { data, error, response } = await api.GET("/api/search", { params: { query: { q, page: page ?? undefined } } });
      if (response.status === 422) return { invalid: error?.errors?.q ?? "" };
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
}

/** 글 하나. 이 GET 이 조회수를 센다(BQ21) — 글 보기·수정 화면만 부른다. id 가 없으면(쓰기 화면) 요청하지 않는다. 404 면 null. */
export function usePost(slug: string, id: string | undefined) {
  return useQuery({
    queryKey: ["boards", slug, "post", id],
    enabled: id !== undefined,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/boards/{slug}/posts/{id}", { params: { path: { slug, id: id ?? "" } } });
      if (response.status === 404) return null;
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
}

/** 글의 댓글 전부(쪽을 나누지 않는다 — 스펙 11절). 404 면 null — 못 읽는 글과 없는 글이 같은 몸이다. */
export function useComments(slug: string, id: string) {
  return useQuery({
    queryKey: ["boards", slug, "post", id, "comments"],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/boards/{slug}/posts/{id}/comments", { params: { path: { slug, id } } });
      if (response.status === 404) return null;
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
}
