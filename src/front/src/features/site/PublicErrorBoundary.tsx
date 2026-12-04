import { Component, type ErrorInfo, type ReactNode } from "react";
import { useLocation } from "react-router";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";

// 고정 문구만 — 요청 주소·오류 메시지를 되비추지 않는다(NFR-210)
function Fallback() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  return (
    <main className="mx-auto max-w-lg p-6">
      <h1 ref={heading} tabIndex={-1} className="text-2xl font-semibold outline-none">화면을 표시하지 못했습니다. 새로 고침하세요</h1>
    </main>
  );
}

class Boundary extends Component<{ resetKey: string; children: ReactNode }, { failed: boolean }> {
  state = { failed: false };

  static getDerivedStateFromError() {
    return { failed: true };
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error("공개 화면 렌더 오류", error, info.componentStack);
  }

  componentDidUpdate(prev: { resetKey: string }) {
    if (this.state.failed && prev.resetKey !== this.props.resetKey) this.setState({ failed: false });
  }

  render() {
    return this.state.failed ? <Fallback /> : this.props.children;
  }
}

/**
 * 공개 라우트 묶음의 렌더 오류 경계(1-D 스펙 6.6). PublicShell 을 감싸므로 던지면 셸이 사라져 테마도 되돌려진다.
 * 주소가 바뀌면 다시 시도한다. 관리자·설치·대기 화면에는 두지 않는다(각자의 대체 화면이 있다).
 */
export function PublicErrorBoundary({ children }: { children: ReactNode }) {
  return <Boundary resetKey={useLocation().key}>{children}</Boundary>;
}
