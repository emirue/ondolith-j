import { z } from "zod";
import type { components } from "@/shared/api/schema";
import { stripSiteName } from "@/shared/lib/siteName";

// 동적 폼만 쓴다(zod) — 목록·보기의 값 표시는 shared/ui/CustomFieldValue 가 이 파일 없이 그린다(공개 묶음, 2-C 해석 22)

export type FieldDef = components["schemas"]["PublicField"];
export type FieldValue = string | boolean | string[];

/** 폼 이름 마디. RHF 이름은 `cf.${slot(i)}`, 요소 id 는 `cf-${i}` — 키를 쓰지 않는다(RHF 가 constructor·prototype 마디를 버리고, 키 secret 은 비밀글 칸 id 와 부딪힌다) */
export const slot = (i: number) => `f${i}`;

const own = (values: Record<string, unknown> | undefined, key: string) => (values != null && Object.hasOwn(values, key) ? values[key] : undefined);
const options = (d: FieldDef) => d.options ?? [];

/** 정의 순번 칸의 처음 값. 지금 타입·선택지와 맞는 값만 채우고 나머지는 빈 칸이다(해석 12). 숫자는 글자로 쥔다. */
export function initialValues(defs: FieldDef[], existing?: Record<string, unknown>): Record<string, FieldValue> {
  return Object.fromEntries(defs.map((d, i) => {
    const v = own(existing, d.key ?? "");
    switch (d.type) {
      case "checkbox":
        return [slot(i), typeof v === "boolean" ? v : false];
      case "multiselect":
        return [slot(i), Array.isArray(v) && v.every((x) => typeof x === "string" && options(d).includes(x)) ? v : []];
      case "number":
        return [slot(i), typeof v === "number" && Number.isFinite(v) ? String(v) : ""];
      case "select":
        return [slot(i), typeof v === "string" && options(d).includes(v) ? v : ""];
      default:
        return [slot(i), typeof v === "string" ? v : ""];
    }
  }));
}

const same = (a: FieldValue | undefined, b: FieldValue | undefined) =>
  Array.isArray(a) && Array.isArray(b) ? a.length === b.length && a.every((x) => b.includes(x)) : a === b;

/**
 * 보낼 값 — 처음 값과 다른 칸만(해석 11). 빈 값(빈 글자·고르지 않음·빈 배열)은 null(값 없음)이고 숫자는 수다.
 * 손대지 않은 칸은 싣지 않아 서버 병합이 옛 값을 남긴다. RHF dirtyFields 대신 처음 값 사본과 견준다(Proxy 구독·체크 묶음의 배열 dirty 를 피한다).
 */
export function toPayload(defs: FieldDef[], values: Record<string, FieldValue>, initial: Record<string, FieldValue>): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  defs.forEach((d, i) => {
    const v = values[slot(i)];
    if (same(v, initial[slot(i)]) || d.key === undefined) return;
    out[d.key] = v === "" || (Array.isArray(v) && v.length === 0) ? null : d.type === "number" ? Number(v) : v;
  });
  return out;
}

// 서버 CustomFields.empty 와 같다 — text·textarea 는 서버가 앞뒤 공백을 뗀 뒤 본다
const empty = (d: FieldDef, v: unknown) =>
  v === undefined || v === false || (Array.isArray(v) && v.length === 0) ||
  (typeof v === "string" && (d.type === "text" || d.type === "textarea" ? stripSiteName(v) : v) === "");

/** 필수와 숫자 꼴만 본다(편의) — 형·선택지·주소·날짜 꼴의 판정은 서버다. 문구는 서버와 같다. */
export function customFieldsSchema(defs: FieldDef[]) {
  return z.object(Object.fromEntries(defs.map((d, i) => [slot(i), z.any().superRefine((v, ctx) => {
    if (empty(d, v)) {
      if (d.required) ctx.addIssue({ code: "custom", message: "입력해 주세요" });
    } else if (d.type === "number" && (String(v).trim() === "" || !Number.isFinite(Number(v)))) {
      ctx.addIssue({ code: "custom", message: "올바른 값이 아닙니다" });
    }
  })])));
}

/** 서버 오류 키 `custom_fields.<key>` 의 정의 순번. 짝이 없으면 null(폼을 연 사이 정의가 바뀌었거나 칸 하나를 가리키지 않는 오류). */
export function errorSlot(defs: FieldDef[], serverKey: string): number | null {
  if (!serverKey.startsWith("custom_fields.")) return null;
  const i = defs.findIndex((d) => d.key === serverKey.slice("custom_fields.".length));
  return i < 0 ? null : i;
}
