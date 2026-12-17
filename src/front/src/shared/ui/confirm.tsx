import { useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from "react";
import { SaveAlert, type Save } from "@/shared/api/useSave";
import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "@/shared/ui/alert-dialog";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { Label } from "@/shared/ui/label";

/**
 * 동작 하나를 맡는 단추(FR-725·726·727). ask(기본값 destructive)면 누를 때 묻고(단추 색은 destructive 가 고른다), 서버가 재인증을 물으면 같은 대화상자에 비밀번호 칸을 더한다.
 * 확인은 AlertDialogAction 이 아니라 폼의 제출 단추다 — Action 은 누르는 즉시 닫아(onOpenChange(false)) 응답 전에 대화상자가 사라지고,
 * 닫힘을 막으려 preventDefault 하면 폼 제출도 막힌다. open 은 이 부품이 쥔다.
 * 연 단추는 Trigger 다 — Radix 는 닫힐 때 Trigger 로만 초점을 돌린다.
 * save 는 이 단추만 쓴다(목록의 줄마다 useSave 를 따로) — 나눠 쓰면 재인증 403 에 모든 단추의 대화상자가 열린다.
 * submit 꼴은 바깥 폼의 제출 단추다 — 누름을 가로채지 않아 폼 검증과 Enter 제출이 그대로 돌고(값은 폼이 save.save 로 보낸다), 대화상자는 서버가 재인증을 물을 때만 열린다.
 * 대화상자 폼의 제출은 stopPropagation 한다 — 포털이어도 React 이벤트는 React 트리를 따라 바깥 폼으로 올라, 막지 않으면 원 요청이 두 번 나간다.
 * children 은 설명 아래에 그린다(발행 미리보기). 대화상자에는 칸이 없다 — 422 의 칸 옆 오류는 부르는 화면이 그리고 describedBy 로 넘긴다. 재인증 뒤 422 면 대화상자가 닫히며
 * (reauthNeeded 가 꺼진다) 초점이 이 단추로 돌아와 그 오류를 읽는다. 묻는 대화상자도 칸 오류 422 에 닫는다(6-A) — 사유 칸이 있는 거부를 묻게 하려고(FR-725, 3-G R-T7-4 를 뒤집음).
 * 그때 초점은 useSave 의 focus 가 옮긴 칸에 남긴다(Radix 가 연 단추로 되돌리지 못하게). 낡은 줄(지운 게시판)은 404 — 실패 알림이고 대화상자가 닫힌다.
 */
export function ConfirmButton<V>({
  label,
  title,
  description,
  destructive = false,
  ask = destructive,
  submit: viaForm = false,
  save,
  values,
  describedBy,
  children,
  passwordLabel = "관리자 비밀번호 재확인",
}: {
  label: string;
  title: string;
  description?: string;
  destructive?: boolean;
  ask?: boolean;
  save: Save<V>;
  describedBy?: string;
  children?: ReactNode;
  /** 회원 화면(회원 재인증)은 「비밀번호 재확인」 */
  passwordLabel?: string;
} & ({ submit: true; values?: never; ask?: never; destructive?: never } | { submit?: false; values: V })) {
  const id = useId();
  const [asked, setAsked] = useState(false);
  // 연 때의 칸 오류. 그 뒤 새 칸 오류(422)가 오면 같은 그리기에서 닫는다 — effect 로 닫으면 useSave 가 칸으로 옮긴 초점을 열린 대화상자의 초점 가둠이 되돌린다
  const [openedWith, setOpenedWith] = useState(save.fieldErrors);
  const [missing, setMissing] = useState(false);
  const password = useRef<HTMLInputElement>(null);
  const fieldError = Object.keys(save.fieldErrors).length > 0;
  const rejected = fieldError && save.fieldErrors !== openedWith;
  const open = (asked && !rejected) || save.reauthNeeded;

  const close = () => {
    setAsked(false);
    setMissing(false);
  };

  // 성공했거나 재인증이 아닌 실패·칸 오류면 닫는다(실패 알림·칸 오류는 대화상자 밖에 있다)
  useEffect(() => {
    if (save.done || save.failure || rejected) close();
  }, [save.done, save.failure, rejected]);

  // 칸은 서버가 물을 때만 생긴다. 열려 있던 대화상자에 칸이 더해지면 여기서 옮긴다(새로 열 때는 onOpenAutoFocus)
  useEffect(() => {
    if (save.reauthNeeded) password.current?.focus();
  }, [save.reauthNeeded]);

  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    e.stopPropagation();
    // submit 꼴의 대화상자는 reauthNeeded 일 때만 열려 이 줄에 오지 않는다
    if (!save.reauthNeeded) return save.save(values as V);
    const value = new FormData(e.currentTarget).get("password");
    if (typeof value !== "string" || value === "") {
      setMissing(true);
      password.current?.focus();
      return;
    }
    setMissing(false);
    save.reauth(value);
  };

  const error = missing ? "필수입니다" : save.reauthError;
  const busy = save.pending ? "처리 중…" : null;

  return (
    <>
      <AlertDialog
        open={open}
        onOpenChange={(next) => {
          if (next) {
            if (ask) {
              setAsked(true);
              setOpenedWith(save.fieldErrors);
            }
            return;
          }
          // Esc·「취소」. 보내는 동안에는 닫지 않는다 — 늦게 온 재인증 403 이 다시 열게 된다
          if (save.pending) return;
          close();
          save.cancel();
        }}
      >
        <AlertDialogTrigger asChild>
          <Button
            type={viaForm ? "submit" : "button"}
            variant={destructive ? "destructive" : "default"}
            aria-disabled={save.pending || undefined}
            aria-describedby={describedBy}
            onClick={(e) => {
              if (ask || viaForm) return;
              e.preventDefault(); // 열지 않고 바로 보낸다
              save.save(values as V);
            }}
          >
            {busy ?? label}
          </Button>
        </AlertDialogTrigger>
        <AlertDialogContent
          {...(description ? {} : { "aria-describedby": undefined })}
          onCloseAutoFocus={(e) => {
            // submit 꼴·묻는 대화상자의 422: useSave 의 focus 가 오류 칸으로 옮긴 초점을 Radix 가 연 단추로 되돌리지 못하게 한다(옮긴 곳이 없으면 연 단추로).
            // 재인증만 물은 단추(부여 등)는 연 단추로 돌아와 describedBy 로 오류를 읽는다(RolesPage.test)
            const moved = document.activeElement;
            if (fieldError && (viaForm || ask) && moved && moved !== document.body && moved.isConnected) e.preventDefault();
          }}
          onOpenAutoFocus={(e) => {
            // Radix 는 열 때 「취소」에 초점을 준다. 비밀번호 칸이 있으면 칸으로
            if (!password.current) return;
            e.preventDefault();
            password.current.focus();
          }}
        >
          <form onSubmit={submit} noValidate className="grid gap-4">
            <AlertDialogHeader>
              <AlertDialogTitle>{title}</AlertDialogTitle>
              {description && <AlertDialogDescription>{description}</AlertDialogDescription>}
              {children}
            </AlertDialogHeader>
            {save.reauthNeeded && (
              <div className="space-y-1">
                <Label htmlFor={id}>{passwordLabel}</Label>
                <Input
                  ref={password}
                  id={id}
                  name="password"
                  type="password"
                  autoComplete="current-password"
                  aria-invalid={error ? true : undefined}
                  aria-describedby={error ? `${id}-error` : undefined}
                />
                {error && (
                  <p id={`${id}-error`} role="alert" className="text-sm text-destructive">
                    {error}
                  </p>
                )}
              </div>
            )}
            <AlertDialogFooter>
              <AlertDialogCancel type="button">취소</AlertDialogCancel>
              <Button type="submit" variant={destructive ? "destructive" : "default"} aria-disabled={save.pending || undefined}>
                {busy ?? "확인"}
              </Button>
            </AlertDialogFooter>
          </form>
        </AlertDialogContent>
      </AlertDialog>
      <SaveAlert failure={save.failure} />
    </>
  );
}
