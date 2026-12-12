import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { useSave } from "@/shared/api/useSave";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { ConfirmButton } from "@/shared/ui/confirm";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

type TermsInput = components["schemas"]["TermsInput"];

const KEY = ["admin", "shop", "terms"];
const EMPTY = { kind: "", version: "", body: "", at: "", required: false };
// 서버 errors 키의 칸 이름 — 422 는 확인 대화상자를 닫지 않아(ConfirmButton) 대화상자 안에도 보인다
const LABELS: Record<string, string> = { kind: "종류", version: "버전", body: "본문", effective_at: "시행 시각", is_required: "필수" };

/**
 * /admin/shop/terms — 약관 관리(A-207, 3-C 6.5). 추가만 한다 — 고치기·지우기·폐기 단추가 없다(R-11, 폐기는 SQL 로만).
 * 시행 중인 필수 약관이 없으면 경고만 한다(거부하지 않는다). 본문은 글자로만 그린다. 시행 시각을 비우면 서버가 저장 시각(지금)으로 둔다.
 */
export function TermsPage() {
  const heading = useFocusOnMount<HTMLHeadingElement>();
  const queries = useQueryClient();
  const terms = useQuery({
    queryKey: KEY,
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/shop/terms");
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const [draft, setDraft] = useState(EMPTY);
  const set = (key: keyof typeof EMPTY, value: string | boolean) => setDraft({ ...draft, [key]: value });
  // datetime-local 은 지역 시각이다 — ISO(UTC)로 보낸다
  const body: TermsInput = { kind: draft.kind, version: draft.version, body: draft.body, effective_at: draft.at ? new Date(draft.at).toISOString() : null, is_required: draft.required };
  const save = useSave({
    send: (b: TermsInput) => api.POST("/api/admin/shop/terms", { body: b }),
    success: "약관을 추가했습니다",
    onSuccess: () => {
      setDraft(EMPTY);
      void queries.invalidateQueries({ queryKey: KEY });
    },
  });
  const errors = save.fieldErrors;
  const described = (name: string) => (errors[name] ? { "aria-invalid": true as const, "aria-describedby": `${name}-error` } : {});
  const message = (name: string) => errors[name] && <p id={`${name}-error`} className="text-sm text-destructive">{errors[name]}</p>;
  const items = terms.data;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">약관</h2>
      {terms.isError && <LoadFailure error={terms.error} failed="약관을 불러오지 못했습니다" />}
      {items && (
        <>
          {!items.some((t) => t.in_force && t.is_required) && <p className="mb-4 font-semibold">시행 중인 필수 약관이 없습니다. 주문서에 동의 항목이 나오지 않습니다</p>}
          <div className="overflow-x-auto">
            <table aria-label="약관 목록" className="mb-6 w-full text-left text-sm">
              <thead>
                <tr><th>종류</th><th>버전</th><th>시행 시각</th><th>필수</th><th>상태</th><th>본문</th></tr>
              </thead>
              <tbody>
                {items.map((t) => (
                  <tr key={t.id} className="border-t align-top">
                    <td className="[overflow-wrap:anywhere]">{t.kind}</td>
                    <td className="[overflow-wrap:anywhere]">{t.version}</td>
                    <td>{new Date(t.effective_at ?? "").toLocaleString()}</td>
                    <td>{t.is_required ? "필수" : "선택"}</td>
                    <td>{t.retired_at ? "폐기" : t.in_force ? "시행 중" : ""}</td>
                    <td>
                      <details>
                        <summary>본문</summary>
                        <p className="whitespace-pre-line [overflow-wrap:anywhere]">{t.body}</p>
                      </details>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <section aria-labelledby="terms-new" className="max-w-lg space-y-4">
            <h3 id="terms-new" className="text-lg font-semibold">약관 추가</h3>
            <div className="space-y-1">
              <Label htmlFor="kind">종류</Label>
              <Input id="kind" autoComplete="off" value={draft.kind} onChange={(e) => set("kind", e.target.value)} {...described("kind")} />
              {message("kind")}
            </div>
            <div className="space-y-1">
              <Label htmlFor="version">버전</Label>
              <Input id="version" autoComplete="off" value={draft.version} onChange={(e) => set("version", e.target.value)} {...described("version")} />
              {message("version")}
            </div>
            <div className="space-y-1">
              <Label htmlFor="body">본문</Label>
              <textarea id="body" rows={8} className="w-full rounded-lg border border-input bg-transparent px-2.5 py-1 text-base md:text-sm" value={draft.body} onChange={(e) => set("body", e.target.value)} {...described("body")} />
              {message("body")}
            </div>
            <div className="space-y-1">
              <Label htmlFor="effective_at">시행 시각(비우면 지금)</Label>
              <Input id="effective_at" type="datetime-local" value={draft.at} onChange={(e) => set("at", e.target.value)} {...described("effective_at")} />
              {message("effective_at")}
            </div>
            <div className="space-y-1">
              <div className="flex items-center gap-2">
                <input id="is_required" type="checkbox" checked={draft.required} onChange={(e) => set("required", e.target.checked)} {...described("is_required")} />
                <Label htmlFor="is_required">필수</Label>
              </div>
              {message("is_required")}
            </div>
            <ConfirmButton label="추가" title="추가한 약관은 고치거나 지울 수 없습니다. 추가할까요?" ask save={save} values={body}>
              {Object.keys(errors).length > 0 && (
                <p role="alert" className="text-sm text-destructive">{Object.entries(errors).map(([k, m]) => `${LABELS[k] ?? k}: ${m}`).join(" · ")}</p>
              )}
            </ConfirmButton>
          </section>
        </>
      )}
    </>
  );
}
