import { useQuery } from "@tanstack/react-query";
import { Link, useSearchParams } from "react-router";
import { api } from "@/shared/api/client";
import { LoadError, LoadFailure, parsePage } from "@/shared/api/load";
import type { components } from "@/shared/api/schema";
import { useFocusOnMount } from "@/shared/lib/useFocusOnMount";
import { PeriodFilter } from "@/shared/ui/PeriodFilter";

type OplogItem = components["schemas"]["OplogItem"];

/** 동작 이름표(1-B1 스펙 6절, 1-B2 스펙 8절, 1-C1 스펙 7절, 1-D 스펙 7.1, 1-E 스펙 3.6, 1-E2 포함, Phase 2 스펙 1.8, 3-A1 스펙 5.3, 3-A2 스펙 6절, 3-E 스펙 PE-19, 3-F 계획 해석 4, 3-J 스펙 PJ-4). 모르는 키는 그대로 보인다. */
const ACTIONS: Record<string, string> = {
  "auth.login": "로그인",
  "settings.update": "사이트 설정 변경",
  "backup.create": "백업 만들기",
  "backup.download": "백업 내려받기",
  "backup.auto": "자동 백업",
  "backup.settings": "자동 백업 설정",
  "api.toggle": "커스텀 API 켜기·끄기",
  "api.key_create": "앱 키 발급",
  "api.key_revoke": "앱 키 폐기",
  "sms.failed": "인증번호 문자 발송 실패",
  "user.create": "사용자 생성",
  "user.deactivate": "사용자 비활성화",
  "user.activate": "사용자 활성화",
  "user.grant_role": "역할 부여",
  "user.revoke_role": "역할 빼기",
  "role.grant_permission": "역할에 권한 부여",
  "role.revoke_permission": "역할에서 권한 빼기",
  "user.denied": "사용자 작업 거절",
  "role.denied": "역할 작업 거절",
  "page.create": "페이지 작성",
  "page.update": "페이지 수정",
  "page.delete": "페이지 삭제",
  "page.publish": "페이지 발행",
  "page.unpublish": "페이지 발행 취소",
  "menu.create": "메뉴 추가",
  "menu.update": "메뉴 수정",
  "menu.delete": "메뉴 삭제",
  "category.create": "카테고리 추가",
  "category.update": "카테고리 수정",
  "category.delete": "카테고리 삭제",
  "product.create": "상품 추가",
  "product.update": "상품 수정",
  "product.variant_update": "조합 수정",
  "product.delete": "상품 삭제",
  "product.options": "상품 옵션 저장",
  "product.image_add": "상품 사진 추가",
  "product.image_delete": "상품 사진 삭제",
  "terms.create": "약관 추가",
  "theme.activate": "테마 켜기",
  "theme.upload": "테마 올리기",
  "theme.delete": "테마 삭제",
  "user.update": "사용자 정보 수정",
  "auth.password_change": "비밀번호 변경",
  "settings.denied": "설정 작업 거절",
  "auth.password_reset": "비밀번호 재설정",
  "user.reset_password": "비밀번호 재설정 강제",
  "user.delete": "사용자 삭제",
  "mail.failed": "메일 발송 실패",
  "board.create": "게시판 만들기",
  "board.update": "게시판 수정",
  "board.delete": "게시판 삭제",
  "board.denied": "게시판 작업 거절",
  "board.field_create": "게시판 필드 추가",
  "board.field_update": "게시판 필드 수정",
  "board.field_delete": "게시판 필드 삭제",
  "user.field_create": "회원 항목 추가",
  "user.field_update": "회원 항목 수정",
  "user.field_delete": "회원 항목 삭제",
  "comment.delete": "댓글 삭제",
  "comment.denied": "댓글 조정 거절",
  "attachment.delete": "첨부 삭제",
  "attachment.denied": "첨부 조정 거절",
  "post.hide": "글 숨김",
  "post.show": "글 보이기",
  "post.pin": "글 고정",
  "post.unpin": "글 고정 풀기",
  "post.delete": "글 삭제",
  "post.move": "글 이동",
  "post.denied": "글 조정 거절",
  "payment.resolve": "PG 결과로 반영",
  "order.transition": "주문 상태 변경",
  "order.shipment": "송장",
  "order.cancel": "주문 취소",
  "order.refund": "환불",
  "order.return": "반품",
  "order.pick": "피킹 대조",
};

function actor(item: OplogItem) {
  if (item.actor_email === "") return "시스템";
  if (item.actor_user_id == null && item.actor_email) return `(삭제된 계정) ${item.actor_email}`;
  return item.actor_email;
}

/**
 * /admin/oplog — 작업 로그(A-601). 쪽·기간은 주소의 ?from=&to=&page= (뒤로 가기가 된다). 기간을 바꾸면 1쪽, 빈 기간은 주소·요청에 싣지 않는다(FR-712).
 * 실패는 LoadError 로 던져 LoadFailure 가 가른다.
 */
export function OplogPage() {
  const [params, setParams] = useSearchParams();
  const page = parsePage(params.get("page"));
  const from = params.get("from") ?? undefined;
  const to = params.get("to") ?? undefined;
  const heading = useFocusOnMount<HTMLHeadingElement>(page);
  const period = new URLSearchParams({ ...(from && { from }), ...(to && { to }) });
  const link = (p: number) => `?${new URLSearchParams([...period, ["page", String(p)]])}`;
  const oplog = useQuery({
    queryKey: ["admin", "oplog", from, to, page],
    // 떠나면 지운다 — 로그아웃 뒤 같은 탭의 다른 계정에게 앞 사람의 행이 응답 전에 보이지 않게
    gcTime: 0,
    queryFn: async () => {
      const { data, response } = await api.GET("/api/admin/oplog", { params: { query: { page, from: from || undefined, to: to || undefined } } });
      if (!response.ok || !data) throw new LoadError(response.status);
      return data;
    },
  });
  const data = oplog.data;
  return (
    <>
      <h2 ref={heading} tabIndex={-1} className="mb-4 text-xl font-semibold outline-none">작업 로그</h2>
      <PeriodFilter from={from} to={to} onChange={(p) => setParams(new URLSearchParams(p))} />
      {oplog.isError && <LoadFailure error={oplog.error} failed="작업 로그를 불러오지 못했습니다" />}
      {data && (
        <>
          <table aria-label="작업 로그" className="w-full text-left text-sm">
            <thead>
              <tr>
                {["시각", "주체", "동작", "대상", "요약", "IP"].map((h) => <th key={h} scope="col">{h}</th>)}
              </tr>
            </thead>
            <tbody>
              {(data.items ?? []).map((item) => (
                <tr key={item.id}>
                  <td>{item.created_at && new Date(item.created_at).toLocaleString()}</td>
                  <td>{actor(item)}</td>
                  <td>{ACTIONS[item.action ?? ""] ?? item.action}</td>
                  <td>{[item.target_type, item.target_id].filter(Boolean).join(" ")}</td>
                  <td>{item.summary}</td>
                  <td>{item.ip}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <nav aria-label="작업 로그 쪽" className="mt-4 flex gap-4">
            {page > 1 && (data.items?.length ? (
              <Link to={link(page - 1)} className="underline">이전</Link>
            ) : (
              // M-9: 범위 밖 쪽(주소를 손으로 고침)에서 「이전」을 누르며 거슬러 오르지 않게
              <Link to={link(1)} className="underline">첫 쪽으로</Link>
            ))}
            {page * (data.page_size ?? 0) < (data.total ?? 0) && <Link to={link(page + 1)} className="underline">다음</Link>}
          </nav>
        </>
      )}
    </>
  );
}
