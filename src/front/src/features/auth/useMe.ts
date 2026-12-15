import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router";
import { api } from "@/shared/api/client";

/** GET /api/me — 화면 표시용 로그인 상태. 보안 판정은 서버가 한다. */
export function useMe() {
  return useQuery({
    queryKey: ["me"],
    queryFn: async ({ signal }) => {
      const { data, response } = await api.GET("/api/me", { signal });
      if (!response.ok || !data) throw new Error(`me ${response.status}`);
      return data;
    },
  });
}

/** 로그인 상태·관리 캐시·게시판 캐시를 잊고 공개 메뉴를 다시 읽은 뒤 홈으로. 로그아웃과 탈퇴(3-J P-110)가 함께 쓴다. */
export function useForget() {
  const queries = useQueryClient();
  const navigate = useNavigate();
  return () => {
    queries.removeQueries({ queryKey: ["me"] });
    queries.removeQueries({ queryKey: ["admin"] });
    queries.removeQueries({ queryKey: ["boards"] }); // 게시판·글은 요청자마다 다르다(BQ2) — 앞 사람이 본 비공개 게시판·비밀글 제목이 남지 않게
    queries.removeQueries({ queryKey: ["shop"] }); // 쇼핑몰 장바구니는 요청자마다 다르다 — 앞 사람의 장바구니가 같은 탭에 남지 않게(3-B 5.1)
    queries.resetQueries({ queryKey: ["menus"] }); // 공개 메뉴는 요청자마다 다르다(BQ7) — 떠 있는 메뉴도 다시 읽는다
    navigate("/", { replace: true });
  };
}

/** 로그아웃한 뒤 useForget 으로 정리한다. */
export function useLogout() {
  const forget = useForget();
  return async () => {
    await api.POST("/api/auth/logout");
    forget();
  };
}
