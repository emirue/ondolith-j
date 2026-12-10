import type { ReactNode } from "react";
import type { UseFormReturn } from "react-hook-form";
import { errorSlot, slot, type FieldDef } from "@/shared/lib/customFields";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

const CHANGED = "게시판 항목이 바뀌었습니다. 새로 고침하세요";
const BOX = "w-full min-w-0 rounded-lg border border-input bg-transparent px-2.5 py-1 text-base md:text-sm aria-invalid:border-destructive";
const WRAP = "min-w-0 [overflow-wrap:anywhere]";

/**
 * 커스텀 필드 칸(스펙 4.4 동적 폼). 타입별 분기는 여기 하나다. 이름·id 는 정의 순번(cf.f<i>·cf-<i>, 해석 10).
 * 오류는 클라이언트(zod) 또는 서버 errors["custom_fields.<key>"]. 칸 하나를 가리키지 않거나 폼에 없는 키의 서버 오류는 머리 줄(#cf-error, 해석 16)이다.
 * changed 는 짝 없는 키의 머리 줄 문구다 — 없으면 게시판 문구(회원 항목 화면은 자기 문구를 넘긴다, 2-G 해석 14).
 */
// form 은 any — 부르는 화면마다 폼 값 형이 다르고 이 부품은 cf 아래만 쓴다
export function CustomFieldsForm({ defs, form, errors, changed = CHANGED }: { defs: FieldDef[]; form: UseFormReturn<any>; errors: Record<string, string>; changed?: string }) {
  const orphan = Object.keys(errors).some((k) => k.startsWith("custom_fields.") && errorSlot(defs, k) === null);
  const head = errors["custom_fields"] ?? (orphan ? changed : undefined);
  const mine = form.formState.errors.cf as Record<string, { message?: string } | undefined> | undefined;
  return (
    <>
      {head && <p id="cf-error" tabIndex={-1} className="text-sm text-destructive outline-none">{head}</p>}
      {defs.map((d, i) => {
        const id = `cf-${i}`;
        const error = mine?.[slot(i)]?.message ?? errors[`custom_fields.${d.key}`];
        const label = `${d.label ?? ""}${d.required ? " (필수)" : ""}`;
        const aria = { "aria-invalid": error ? true : undefined, "aria-describedby": error ? `${id}-error` : undefined };
        const reg = form.register(`cf.${slot(i)}`);
        const labelled = (control: ReactNode) => (
          <>
            <Label htmlFor={id} className={WRAP}>{label}</Label>
            {control}
          </>
        );
        let body: ReactNode;
        switch (d.type) {
          case "textarea":
            body = labelled(<textarea id={id} rows={3} className={BOX} {...aria} {...reg} />);
            break;
          case "select":
            body = labelled(
              <select id={id} className={`h-8 ${BOX}`} {...aria} {...reg}>
                <option value="">선택 안 함</option>
                {(d.options ?? []).map((o) => <option key={o} value={o}>{o}</option>)}
              </select>,
            );
            break;
          case "checkbox":
            body = (
              <div className="flex items-center gap-2">
                <input id={id} type="checkbox" {...aria} {...reg} />
                <Label htmlFor={id} className={WRAP}>{label}</Label>
              </div>
            );
            break;
          case "multiselect":
            // 처음 값이 배열이라 RHF 가 선택지가 하나여도 배열로 모은다
            body = (
              <fieldset id={id} className="min-w-0" {...aria}>
                <legend className={`text-sm font-medium ${WRAP}`}>{label}</legend>
                <div className="flex flex-wrap gap-x-4 gap-y-1">
                  {(d.options ?? []).map((o) => (
                    <label key={o} className={`flex items-center gap-2 text-sm ${WRAP}`}>
                      <input type="checkbox" value={o} {...reg} />
                      {o}
                    </label>
                  ))}
                </div>
              </fieldset>
            );
            break;
          default: {
            const type = d.type === "number" || d.type === "date" || d.type === "url" ? d.type : "text";
            body = labelled(<Input id={id} type={type} autoComplete="off" {...aria} {...reg} />);
          }
        }
        return (
          <div key={i} className="space-y-1">
            {body}
            {error && <p id={`${id}-error`} className={`text-sm text-destructive ${WRAP}`}>{error}</p>}
          </div>
        );
      })}
    </>
  );
}
