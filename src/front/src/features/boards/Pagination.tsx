import { Link } from "react-router";

/**
 * 쪽 번호를 열 개씩 묶어 보인다(원문 P-203, 해석 23): 1–10, 11–20, … 와 처음·이전·다음·마지막.
 * 닿을 수 없는 단추는 그리지 않고, 한 쪽뿐이면 없다. 목록은 줄바꿈된다(320px). prop 이 href 가 아닌 것은 html-sinks 검사가 그 글자를 세서다.
 */
export function Pagination({ page, lastPage, link }: { page: number; lastPage: number; link: (p: number) => string }) {
  if (lastPage <= 1) return null;
  const start = Math.floor((page - 1) / 10) * 10 + 1;
  const numbers = Array.from({ length: Math.min(10, lastPage - start + 1) }, (_, i) => start + i);
  const step = (p: number, label: string) => <li key={label}><Link to={link(p)} className="underline">{label}</Link></li>;
  return (
    <nav aria-label="쪽 이동" className="mt-4">
      <ul className="flex flex-wrap gap-x-3 gap-y-1">
        {page > 1 && step(1, "처음")}
        {page > 1 && step(page - 1, "이전")}
        {numbers.map((p) => (
          <li key={p}>
            <Link to={link(p)} aria-current={p === page ? "page" : undefined} className={p === page ? "font-semibold" : "underline"}>{p}</Link>
          </li>
        ))}
        {page < lastPage && step(page + 1, "다음")}
        {page < lastPage && step(lastPage, "마지막")}
      </ul>
    </nav>
  );
}
