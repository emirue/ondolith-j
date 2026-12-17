import DOMPurify from "dompurify";
import { useLayoutEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { type Block, MapBlock, readBlock } from "./KakaoMap";

// 1-C1 스펙 8.1 의 설정 그대로. 엄격한 꼴(img 경로·링크 꼴)은 서버 몫이고, 이 겹은 스크립트가 돌 자리만 없앤다.
// 6-H 지도 블록: div 와 data-* 다섯을 이름으로 하나씩 연다(ALLOW_DATA_ATTR 는 false 그대로). ALLOWED_ATTR 는 태그를 가리지 않으므로
// 지도로 그리는 것은 MapBlock 이 div[data-map="kakao"] 만 고르고 값을 다시 본다. 다섯은 주소가 아니라 ALLOWED_URI_REGEXP 검사에서 뺀다
const MAP_ATTR = ["data-map", "data-lat", "data-lng", "data-zoom", "data-label"];
const CONFIG = {
  ALLOWED_TAGS: ["p", "br", "strong", "em", "h2", "h3", "ul", "ol", "li", "blockquote", "a", "img", "div"],
  ALLOWED_ATTR: ["href", "src", "alt", "start", ...MAP_ATTR],
  ALLOWED_URI_REGEXP: /^(?:https?:\/\/|\/(?![\/\\]))/i,
  ADD_URI_SAFE_ATTR: ["start", ...MAP_ATTR],
  ALLOW_DATA_ATTR: false,
  ALLOW_ARIA_ATTR: false,
};

// ponytail: 본문 안 내부 링크는 일반 <a> 라 누르면 문서를 다시 불러온다. SPA 이동이 필요하면 여기서 클릭을 가로챈다
export function RichHtml({ html }: { html: string }) {
  const root = useRef<HTMLDivElement>(null);
  // 지도 블록(6-H)은 정화한 본문 안의 그 자리(빈 div)에 포털로 그린다 — 본문 HTML 은 다시 쓰지 않는다
  const [blocks, setBlocks] = useState<[HTMLElement, Block][]>([]);
  useLayoutEffect(() => {
    setBlocks([...root.current!.querySelectorAll<HTMLElement>("div[data-map]")].flatMap((el) => {
      const b = readBlock(el);
      return b ? [[el, b] as [HTMLElement, Block]] : [];
    }));
  }, [html]);
  return (
    <>
      {/* 서버가 저장·내보낼 때 허용 목록으로 정화한 본문(1-C1 스펙 3절). 브라우저 파서로 한 번 더 거른다 */}
      <div ref={root} className="rich" dangerouslySetInnerHTML={{ __html: useMemo(() => DOMPurify.sanitize(html, CONFIG), [html]) }} />
      {blocks.map(([el, b], i) => createPortal(<MapBlock block={b} />, el, String(i)))}
    </>
  );
}
