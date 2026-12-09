import type { components } from "@/shared/api/schema";
import { linkHref } from "@/shared/lib/linkHref";

// 공개 목록·보기가 정적으로 싣는다 — 동적 폼(zod)을 가져오지 않는다(2-C 해석 22)

type Def = components["schemas"]["PublicField"];

/** 값 칸에서 자기 키만 읽는다 — {}["constructor"] 는 Object 함수다. */
export const fieldValue = (values: Record<string, unknown> | undefined, key: string): unknown =>
  values != null && Object.hasOwn(values, key) ? values[key] : undefined;

/** 값이 있는 정의만, 정의 순서로(목록·보기). */
export function filledFields(defs: Def[] | undefined, values: Record<string, unknown> | undefined): [Def, unknown][] {
  return (defs ?? []).flatMap((d): [Def, unknown][] => {
    const v = fieldValue(values, d.key ?? "");
    return v == null || v === "" || (Array.isArray(v) && v.length === 0) ? [] : [[d, v]];
  });
}

/**
 * 필드 값 하나를 글자로만 그린다(스펙 4.4, R2-11). 선언된 타입이 아니라 값의 모양으로 가른다 — 타입이 바뀐 뒤의 옛 값이 남아 있다(해석 13).
 * url 타입의 문자열은 linkHref 가 통과시킨 것만 링크다. 서버도 거르지만 text 였던 필드를 url 로 바꾸면 거르지 않은 옛 값이 온다.
 * 날짜는 글자 그대로 — Date 로 바꾸면 음수 시간대에서 하루 앞이 된다.
 */
export function CustomFieldValue({ type, value }: { type?: string; value: unknown }) {
  if (typeof value === "string") {
    const href = type === "url" ? linkHref(value) : null;
    return href ? <a href={href} className="underline">{value}</a> : value;
  }
  if (typeof value === "number") return String(value);
  if (typeof value === "boolean") return value ? "예" : "아니요";
  if (Array.isArray(value) && value.every((x) => typeof x === "string" || typeof x === "number")) return value.join(", ");
  return null;
}
