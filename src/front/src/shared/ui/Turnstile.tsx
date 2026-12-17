import { useEffect, useRef, useState, type RefObject } from "react";
import { useSite } from "@/features/home/useSite";
import type { components } from "@/shared/api/schema";

type S = components["schemas"];

/** 서버의 토큰 칸 이름(Cloudflare 위젯이 폼에 넣는 이름). 생성 타입의 네 입력에 모두 있어야 한다 — 서버가 이름을 바꾸면 typecheck 가 깨진다. */
export const TURNSTILE = "cf-turnstile-response" satisfies keyof S["SignupInput"] & keyof S["ForgotInput"] & keyof S["PostInput"] & keyof S["CommentInput"];

/** 명시 렌더 주소(Cloudflare client-side-rendering 문서). 프록시·캐시하지 말라는 안내대로 그 주소에서 바로 받는다. CSP 는 vite.config.ts 가 연다. */
const SCRIPT = "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit";

type Widget = { render(el: HTMLElement, options: Record<string, unknown>): string | undefined; reset(id: string): void; remove(id: string): void };

declare global {
  interface Window {
    turnstile?: Widget;
  }
}

/** 폼이 쥐는 손잡이 — 받은 토큰과 새로 고치기. */
export type Human = { token: string | null; reset(): void };

/** 토큰이 있을 때만 본문에 싣는다 — 꺼져 있으면 본문이 그대로다. */
export const verified = (human: RefObject<Human | null>) => {
  const token = human.current?.token;
  return token ? { [TURNSTILE]: token } : {};
};

/** 스크립트는 한 벌만 싣는다. 상태는 문서(script 요소)와 window.turnstile 에만 둔다. 못 받으면 요소를 지워 다음 마운트가 다시 받는다. */
function load(): Promise<Widget> {
  return new Promise((resolve, reject) => {
    if (window.turnstile) return resolve(window.turnstile);
    let s = document.querySelector<HTMLScriptElement>(`script[src="${SCRIPT}"]`);
    if (!s) {
      s = document.createElement("script");
      s.src = SCRIPT;
      s.async = true;
      document.head.append(s);
    }
    const el = s;
    el.addEventListener("load", () => (window.turnstile ? resolve(window.turnstile) : reject(new Error("turnstile"))), { once: true });
    el.addEventListener("error", () => {
      el.remove();
      reject(new Error("turnstile"));
    }, { once: true });
  });
}

/**
 * 공개 폼의 Cloudflare Turnstile(FR-216, 6-G — 원문 partials/spam.html). 사이트 키가 있을 때만(서버가 두 키가 다 있을 때만 낸다) 스크립트를 싣고 위젯을 그린다 —
 * 없으면 아무것도 그리지 않고 바깥 요청도 없다. 토큰은 5분·1회용이라 폼은 보낼 때마다 handle.reset() 으로 새로 고친다. 만료는 위젯이 스스로 고친다.
 */
export function Turnstile({ handle }: { handle: RefObject<Human | null> }) {
  const siteKey = useSite({ retryOnMount: false }).data?.turnstile_site_key;
  const box = useRef<HTMLDivElement>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    const el = box.current;
    if (!siteKey || !el) return;
    let gone = false;
    let id: string | undefined;
    const human: Human = {
      token: null,
      reset: () => {
        human.token = null;
        if (id !== undefined) window.turnstile?.reset(id);
      },
    };
    handle.current = human;
    const clear = () => {
      human.token = null;
    };
    load().then(
      (t) => {
        if (gone) return;
        id = t.render(el, { sitekey: siteKey, callback: (token: string) => (human.token = token), "expired-callback": clear, "error-callback": clear });
      },
      () => !gone && setFailed(true),
    );
    return () => {
      gone = true;
      if (id !== undefined) window.turnstile?.remove(id);
      if (handle.current === human) handle.current = null;
    };
  }, [siteKey, handle]);

  if (!siteKey) return null;
  return (
    <>
      <div ref={box} />
      {failed && <p role="alert" className="text-sm text-destructive">자동 입력 방지 확인을 불러오지 못했습니다. 새로 고친 뒤 다시 시도하세요.</p>}
    </>
  );
}
