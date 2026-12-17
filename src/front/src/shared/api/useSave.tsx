import { useEffect, useRef, useState } from "react";
import { Link, useLocation } from "react-router";
import { api } from "@/shared/api/client";
import { useNotice } from "@/shared/ui/notice";

export type SaveFailure = { message: string; login?: string };

/** 재인증 403 의 Problem type. 서버의 다른 403(권한 없음·CSRF·R 규칙)에는 type 이 없다. */
export const REAUTH_TYPE = "urn:ondolithj:problem:reauth-required";

export type Save<V> = {
  save(values: V): void;
  pending: boolean;
  fieldErrors: Record<string, string>;
  failure: SaveFailure | null;
  done: boolean;
  reauthNeeded: boolean;
  reauthError: string | null;
  reauth(password: string): void;
  cancel(): void;
  /** 앞 시도의 실패·오류 표시를 지운다(다른 입력을 고를 때) */
  reset(): void;
};

type Problem = { type?: unknown; detail?: unknown; errors?: Record<string, string> } | null | undefined;

const FAILURES: Record<number, string> = { 403: "권한이 없습니다", 429: "잠시 뒤 다시 시도하세요" };
/**
 * 서버 detail 은 서버가 만든 문구다. 다만 상수만은 아니다: 422 에는 DB 의 상품명·옵션 라벨(3-C 주문 생성의 살 수 없는 줄)이나 저장소가 돌려준 오류 코드(A-210 연결 확인,
 * 영숫자 64자까지)가 섞인다. React 가 이스케이프해 그린다. 422 는 errors 가 없을 때만(3-C 주문 생성의 살 수 없는 줄·20억). 502 는 바깥(저장소·PG)에 닿지 못한 까닭(6-F2).
 */
const DETAILED = [403, 404, 409, 422, 502];

const isReauth = (status: number, problem: Problem) => status === 403 && problem?.type === REAUTH_TYPE;

/**
 * 상태를 바꾸는 요청의 공용 훅(1-B1 스펙 6절, 1-B2 스펙 9절). 성공 문구는 필수다(W6-45).
 * FR-727: 같은 틱의 두 번째 호출은 다시 그리기 전이라 상태로 막지 못한다 — 동기 잠금(useRef)으로 막는다.
 * useMutation 을 쓰지 않는다 — 변경 캐시가 보낸 값(variables)을 남겨, 비밀번호 칸이 있는 폼과 재인증 비밀번호가 캐시에 남는다.
 * 확인 단추(ConfirmButton) 하나에 useSave 하나를 쓴다 — 재인증 상태·실패를 단추마다 보이므로, 나눠 쓰면 모든 단추의 대화상자·알림이 함께 뜬다.
 * ponytail: 65초 시한이 없다 — 앞 요청이 끝나지 않으면 풀리지 않는다. 응답 없는 요청이 실제로 보이면 시한을 넣는다.
 */
export function useSave<V, R = unknown>(o: {
  send: (values: V) => Promise<{ response: Response; data?: R; error?: unknown }>;
  /** 응답 값으로 만들 수도 있다(A-210 옮기기의 옮긴·남은 수) */
  success: string | ((data: R | undefined) => string);
  /** 이 훅만 서버 detail 을 더 보이는 상태. 500 은 보통 보이지 않는다 — A-210 옮기기의 500 은 서버가 만든 개수·할 일 문구다 */
  detailed?: number[];
  onSuccess?: (data: R | undefined) => void;
  noticePath?: (data: R | undefined) => string;
  focus?: (field: string) => void;
  /** 연결 실패(send 가 던짐) 문구. 없으면 「저장하지 못했습니다」 */
  offline?: string;
  /** 회원 화면은 관리자 권한 없이 같은 창을 여는 회원 재인증을 쓴다 */
  reauthPath?: "/api/admin/reauth" | "/api/me/reauth";
}): Save<V> {
  const notice = useNotice();
  const location = useLocation();
  const lock = useRef(false);
  // 재인증 뒤 다시 보낼 값. 메모리에만 둔다
  const kept = useRef<{ values: V } | null>(null);
  const [pending, setPending] = useState(false);
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [failure, setFailure] = useState<SaveFailure | null>(null);
  const [done, setDone] = useState(false);
  const [reauthNeeded, setReauthNeeded] = useState(false);
  const [reauthError, setReauthError] = useState<string | null>(null);

  // M-1: 그린 뒤에 옮긴다 — 칸에 aria-describedby 가 붙은 다음이라야 오류를 읽는다
  useEffect(() => {
    const first = Object.keys(fieldErrors)[0];
    if (first) o.focus?.(first);
  }, [fieldErrors]);

  const fail = (status: number, problem: Problem, offline?: string) => {
    kept.current = null;
    setReauthNeeded(false);
    if (status === 401) {
      // 자동으로 옮기지 않는다 — 입력이 남는다
      setFailure({ message: "로그인이 끝났습니다", login: `/login?next=${encodeURIComponent(location.pathname + location.search)}` });
    } else {
      const detail = (DETAILED.includes(status) || o.detailed?.includes(status)) && typeof problem?.detail === "string" ? problem.detail : null;
      setFailure({ message: detail || FAILURES[status] || offline || "저장하지 못했습니다" });
    }
  };

  const send = (values: V) =>
    // send 가 동기로 던져도 거절로 받는다 — 아니면 잠금이 풀리지 않는다
    Promise.resolve()
      .then(() => o.send(values))
      .then(({ response, data, error }) => {
        const problem = error as Problem;
        if (isReauth(response.status, problem)) {
          kept.current = { values };
          setReauthNeeded(true);
          return;
        }
        if (response.ok) {
          kept.current = null;
          setReauthNeeded(false);
          setDone(true);
          notice.show(typeof o.success === "string" ? o.success : o.success(data), o.noticePath?.(data));
          o.onSuccess?.(data);
        } else if (response.status === 422 && problem?.errors) {
          kept.current = null;
          setReauthNeeded(false);
          // M-2: 422 는 role="alert" 를 띄우지 않는다 — 초점이 간 칸의 aria-describedby 가 읽는다
          setFieldErrors(problem.errors);
        } else {
          fail(response.status, problem);
        }
      })
      .catch(() => fail(0, null, o.offline));

  const run = (job: () => Promise<void>) => {
    if (lock.current) return;
    lock.current = true;
    setPending(true);
    job().finally(() => {
      lock.current = false;
      setPending(false);
    });
  };

  const save = (values: V) =>
    run(() => {
      notice.clear();
      setFailure(null);
      setFieldErrors({});
      setDone(false);
      setReauthError(null);
      return send(values);
    });

  // 비밀번호는 인자로만 지나간다 — 상태·ref·캐시에 두지 않는다
  const reauth = (password: string) => {
    const k = kept.current;
    if (!k) return;
    run(() => {
      setReauthError(null);
      return api
        .POST(o.reauthPath ?? "/api/admin/reauth", { body: { password } })
        .then(({ response, error }) => {
          const problem = error as Problem;
          // 사용자가 누를 때만 여기 온다 — 다시 보낸 요청이 또 재인증 403 이면 다시 묻고 멈춘다
          if (response.ok) return send(k.values);
          if (isReauth(response.status, problem)) setReauthError("비밀번호가 맞지 않습니다");
          else if (response.status === 429) setReauthError(FAILURES[429]);
          else fail(response.status, problem);
        })
        .catch(() => fail(0, null));
    });
  };

  const cancel = () => {
    kept.current = null;
    setReauthNeeded(false);
    setReauthError(null);
  };

  const reset = () => {
    setFailure(null);
    setFieldErrors({});
  };

  return { save, pending, fieldErrors, failure, done, reauthNeeded, reauthError, reauth, cancel, reset };
}

/**
 * 저장 실패 알림. 401 이면 지금 주소로 돌아오는 로그인 링크를 새 탭으로 연다 — 이 탭의 입력이 남아 로그인한 뒤 다시 저장한다(1-C2 최종 검토 I-4).
 * focus 는 공개 계정 화면이 켠다 — 관리자 화면은 초점을 옮기지 않는다.
 * 새 로그인의 세션·CSRF 쿠키는 탭이 함께 쓰고, 클라이언트는 보낼 때마다 쿠키를 다시 읽는다(client.ts).
 */
export function SaveAlert({ failure, focus }: { failure: SaveFailure | null; focus?: boolean }) {
  const ref = useRef<HTMLParagraphElement>(null);
  // 공개 계정 화면: 실패가 생길 때마다(같은 문구여도 새 객체) 알림으로 초점을 옮긴다(스펙 10.2)
  useEffect(() => {
    if (focus && failure) ref.current?.focus();
  }, [failure, focus]);
  if (!failure) return null;
  return (
    <p ref={ref} tabIndex={focus ? -1 : undefined} role="alert" className="my-4 rounded-md border border-destructive p-3 text-sm text-destructive">
      {failure.message}
      {failure.login && (
        <>
          {" "}
          <Link to={failure.login} target="_blank" rel="noopener noreferrer" className="underline">다시 로그인</Link>(새 탭). 로그인한 뒤 다시 저장하세요
        </>
      )}
    </p>
  );
}
