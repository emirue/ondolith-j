import { useQuery } from "@tanstack/react-query";
import { api } from "@/shared/api/client";

/**
 * retryOnMount: false 는 폼 안에 붙는 부품(Turnstile)용이다. 읽기에 실패한 뒤 붙으며 다시 읽으면 그동안 「읽는 중」이 되어,
 * 읽는 중에 폼을 감추는 화면(가입)에서 폼이 사라졌다 다시 그려지기를 되풀이한다.
 */
export function useSite({ retryOnMount = true } = {}) {
  return useQuery({
    retryOnMount,
    queryKey: ["site"],
    queryFn: async () => {
      const { data, response } = await api.GET("/api/site");
      if (!response.ok || !data) throw new Error(`site ${response.status}`);
      return data;
    },
  });
}
