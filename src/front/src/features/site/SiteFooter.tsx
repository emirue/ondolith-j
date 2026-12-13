import { Fragment } from "react";
import { Link } from "react-router";
import { BUSINESS, type BusinessKey } from "@/shared/lib/business";
import { headerOf } from "./SiteHeader";

/**
 * 공개 화면 바닥글(표시만). 정렬은 머리글을 따른다(1-D 스펙 6.5). 사업자 정보는 값이 있는 칸만 글자로 그린다 — 이메일·전화도 링크가 아니다(3-A1 스펙 5.2).
 * shop 이면 「비회원 주문 조회」 한 줄(3-F PF-26) — cms 에는 커머스 흔적이 없다.
 */
export function SiteFooter({ name, layout, business, shop = false }: { name?: string; layout?: string; business?: Partial<Record<BusinessKey, string>>; shop?: boolean }) {
  const filled = BUSINESS.filter((f) => business?.[f.key]);
  return (
    <footer className={`site-footer ${headerOf(layout).footer}`}>
      {name && <p>{name}</p>}
      {filled.length > 0 && (
        <dl className="site-business break-words">
          {filled.map((f) => (
            <Fragment key={f.key}>
              <dt>{f.label}</dt>
              <dd>{business?.[f.key]}</dd>
            </Fragment>
          ))}
        </dl>
      )}
      {shop && <Link to="/orders/guest" className="underline">비회원 주문 조회</Link>}
    </footer>
  );
}
