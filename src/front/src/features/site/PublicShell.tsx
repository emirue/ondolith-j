import { Link, Outlet } from "react-router";
import { UserMenu } from "@/features/auth/UserMenu";
import { useSite } from "@/features/home/useSite";
import { SiteMenu } from "./SiteMenu";

/** 공개 화면의 머리글·바닥글(1-C4 스펙 7.2). 관리자 화면은 이 밖이다. 사이트 이름은 읽은 뒤에만 그린다. */
export function PublicShell() {
  const name = useSite().data?.name;
  return (
    <>
      <header className="site-header flex flex-wrap items-center justify-between gap-4 p-4">
        {name && <Link to="/">{name}</Link>}
        <SiteMenu />
        <UserMenu />
      </header>
      <Outlet />
      <footer className="site-footer p-4">{name && <p>{name}</p>}</footer>
    </>
  );
}
