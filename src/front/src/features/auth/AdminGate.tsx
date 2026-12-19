import { useQuery } from "@tanstack/react-query";
import { Navigate, Route, Routes, useLocation } from "react-router";
import { AdminLayout, adminRoutes, adminSite } from "@/features/admin/AdminLayout";
import { useSite } from "@/features/home/useSite";
import { api } from "@/shared/api/client";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { NotFound } from "@/shared/ui/NotFound";

/**
 * `/admin/*` 아래 전부. App 이 lazy 로 가져와 관리 화면·편집기가 공개 묶음에 들지 않는다(1-C2 스펙 8절).
 * 없는 하위 주소는 분할 전처럼 문을 거치지 않고 「찾을 수 없습니다」. 쇼핑몰 화면의 라우트는 사이트 유형을 읽은 뒤 shop 일 때만 만든다 — 읽는 동안은 그리지 않고, 실패는 shop 이 아니다(3-A1 스펙 5.3).
 * 주문 화면 둘은 order_view 일 때(3-F PF-27 — cms + 주문 있음 포함).
 */
export default function AdminTree() {
  const site = useSite();
  if (site.isPending) return null;
  return (
    <Routes>
      <Route element={<AdminGate />}>{adminRoutes(adminSite(site.data))}</Route>
      <Route path="*" element={<NotFound />} />
    </Routes>
  );
}

/** /admin — 관리자 트리의 문(1-A). 막는 것은 서버의 GET /api/admin 이고, 여기서는 그 결과로 화면을 고른다. 통과하면 관리자 셸(1-B1). */
export function AdminGate() {
  const location = useLocation();
  const admin = useQuery({
    queryKey: ["admin"],
    // 창 초점·재연결로 다시 묻지 않는다 — 200 이 아니면 트리를 내려 쓰던 글이 사라진다(1-C2 최종 검토 I-1). 서버가 요청마다 권한을 본다
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    queryFn: async () => (await api.GET("/api/admin")).response.status,
  });
  if (admin.isPending) return null;
  if (admin.data === 401) return <Navigate to={`/login?next=${encodeURIComponent(location.pathname + location.search)}`} replace />;
  if (admin.data === 403) return <Message title="권한이 없습니다" />;
  if (admin.data === 429) return <Message title="요청이 많습니다. 잠시 뒤 다시 시도하세요" />; // 같은 IP 의 관리자 API 분당 한도(deploy.md 6절)
  if (admin.data !== 200) return <Message title="관리자 화면을 불러오지 못했습니다" />;
  return <AdminLayout />;
}

function Message({ title }: { title: string }) {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  return (
    <main className="mx-auto max-w-lg p-6">
      <h1 ref={heading} tabIndex={-1} className="text-2xl font-semibold outline-none">{title}</h1>
    </main>
  );
}
