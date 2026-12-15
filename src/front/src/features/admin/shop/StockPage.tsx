import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { Link, useSearchParams } from "react-router";
import { useMe } from "@/features/auth/useMe";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure, parsePage } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { SaveAlert, useSave } from "@/shared/api/useSave";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";
import { useNotice } from "@/shared/ui/notice";

type StockRow = components["schemas"]["StockRow"];
type Sent = { kind: "receive"; quantity?: number } | { kind: "count"; counted?: number; memo: string };

const OFFLINE = "응답을 받지 못했습니다. 재고 값으로 반영됐는지 확인하세요";

/** 이 화면 주소. 빈 값은 싣지 않는다. */
const here = (p: Record<string, string>) => {
  const s = new URLSearchParams(Object.entries(p).filter(([, v]) => v)).toString();
  return s ? `/admin/shop/stock?${s}` : "/admin/shop/stock";
};
/** 빈 칸은 보내지 않는다 — 서버가 「필수입니다」로 막는다(실측 빈 칸이 0 으로 가지 않게) */
const whole = (v: string) => (v.trim() === "" ? undefined : Number(v));

/**
 * /admin/shop/stock — 재고(A-517)와 행 폼 둘(A-514 입고·A-515 조사). 주소는 ?q=&product=&page= (3-I 스펙 2절).
 * 스캔 흐름: 정확히 한 행이면 그 행의 입고 칸으로, 입고·조사가 성공하면 검색어를 비워 검색창으로 돌아간다. 그 밖에는 같은 목록을 다시 읽는다.
 * 응답을 받지 못했거나(망 오류·5xx) 조사 409 면 그 조합 한 행(?q=<variant_id>)을 다시 읽는다(해석 4·5).
 * 다시 읽는 동안 앞 행을 남긴다 — 행의 결과 문구가 다시 읽은 같은 행(key = variant_id)에 남는다.
 */
export function StockPage() {
  const [params, setParams] = useSearchParams();
  const page = parsePage(params.get("page"));
  const q = params.get("q") ?? "";
  const product = params.get("product") ?? "";
  const manage = useMe().data?.can?.["product.manage"] === true;
  const list = useQuery({
    queryKey: ["admin", "shop", "stock", { q, product, page }],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    placeholderData: keepPreviousData,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/shop/stock", { params: { query: { q: q || undefined, product: product || undefined, page } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  // 반영됐는지 모르는 조합 — 다시 읽기가 실패하면 표(와 행의 상태)가 사라지므로 화면이 든다(최종 검토 I-1)
  const [unsure, setUnsure] = useState<{ id: string; name: string } | null>(null);
  const data = list.data;
  const items = data?.items ?? [];
  const scan = data?.exact === true && items.length === 1;
  // 찾은 결과에서만 입고 칸으로 옮긴다 — 다시 읽은 한 행(409·응답 없음)에서 옮기면 다시 센 실측을 치다 입고로 들어간다.
  // 이미 그려진 행일 수 있어(앞 목록에 있던 조합) autoFocus 가 아니라 결과가 바뀔 때 옮긴다
  const searched = useRef(true);
  useEffect(() => {
    if (!searched.current || !scan) return;
    searched.current = false;
    document.getElementById(`quantity-${items[0]!.variant_id}`)?.focus();
  }, [data]);
  // 주소가 바뀌어도 조회가 같으면(QR 로 찾은 행을 다시 읽을 때 — q 가 곧 조합 id) 그대로 다시 읽는다
  const go = (next: Record<string, string>) => {
    const s = new URLSearchParams(Object.entries(next).filter(([, v]) => v));
    setParams(s);
    if ((s.get("q") ?? "") === q && (s.get("product") ?? "") === product && parsePage(s.get("page")) === page) void list.refetch();
  };
  const done = () => (scan ? go({ product }) : void list.refetch());
  return (
    <>
      <h2 className="mb-4 text-xl font-semibold">재고</h2>
      {/* 주소가 바뀌면 key 로 칸을 다시 채우고 검색창에 포커스(스캔 흐름의 다음 스캔) */}
      <form
        key={`${q}|${product}`}
        role="search"
        className="my-4 flex flex-wrap items-end gap-2"
        onSubmit={(e) => {
          e.preventDefault();
          searched.current = true;
          go({ q: String(new FormData(e.currentTarget).get("q") ?? ""), product });
        }}
      >
        <div className="space-y-1">
          <Label htmlFor="q">검색</Label>
          <Input id="q" name="q" type="search" autoFocus autoComplete="off" defaultValue={q} />
        </div>
        <Button type="submit" variant="outline">검색</Button>
      </form>
      {product && (
        <p className="mb-4">
          이 상품만 보는 중 <Link to={here({ q })} className="underline">전체 보기</Link>
        </p>
      )}
      {unsure && <p role="alert" className="my-4 rounded-md border border-destructive p-3 text-sm text-destructive">{unsure.name}: {OFFLINE}</p>}
      {list.isError && <LoadFailure error={list.error} failed="재고 목록을 불러오지 못했습니다" />}
      {data && items.length === 0 && <p>일치하는 조합이 없습니다</p>}
      {items.length > 0 && (
        // 좁은 화면에서는 표만 옆으로 민다
        <div tabIndex={0} role="region" aria-label="재고 목록 표" className="overflow-x-auto">
          <table aria-label="재고 목록" className="w-full text-left text-sm">
            <thead>
              <tr>
                {["상품", "조합", "SKU", "바코드", "재고", "출고 대기", "공개", ...(manage ? ["입고·조사"] : [])].map((h) => <th key={h} scope="col" className="px-1">{h}</th>)}
              </tr>
            </thead>
            <tbody>
              {items.map((r) => <Row key={r.variant_id} row={r} manage={manage} unsure={unsure?.id === r.variant_id} doubt={(name) => setUnsure({ id: r.variant_id ?? "", name })}
                settle={() => setUnsure((v) => (v?.id === r.variant_id ? null : v))} reread={(id) => {
                searched.current = false;
                go({ q: id });
              }} done={done} />)}
            </tbody>
          </table>
        </div>
      )}
      {data && (
        <nav aria-label="재고 목록 쪽" className="mt-4 flex gap-4">
          {page > 1 && <Link to={here({ q, product, page: String(items.length ? page - 1 : 1) })} className="underline">{items.length ? "이전" : "첫 쪽으로"}</Link>}
          {data.has_next && <Link to={here({ q, product, page: String(page + 1) })} className="underline">다음</Link>}
        </nav>
      )}
    </>
  );
}

/**
 * 한 조합 행과 그 행의 폼 둘. 제출 중에는 두 폼을 함께 잠근다(pending 하나). 장부는 이 행을 그릴 때 읽은 stock 이다.
 * 4xx 는 반영되지 않은 것이라 서버 문구만 띄운다(조사 409 는 그 행을 다시 읽는다).
 */
function Row({ row: r, manage, unsure, doubt, settle, reread, done }: {
  row: StockRow; manage: boolean; unsure: boolean; doubt: (name: string) => void; settle: () => void; reread: (id: string) => void; done: () => void;
}) {
  const notice = useNotice();
  const id = r.variant_id ?? "";
  const name = `${r.product_name} ${r.option_label}`;
  const [quantity, setQuantity] = useState("");
  const [counted, setCounted] = useState("");
  const [memo, setMemo] = useState("");
  const clear = () => {
    setQuantity("");
    setCounted("");
    setMemo("");
  };
  // 응답을 받지 못하면 칸을 비운다 — 반영됐을 수 있는 수를 Enter 한 번에 다시 보내지 않게(ProductVariants 꼴)
  const lost = () => {
    clear();
    doubt(name);
    reread(id);
  };
  const save = useSave<Sent, string>({
    send: async (v) => {
      let res;
      try {
        res = v.kind === "receive"
          ? await api.POST("/api/admin/shop/stock/receive", { body: { variant_id: id, quantity: v.quantity } })
          : await api.POST("/api/admin/shop/stock/count", { body: { variant_id: id, counted: v.counted, ledger: r.stock, memo: v.memo || null } });
      } catch (e) {
        lost();
        throw e;
      }
      if (res.response.status >= 500) {
        lost();
        throw new Error(`stock ${res.response.status}`);
      }
      if (res.response.status === 409) reread(id);
      if (!res.response.ok) return { response: res.response, error: res.error };
      // 성공 문구는 보낸 수와 응답 재고로 만든다(2절 글자)
      const message = v.kind === "receive"
        ? `${name} 입고 +${v.quantity} → 현재 ${res.data?.stock}개`
        : `${name} 재고 조사 장부 ${r.stock} · 실측 ${v.counted} · 조정 ${(v.counted ?? 0) - (r.stock ?? 0)}`;
      return { response: res.response, data: message };
    },
    success: "재고를 반영했습니다",
    onSuccess: (message) => {
      if (message) notice.show(message);
      settle();
      clear();
      done();
    },
    offline: OFFLINE,
    focus: (field) => document.getElementById(`${field}-${id}`)?.focus(),
  });
  const errors = save.fieldErrors;
  const field = (f: "quantity" | "counted" | "memo") => ({
    id: `${f}-${id}`,
    ...(errors[f] ? { "aria-invalid": true as const, "aria-describedby": `${f}-${id}-error` } : {}),
  });
  const error = (f: "quantity" | "counted" | "memo") => errors[f] && <p id={`${f}-${id}-error`} className="w-full text-sm text-destructive">{errors[f]}</p>;
  return (
    <tr>
      <td className="px-1 align-top [overflow-wrap:anywhere]">{r.product_name}</td>
      <td className="px-1 align-top [overflow-wrap:anywhere]">{r.option_label}</td>
      <td className="px-1 align-top break-all">{r.sku}</td>
      <td className="px-1 align-top break-all">{r.barcode}</td>
      <td className="px-1 align-top">{r.stock}</td>
      <td className="px-1 align-top">{r.outbound}</td>
      <td className="px-1 align-top">{r.visible ? "공개" : "숨김"}</td>
      {manage && (
        <td className="px-1 align-top">
          <fieldset disabled={save.pending} aria-label={`${name} 입고·조사`} className="min-w-64 space-y-2">
            {/* 반영 여부를 모르는 실패는 화면 위 경고가 말한다 */}
            {!unsure && <SaveAlert failure={save.failure} />}
            <form className="flex flex-wrap items-start gap-1" onSubmit={(e) => {
              e.preventDefault();
              save.save({ kind: "receive", quantity: whole(quantity) });
            }}>
              <Input type="number" aria-label={`${name} 입고 수량`} className="w-24" value={quantity} onChange={(e) => setQuantity(e.target.value)} {...field("quantity")} />
              <Button type="submit" variant="outline">입고</Button>
              {error("quantity")}
            </form>
            <form className="flex flex-wrap items-start gap-1" onSubmit={(e) => {
              e.preventDefault();
              save.save({ kind: "count", counted: whole(counted), memo });
            }}>
              <Input type="number" aria-label={`${name} 실측`} className="w-24" value={counted} onChange={(e) => setCounted(e.target.value)} {...field("counted")} />
              <Input aria-label={`${name} 메모`} autoComplete="off" className="w-32" value={memo} onChange={(e) => setMemo(e.target.value)} {...field("memo")} />
              <Button type="submit" variant="outline">조사 반영</Button>
              {error("counted")}
              {error("memo")}
              {(r.outbound ?? 0) > 0 && <p className="w-full text-sm">출고 대기 {r.outbound}개 — 아직 보내지 않은 주문·교환 몫입니다. 선반에서 센 수에서 빼고 넣으세요</p>}
            </form>
          </fieldset>
        </td>
      )}
    </tr>
  );
}
