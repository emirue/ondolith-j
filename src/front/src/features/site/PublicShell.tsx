import { useLayoutEffect } from "react";
import { Outlet } from "react-router";
import { UserMenu } from "@/features/auth/UserMenu";
import { useSite } from "@/features/home/useSite";
import { applyTheme } from "./applyTheme";
import { SiteFooter } from "./SiteFooter";
import { SiteHeader } from "./SiteHeader";
import { SiteMenu } from "./SiteMenu";
import { SiteSearch } from "./SiteSearch";

// ponytail: 서버가 안 대답해도 내용은 보인다. 늦게 온 테마는 그때 적용된다(1-D 스펙 6.4). 색·글꼴은 껍데기가 싣지만(4-D PD-15) 머리글 배치는
// 응답 뒤에 정해져 표지를 남긴다. 올릴 때: 껍데기가 배치까지 그리게 될 때
const FOUC_MAX_MS = 2000;

/** 공개 화면의 머리글·바닥글(1-C4 스펙 7.2). 관리자 화면은 이 밖이다. 사이트 이름은 읽은 뒤에만 그린다. 테마는 이 셸이 떠 있는 동안만 <html> 에 있다(1-D 스펙 6.3). */
export function PublicShell() {
  const site = useSite();
  const name = site.data?.name;
  const theme = site.data?.theme;
  const settled = !site.isPending;
  const received = site.data !== undefined;

  // 테마를 쓰고, 셸이 사라지거나 테마가 바뀌면 지운다. 첫 그리기 전에 쓰려고 layout 효과로 둔다(표지를 끄는 같은 커밋에서 적용된다).
  // 첫 응답 전(실패 포함)에는 껍데기가 쓴 테마(4-D PD-15: <html> 속성과 #theme-boot)를 지우지 않는다 — 지우면 기본색이 번쩍인다.
  // 받으면 같은 커밋에서 #theme-boot 를 지우고 받은 값으로 바꾼다. 셸이 사라지면 모두 지운다(관리 화면에 남지 않게, 1-D U5)
  useLayoutEffect(() => {
    const root = document.documentElement;
    const dropBoot = () => document.getElementById("theme-boot")?.remove();
    if (!received) {
      return () => {
        dropBoot();
        applyTheme(root, undefined);
      };
    }
    dropBoot();
    return applyTheme(root, theme);
  }, [received, theme]);

  // 첫 응답(성공·실패)이나 상한까지 <html data-theme-pending> 으로 내용을 가린다(opacity 라 DOM·초점은 그대로)
  useLayoutEffect(() => {
    if (settled) return;
    const html = document.documentElement;
    html.dataset.themePending = "";
    const off = () => delete html.dataset.themePending;
    const timer = setTimeout(off, FOUC_MAX_MS);
    return () => {
      clearTimeout(timer);
      off();
    };
  }, [settled]);

  return (
    <>
      <SiteHeader
        name={name}
        logo={site.data?.logo}
        layout={theme?.layout?.header}
        menu={<SiteMenu layout={theme?.layout?.menu} />}
        search={<SiteSearch />}
        user={<UserMenu signup={site.data?.signup_open === true} admin />}
      />
      <Outlet />
      <SiteFooter name={name} layout={theme?.layout?.header} business={site.data?.business} shop={site.data?.type === "shop"} />
    </>
  );
}
