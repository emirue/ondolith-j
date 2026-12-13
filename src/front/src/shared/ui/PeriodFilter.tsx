import { useEffect, useId, useRef, useState } from "react";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

/** 브라우저 시간대의 오늘에서 n일 전(YYYY-MM-DD). toISOString 은 UTC 라 한국 새벽에는 전날이 된다(3-E A-508 의 daysAgo 와 같은 꼴) */
function daysAgo(n: number) {
  const d = new Date();
  d.setDate(d.getDate() - n);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}

const QUICK = [["1주", 7], ["1개월", 30], ["3개월", 90]] as const;
/** 서버 Period 와 같은 글자 */
const REVERSED = "시작일이 종료일보다 늦습니다";

/**
 * 기간 조회 칸(FR-712, 3-F PF-27 — A-504·A-601·A-603). 날짜 칸 둘(브라우저 기본 선택기)·빠른 단추 셋(칸만 채운다)·「조회」.
 * 빈 칸은 onChange 에 싣지 않는다 — 기간이 없으면 주소·요청 글자가 기간 칸이 생기기 전과 같다. 하루 경계는 서버 시간대가 정한다.
 * ponytail: 빠른 단추의 「오늘」은 브라우저 날짜라 서버 시간대와 다르면 자정 근처에 하루 어긋난다 — 서버가 오늘을 내려 줄 칸은 쓰임이 보이면 그때.
 */
export function PeriodFilter({ from, to, onChange }: { from?: string; to?: string; onChange(p: { from?: string; to?: string }): void }) {
  const id = useId();
  const start = useRef<HTMLInputElement>(null);
  const [draft, setDraft] = useState({ from: from ?? "", to: to ?? "" });
  const [reversed, setReversed] = useState(false);
  // 뒤로 가기 등 밖에서 기간이 바뀌면 칸도 따른다
  useEffect(() => setDraft({ from: from ?? "", to: to ?? "" }), [from, to]);
  return (
    <form
      noValidate
      className="mb-4 flex flex-wrap items-end gap-2"
      onSubmit={(e) => {
        e.preventDefault();
        const bad = draft.from !== "" && draft.to !== "" && draft.from > draft.to;
        setReversed(bad);
        if (bad) return start.current?.focus();
        onChange({ ...(draft.from && { from: draft.from }), ...(draft.to && { to: draft.to }) });
      }}
    >
      <div className="space-y-1">
        <Label htmlFor={`${id}-from`}>시작일</Label>
        <Input
          ref={start}
          id={`${id}-from`}
          type="date"
          value={draft.from}
          onChange={(e) => setDraft({ ...draft, from: e.target.value })}
          aria-invalid={reversed || undefined}
          aria-describedby={reversed ? `${id}-error` : undefined}
        />
        {reversed && <p id={`${id}-error`} className="text-sm text-destructive">{REVERSED}</p>}
      </div>
      <div className="space-y-1">
        <Label htmlFor={`${id}-to`}>종료일</Label>
        <Input id={`${id}-to`} type="date" value={draft.to} onChange={(e) => setDraft({ ...draft, to: e.target.value })} />
      </div>
      {QUICK.map(([name, days]) => (
        <Button key={name} type="button" variant="outline" onClick={() => setDraft({ from: daysAgo(days), to: daysAgo(0) })}>{name}</Button>
      ))}
      <Button type="submit">조회</Button>
    </form>
  );
}
