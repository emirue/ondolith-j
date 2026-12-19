import { Link } from "react-router";
import { Button } from "@/shared/ui/button";
import { useLogout, useMe } from "./useMe";

/** 머리글의 로그인 상태. 표시일 뿐 보안 판정이 아니다. signup·admin 은 공개 머리글만 켠다(관리자 머리글에는 「회원가입」·「관리자」를 두지 않는다). */
export function UserMenu({ signup = false, admin = false }: { signup?: boolean; admin?: boolean }) {
  const me = useMe();
  const logout = useLogout();
  const user = me.data?.user;
  if (!user) {
    return (
      <div className="flex flex-wrap items-center gap-3 text-sm">
        <Link to="/login" className="underline">로그인</Link>
        {signup && <Link to="/signup" className="underline">회원가입</Link>}
      </div>
    );
  }
  return (
    <div className="flex flex-wrap items-center gap-2 text-sm">
      <span className="break-all">{user.email}</span>
      {admin && me.data?.can?.["admin.access"] && <Link to="/admin" className="underline">관리자</Link>}
      <Link to="/me" className="underline">내 정보</Link>
      <Button type="button" variant="outline" size="sm" onClick={logout}>로그아웃</Button>
    </div>
  );
}
