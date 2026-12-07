// 메일 링크의 토큰(`/password/new#토큰`, `/verify#토큰`)은 React 를 그리기 전에 여기로 옮기고 주소에서 지운다(1-E 스펙 6.13.2, 1-E3 7.9).
// 모듈 변수 둘뿐이다 — 저장소·쿼리 캐시·콘솔에 두지 않는다. 재설정 토큰과 확인 토큰은 다른 표의 것이라 섞지 않는다.
let token: string | null = null;
let verifyToken: string | null = null;

/** main.tsx 가 첫 그리기 전에 부른다. 경로가 정확히 같을 때만 옮기고, 다른 경로·조각 없음은 건드리지 않는다. */
export function captureResetToken(): void {
  if (location.hash.length <= 1) return;
  if (location.pathname === "/password/new") token = location.hash.slice(1);
  else if (location.pathname === "/verify") verifyToken = location.hash.slice(1);
  else return;
  history.replaceState(history.state, "", location.pathname + location.search);
}

/** 읽기만 한다 — 비우는 것은 옮기기 응답 뒤의 clearResetToken 이다(StrictMode 의 효과 두 번째 차례가 같은 값을 봐야 한다). */
export function peekResetToken(): string | null {
  return token;
}

export function clearResetToken(): void {
  token = null;
}

/** 확인 토큰도 읽기만 한다. 204·400 뒤에 비우고 422 에서는 다시 보낼 수 있게 남긴다. */
export function peekVerifyToken(): string | null {
  return verifyToken;
}

export function clearVerifyToken(): void {
  verifyToken = null;
}
