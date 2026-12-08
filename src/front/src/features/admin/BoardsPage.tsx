import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";

/**
 * /admin/boards — 게시판 목록(A-304). 쪽은 나누지 않는다(S-28). 글은 숨긴 글·비밀글까지 센 수다. 부여는 그 게시판의 범위 부여 행 수이고, 0 이면 글자로 알린다(색에만 기대지 않는다).
 * 「관리자만」은 관리자 화면 역할로 읽는다 — V13 시드로 editor·operator 도 전역 post.read 를 가진다.
 */
export function BoardsPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const can = useMe().data?.can;
  const boards = useQuery({
    queryKey: ["admin", "boards"],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/boards");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">게시판</h2>
      {can?.["board.manage"] === true && <Link to="/admin/boards/new" className="underline">새 게시판</Link>}
      {boards.isError && <LoadFailure error={boards.error} failed="게시판 목록을 불러오지 못했습니다" />}
      {boards.data && (
        <table aria-label="게시판 목록" className="my-4 w-full text-left text-sm">
          <thead>
            <tr>
              {["이름", "주소", "글", "부여"].map((h) => <th key={h} scope="col">{h}</th>)}
            </tr>
          </thead>
          <tbody>
            {(boards.data.items ?? []).map((b) => (
              <tr key={b.id}>
                <td><Link to={`/admin/boards/${b.id}`} className="underline">{b.name}</Link></td>
                <td>/board/{b.slug}</td>
                <td>{b.post_count}</td>
                <td>{b.grant_count ? b.grant_count : "부여 없음 — 관리자만 봅니다"}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </>
  );
}
