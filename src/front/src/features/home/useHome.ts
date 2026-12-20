import { useQuery } from "@tanstack/react-query";
import { api } from "@/shared/api/client";

/** GET /api/home — 홈 구성(홈 스펙 3절). 홈 화면과 사이트 설정의 「홈 페이지 주소」 처음 값이 같이 읽는다. */
export function useHome() {
  return useQuery({
    queryKey: ["home"],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/home");
      if (!response.ok || !data) throw new Error(`home ${response.status}`);
      return data;
    },
  });
}
