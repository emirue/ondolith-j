import { useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router";
import { api } from "@/shared/api/client";
import { useSave } from "@/shared/api/useSave";
import { ConfirmButton } from "@/shared/ui/confirm";

export default function DeletePostButton({ slug, id }: { slug: string; id: string }) {
  const navigate = useNavigate();
  const queries = useQueryClient();
  const save = useSave({
    send: () => api.POST("/api/boards/{slug}/posts/{id}/delete", { params: { path: { slug, id } } }),
    success: "글을 지웠습니다",
    noticePath: () => `/board/${slug}`,
    onSuccess: () => {
      // 목록만 지운다 — 떠 있는 이 글을 다시 읽으면 404 로 「찾을 수 없습니다」가 깜빡인다
      queries.removeQueries({ queryKey: ["boards", slug, "posts"] });
      navigate(`/board/${slug}`);
    },
  });
  return <ConfirmButton label="삭제" title="글을 지울까요?" description="이 글을 지웁니다. 되돌릴 수 없습니다" destructive save={save} values={null} />;
}
