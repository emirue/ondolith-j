import { useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { stripSiteName } from "@/shared/lib/siteName";
import { Button } from "@/shared/ui/button";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type ProductDetail = components["schemas"]["ProductDetail"];
type OptionsInput = components["schemas"]["OptionsInput"];

/** 서버 Options.MAX_GROUPS 와 같은 값·문구 */
const MAX_GROUPS = 3;
const TOO_MANY = "옵션 그룹은 3개까지입니다";

/**
 * 옵션 칸(A-503 앞 절반). 그룹은 목록 통째로 보낸다 — 조합은 서버가 값의 곱으로 만든다(A2-2).
 * 값은 줄 단위다. 쉼표로 가르지 않는다(값에 쉼표가 들 수 있다). 빈 줄은 보내지 않고 앞뒤 공백은 뗀다(서버도 뗀다).
 * 그룹 수·값 수·중복·곱은 서버가 판정한다 — 422 errors.options 는 칸 위에 보인다.
 */
export function ProductOptions({ product }: { product: ProductDetail }) {
  const queries = useQueryClient();
  const manage = useMe().data?.can?.["product.manage"] === true;
  const [groups, setGroups] = useState(() => (product.options ?? []).map((g) => ({ name: g.name ?? "", values: (g.values ?? []).join("\n") })));
  const body: OptionsInput = { options: groups.map((g) => ({ name: g.name, values: g.values.split("\n").map(stripSiteName).filter((v) => v !== "") })) };
  const save = useSave({
    send: (b: OptionsInput) => api.POST("/api/admin/shop/products/{id}/options", { params: { path: { id: product.id ?? "" } }, body: b }),
    success: "옵션을 저장했습니다",
    onSuccess: () => void queries.invalidateQueries({ queryKey: ["admin", "shop", "product", product.id] }),
  });
  const error = save.fieldErrors.options;
  const set = (i: number, key: "name" | "values", value: string) => setGroups(groups.map((g, j) => (j === i ? { ...g, [key]: value } : g)));
  const full = groups.length >= MAX_GROUPS;
  return (
    <section aria-labelledby="options-heading" className="mb-8">
      <h3 id="options-heading" className="mb-2 text-lg font-semibold">옵션</h3>
      {error && <p id="options-error" className="mb-2 text-sm text-destructive">{error}</p>}
      <fieldset disabled={!manage} className="max-w-2xl space-y-4" {...(error ? { "aria-describedby": "options-error" } : {})}>
        <legend className="sr-only">옵션 그룹</legend>
        {groups.map((g, i) => (
          <div key={i} className="space-y-2 rounded-md border p-3">
            <div className="space-y-1">
              <Label htmlFor={`option-${i}-name`}>그룹 {i + 1} 이름</Label>
              <Input id={`option-${i}-name`} autoComplete="off" value={g.name} onChange={(e) => set(i, "name", e.target.value)} />
            </div>
            <div className="space-y-1">
              <Label htmlFor={`option-${i}-values`}>그룹 {i + 1} 값(한 줄에 값 하나)</Label>
              <textarea id={`option-${i}-values`} rows={3} className="w-full rounded-lg border border-input bg-transparent px-2.5 py-1 text-base md:text-sm" value={g.values} onChange={(e) => set(i, "values", e.target.value)} />
            </div>
            <Button type="button" variant="outline" size="sm" onClick={() => setGroups(groups.filter((_, j) => j !== i))}>그룹 {i + 1} 빼기</Button>
          </div>
        ))}
        <div>
          <Button type="button" variant="outline" disabled={full} aria-describedby={full ? "options-full" : undefined} onClick={() => setGroups([...groups, { name: "", values: "" }])}>
            그룹 더하기
          </Button>
          {full && <p id="options-full" className="mt-1 text-sm">{TOO_MANY}</p>}
        </div>
      </fieldset>
      {manage && (
        <div className="mt-4">
          {/* 422 는 대화를 닫지 않는다(ConfirmButton) — 대화 안에서도 읽히게 한다. 닫으면 칸 위에 남는다 */}
          <ConfirmButton label="옵션 저장" title="옵션을 저장할까요?" description="옵션에서 뺀 값의 조합은 판매를 멈춥니다. 재고는 그 조합에 남습니다. 그룹 이름을 바꾸면 새 조합이 재고 0 으로 생깁니다." ask save={save} values={body}>
            {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
          </ConfirmButton>
        </div>
      )}
    </section>
  );
}
