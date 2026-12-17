import { readFileSync } from "node:fs";
import path from "node:path";
import { render } from "@testing-library/react";
import DOMPurify from "dompurify";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { json, mockApi, renderWithQuery } from "@/test-api";
import { frontInvariant, vectors } from "@/test-vectors";
import { RichHtml } from "./RichHtml";

// 지도 블록(6-H)은 사이트 설정(/api/site)의 키를 읽는다 — 여기서는 키 없음
beforeEach(() => {
  mockApi(() => json(200, { name: "s", type: "cms" }));
});

function rich(html: string) {
  return renderWithQuery(<RichHtml html={html} />).container.querySelector(".rich")!;
}

// DOMPurify 가 넣은 그대로 — 지도 블록 안에 그려 넣은 이름·링크(MapBlock)는 뺀다. 서버 출력의 블록은 빈 요소다
function purified(root: Element) {
  const copy = root.cloneNode(true) as Element;
  for (const block of copy.querySelectorAll("div[data-map]")) block.replaceChildren();
  return copy.innerHTML;
}

describe("RichHtml", () => {
  it("img_onerror_와_javascript_링크가_DOM_에_남지_않는다", () => {
    const root = rich('<img src=x onerror=alert(1)><a href="javascript:alert(1)">x</a>');
    expect(root.querySelector("[onerror]")).toBeNull();
    expect(root.innerHTML).not.toContain("javascript:");
    expect(root.textContent).toBe("x");
  });

  it("모든_입력에서_프런트_불변식이_성립한다", () => {
    expect(vectors.length).toBe(118);
    const bad = vectors.flatMap((v) => frontInvariant(rich(v.input)).map((b) => `${v.id}: ${b}`));
    expect(bad).toEqual([]);
  });

  it("서버_출력은_DOMPurify_가_바꾸지_않는다", () => {
    const diff = vectors.filter((v) => purified(rich(v.server)) !== v.server).map((v) => `${v.id}: ${purified(rich(v.server))}`);
    expect(diff).toEqual([]);
  });

  it("서버_허용_목록_밖의_속성은_남지_않는다", () => {
    expect(rich('<p class="c" id="i" title="t" style="color:red" data-x="1" aria-label="l">a</p>').innerHTML).toBe("<p>a</p>");
  });

  it("지도_블록은_이름을_하나씩_허용한_다섯_속성만_남는다", () => {
    const root = rich('<div data-map="kakao" data-lat="1" data-lng="2" data-zoom="3" data-label="a" data-x="1" data-map-key="k" onclick="x" class="c"></div>');
    const block = root.querySelector("div[data-map]")!;
    expect([...block.attributes].map((a) => a.name)).toEqual(["data-map", "data-lat", "data-lng", "data-zoom", "data-label"]);
  });

  it("같은_html_로_다시_그려도_sanitize_는_한_번", () => {
    const spy = vi.spyOn(DOMPurify, "sanitize");
    try {
      const { container, rerender } = render(<RichHtml html="<p>a</p>" />);
      rerender(<RichHtml html="<p>a</p>" />);
      expect(spy).toHaveBeenCalledTimes(1);
      // html 이 바뀌면 다시 거른다 — 빈 의존성([])으로 헛통과하지 않게
      rerender(<RichHtml html="<p>b</p>" />);
      expect(spy).toHaveBeenCalledTimes(2);
      expect(container.querySelector(".rich")!.innerHTML).toBe("<p>b</p>");
    } finally {
      spy.mockRestore();
    }
  });

  it("사유_주석이_있다", () => {
    const src = readFileSync(path.resolve(import.meta.dirname, "RichHtml.tsx"), "utf8");
    expect(src).toContain("서버가 저장·내보낼 때 허용 목록으로 정화한 본문(1-C1 스펙 3절). 브라우저 파서로 한 번 더 거른다");
  });
});
