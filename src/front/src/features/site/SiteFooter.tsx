import { Fragment } from "react";
import { BUSINESS, type BusinessKey } from "@/shared/lib/business";
import { headerOf } from "./SiteHeader";

/** 공개 화면 바닥글(표시만). 정렬은 머리글을 따른다(1-D 스펙 6.5). 사업자 정보는 값이 있는 칸만 글자로 그린다 — 이메일·전화도 링크가 아니다(3-A1 스펙 5.2). */
export function SiteFooter({ name, layout, business }: { name?: string; layout?: string; business?: Partial<Record<BusinessKey, string>> }) {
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
    </footer>
  );
}
