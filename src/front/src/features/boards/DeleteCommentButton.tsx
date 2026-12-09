import { api } from "@/shared/api/client";
import { useSave } from "@/shared/api/useSave";
import { ConfirmButton } from "@/shared/ui/confirm";

/** 댓글 삭제(P-210). Comments 가 lazy 로만 가져온다 — 확인 대화상자를 공개 묶음에 싣지 않는다. */
export default function DeleteCommentButton({ commentId, onDone }: { commentId: string; onDone: () => void }) {
  const save = useSave({
    send: () => api.POST("/api/comments/{id}/delete", { params: { path: { id: commentId } } }),
    success: "댓글을 지웠습니다",
    onSuccess: onDone,
  });
  return <ConfirmButton label="삭제" title="댓글을 지울까요?" description="이 댓글을 지웁니다. 답글이 달린 댓글은 「삭제된 댓글입니다」로 남습니다" destructive save={save} values={null} />;
}
