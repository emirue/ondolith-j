import type { RefObject } from "react";
import type { components } from "@/shared/api/schema";

type S = components["schemas"];

/** 서버의 숨은 칸 이름. 생성 타입의 네 입력에 모두 있어야 한다 — 서버가 이름을 바꾸면 typecheck 가 깨진다. */
export const HONEYPOT = "website-url" satisfies keyof S["SignupInput"] & keyof S["ForgotInput"] & keyof S["PostInput"] & keyof S["CommentInput"];

/** 채워졌을 때만 본문에 싣는다 — 사람의 제출 본문은 그대로다(서버는 없는 칸과 빈 칸을 같게 본다). */
export const trapped = (input: RefObject<HTMLInputElement | null>) => {
  const value = input.current?.value;
  return value ? { [HONEYPOT]: value } : {};
};

/**
 * 공개 폼의 숨은 칸(FR-216, 6-C — 원문 partials/spam.html). 사람은 보지 못하고(화면 밖) 탭으로 닿지 않으며(tabIndex -1) 보조기기가 읽지 않으니(aria-hidden)
 * 비어 온다. 채워 오면 서버가 저장하지 않는다. display:none 이 아니라 화면 밖으로 민다 — 숨긴 칸을 건너뛰는 프로그램이 있다.
 * 위치는 style 속성이 아니라 클래스다(CSP style-src-attr 'none'). 자동 완성은 autoComplete="off" 로 끈다.
 */
export function Honeypot({ inputRef }: { inputRef: RefObject<HTMLInputElement | null> }) {
  return (
    <div aria-hidden="true" className="absolute -left-[10000px] h-px w-px overflow-hidden">
      <label>
        이 칸은 비워 두세요 <input ref={inputRef} type="text" name={HONEYPOT} tabIndex={-1} autoComplete="off" />
      </label>
    </div>
  );
}
