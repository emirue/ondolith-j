import { useId } from "react";
import { useNavigate } from "react-router";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";

/** 사이트 검색 칸(2-F 해석 17). 제출하면 /search?q= 로 간다 — 빈 값도 간다(검색 화면이 안내한다). 요청은 검색 화면이 한다. */
export function SiteSearch({ label = "사이트 검색", q = "" }: { label?: string; q?: string }) {
  const navigate = useNavigate();
  const id = useId();
  return (
    <form
      role="search"
      aria-label={label}
      className="flex min-w-0 items-center gap-2"
      onSubmit={(e) => {
        e.preventDefault();
        navigate(`/search?${new URLSearchParams({ q: String(new FormData(e.currentTarget).get("q") ?? "") })}`);
      }}
    >
      <label htmlFor={id} className="sr-only">검색어</label>
      <Input id={id} type="search" name="q" defaultValue={q} placeholder="글 검색" className="min-w-0" />
      <Button type="submit" variant="outline">검색</Button>
    </form>
  );
}
