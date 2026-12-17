import { useQuery } from "@tanstack/react-query";
import { request } from "@/extension/api";

/** /admin/site/hello — HelloAdmin(GET /api/admin/site/hello)을 읽어 보인다. 쓰기 화면은 코어 저장소의 src/front/src/extension/example/NotesPage.tsx 를 본다. */
export function HelloPage() {
  const hello = useQuery({
    queryKey: ["site", "hello"],
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await request<{ greeting: string }>("get", "/api/admin/site/hello");
      if (!response.ok || !data) throw new Error(String(response.status));
      return data.greeting;
    },
  });
  return (
    <>
      <h2 className="mb-4 text-xl font-semibold">인사말</h2>
      {hello.isError && <p role="alert">인사말을 불러오지 못했습니다</p>}
      {hello.data && <p>{hello.data}</p>}
    </>
  );
}
