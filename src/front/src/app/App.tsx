import { useQuery } from "@tanstack/react-query";
import { lazy, Suspense, useCallback, useState } from "react";
import { Route, Routes } from "react-router";
import { fetchHealth } from "@/shared/api/health";
import { UserMenu } from "@/features/auth/UserMenu";
import { BoardListPage } from "@/features/boards/BoardListPage";
import { PostView } from "@/features/boards/PostView";
import { SearchPage } from "@/features/boards/SearchPage";
import { HomePage } from "@/features/home/HomePage";
import { WaitingScreen } from "@/features/install/WaitingScreen";
import { PageView } from "@/features/page/PageView";
import { PublicErrorBoundary } from "@/features/site/PublicErrorBoundary";
import { PublicShell } from "@/features/site/PublicShell";
import { ShopRoute } from "@/features/site/ShopRoute";
import { useAnalytics } from "@/features/site/useAnalytics";
import { LoadFailed } from "@/shared/ui/LoadFailed";
import { NoticeProvider } from "@/shared/ui/notice";
import { NotFound } from "@/shared/ui/NotFound";

type Screen = "install" | "waiting" | "home";

// 관리자 트리는 따로 받는다 — 방문자 묶음에 편집기가 없게(1-C2 스펙 8절). 배포 뒤 옛 chunk 가 404 면 오류 경계 대신 대체 화면
const AdminTree = lazy(() => import("@/features/auth/AdminGate").catch(() => ({ default: () => <LoadFailed name="관리자" /> })));

// 설치·로그인 화면도 따로 받는다 — 공개 묶음이 500 kB 경고를 넘지 않게(1-C2 Task 7 Ruling, 1-C4 스펙 8.2). 실패하면 같은 대체 화면(스펙 8.3)
const InstallPage = lazy(() =>
  import("@/features/install/InstallPage").then((m) => ({ default: m.InstallPage })).catch(() => ({ default: () => <LoadFailed name="설치" /> })),
);
const LoginPage = lazy(() =>
  import("@/features/auth/LoginPage").then((m) => ({ default: m.LoginPage })).catch(() => ({ default: () => <LoadFailed name="로그인" /> })),
);
const MePage = lazy(() =>
  import("@/features/auth/MePage").then((m) => ({ default: m.MePage })).catch(() => ({ default: () => <LoadFailed name="내 정보" /> })),
);

const MePasswordPage = lazy(() =>
  import("@/features/auth/MePasswordPage").then((m) => ({ default: m.MePasswordPage })).catch(() => ({ default: () => <LoadFailed name="비밀번호 변경" /> })),
);

const MeConnectionsPage = lazy(() =>
  import("@/features/auth/MeConnectionsPage").then((m) => ({ default: m.MeConnectionsPage })).catch(() => ({ default: () => <LoadFailed name="소셜 연결" /> })),
);

const MeDeletePage = lazy(() =>
  import("@/features/auth/MeDeletePage").then((m) => ({ default: m.MeDeletePage })).catch(() => ({ default: () => <LoadFailed name="회원 탈퇴" /> })),
);

const PasswordNewPage = lazy(() =>
  import("@/features/account/PasswordNewPage").then((m) => ({ default: m.PasswordNewPage })).catch(() => ({ default: () => <LoadFailed name="새 비밀번호" /> })),
);

const PasswordResetPage = lazy(() =>
  import("@/features/account/PasswordResetPage").then((m) => ({ default: m.PasswordResetPage })).catch(() => ({ default: () => <LoadFailed name="비밀번호 찾기" /> })),
);

const VerifyPage = lazy(() =>
  import("@/features/account/VerifyPage").then((m) => ({ default: m.VerifyPage })).catch(() => ({ default: () => <LoadFailed name="이메일 확인" /> })),
);

const SignupPage = lazy(() =>
  import("@/features/account/SignupPage").then((m) => ({ default: m.SignupPage })).catch(() => ({ default: () => <LoadFailed name="회원가입" /> })),
);

// 글쓰기·수정은 따로 받는다 — 편집기(Tiptap)가 공개 묶음에 들지 않게(4.3-12, 해석 25). 실패하면 같은 대체 화면
const PostEditPage = lazy(() =>
  import("@/features/boards/PostEditPage").then((m) => ({ default: m.PostEditPage })).catch(() => ({ default: () => <LoadFailed name="글쓰기" /> })),
);

/**
 * 첫 진입에서 health 로 화면을 고른다: install → 설치, running → 홈, 응답 없음(전환 중) → 대기.
 * 프런트 분기는 편의다. 막는 것은 API 다.
 */
export function App() {
  const [next, setNext] = useState<Screen | null>(null);
  const first = useQuery({ queryKey: ["health", "first"], queryFn: fetchHealth, retry: false, enabled: next === null });
  const toWaiting = useCallback(() => setNext("waiting"), []);
  const toHome = useCallback(() => setNext("home"), []);
  const screen: Screen | null =
    next ?? (first.isError ? "waiting" : first.data ? (first.data.state === "running" ? "home" : "install") : null);
  if (screen === "install") return <Suspense fallback={null}><InstallPage onSubmitted={toWaiting} /></Suspense>;
  if (screen === "waiting") return <WaitingScreen onRunning={toHome} />;
  if (screen === "home") return <Running />;
  return null;
}

/** 운영 상태의 화면. 주소로 고른다(1-A 스펙 7절). 저장 알림 칸은 머리글보다 위(FR-724). 공개 화면만 사이트 메뉴·바닥글 셸 안이다(1-C4 스펙 7.1). */
function Running() {
  // GA4(6-G): 측정 ID 가 있고 공개 화면일 때만 싣는다. 관리자·내 정보·계정 토큰 화면은 훅이 거른다
  useAnalytics();
  return (
    <NoticeProvider>
      <Routes>
        <Route path="/admin/*" element={<><header className="flex justify-end p-4"><UserMenu /></header><Suspense fallback={null}><AdminTree /></Suspense></>} />
        <Route element={<PublicErrorBoundary><PublicShell /></PublicErrorBoundary>}>
          <Route path="/" element={<HomePage />} />
          <Route path="/login" element={<Suspense fallback={null}><LoginPage /></Suspense>} />
          <Route path="/password/reset" element={<Suspense fallback={null}><PasswordResetPage /></Suspense>} />
          <Route path="/password/new" element={<Suspense fallback={null}><PasswordNewPage /></Suspense>} />
          <Route path="/signup" element={<Suspense fallback={null}><SignupPage /></Suspense>} />
          <Route path="/verify" element={<Suspense fallback={null}><VerifyPage /></Suspense>} />
          <Route path="/me" element={<Suspense fallback={null}><MePage /></Suspense>} />
          <Route path="/me/password" element={<Suspense fallback={null}><MePasswordPage /></Suspense>} />
          <Route path="/me/delete" element={<Suspense fallback={null}><MeDeletePage /></Suspense>} />
          <Route path="/me/connections" element={<Suspense fallback={null}><MeConnectionsPage /></Suspense>} />
          <Route path="/board/:slug" element={<BoardListPage />} />
          <Route path="/board/:slug/write" element={<Suspense fallback={null}><PostEditPage /></Suspense>} />
          <Route path="/board/:slug/:id" element={<PostView />} />
          <Route path="/board/:slug/:id/edit" element={<Suspense fallback={null}><PostEditPage /></Suspense>} />
          <Route path="/search" element={<SearchPage />} />
          {/* 쇼핑몰은 문이 사이트 유형을 본 뒤에만 chunk 를 받는다(3-B 5.1). 정적 마디라 /:slug 보다 앞선다 */}
          <Route path="/shop" element={<ShopRoute screen="list" />} />
          <Route path="/shop/c/:slug" element={<ShopRoute screen="category" />} />
          <Route path="/shop/p/:slug" element={<ShopRoute screen="product" />} />
          <Route path="/cart" element={<ShopRoute screen="cart" />} />
          <Route path="/checkout" element={<ShopRoute screen="checkout" />} />
          <Route path="/checkout/success" element={<ShopRoute screen="paySuccess" />} />
          <Route path="/checkout/fail" element={<ShopRoute screen="payFail" />} />
          {/* 교환 차액 결제(P-514)의 결과도 같은 화면이다 — 화면이 주소로 갈린다(3-H2b 계획 해석 9) */}
          <Route path="/exchange/success" element={<ShopRoute screen="paySuccess" />} />
          <Route path="/exchange/fail" element={<ShopRoute screen="payFail" />} />
          <Route path="/shop/terms/:id" element={<ShopRoute screen="terms" />} />
          <Route path="/orders" element={<ShopRoute screen="orders" />} />
          <Route path="/orders/guest" element={<ShopRoute screen="guest" />} />
          <Route path="/orders/:orderNo" element={<ShopRoute screen="order" />} />
          <Route path="/orders/:orderNo/receipt" element={<ShopRoute screen="receipt" />} />
          <Route path="/:slug" element={<PageView />} />
          <Route path="*" element={<NotFound />} />
        </Route>
      </Routes>
    </NoticeProvider>
  );
}
