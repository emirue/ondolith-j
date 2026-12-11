import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";

/** lazy chunk 를 받지 못했을 때(배포 뒤 옛 chunk 가 404)의 대체 화면. 오류 경계 대신 lazy 의 catch 가 돌려준다. */
export function LoadFailed({ name }: { name: string }) {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  return (
    <main className="mx-auto max-w-lg p-6">
      <h1 ref={heading} tabIndex={-1} className="text-2xl font-semibold outline-none">{name} 화면을 불러오지 못했습니다. 새로 고침하세요</h1>
    </main>
  );
}
