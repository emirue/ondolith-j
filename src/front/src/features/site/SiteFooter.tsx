import { headerOf } from "./SiteHeader";

/** 공개 화면 바닥글(표시만). 정렬은 머리글을 따른다(1-D 스펙 6.5). */
export function SiteFooter({ name, layout }: { name?: string; layout?: string }) {
  return <footer className={`site-footer ${headerOf(layout).footer}`}>{name && <p>{name}</p>}</footer>;
}
