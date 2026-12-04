import type { components } from "@/shared/api/schema";

export type SiteTheme = components["schemas"]["SiteTheme"];

// 서버 어휘(1-D 스펙 3절)와 같은 이름. 서버가 모르는 값을 내도(판 어긋남) 표 밖이면 기본으로 그린다
const FONTS = ["sans", "system", "serif", "mono"];
const DENSITIES = ["compact", "normal", "relaxed"];
const RADII = ["none", "small", "medium", "large"];
const HEX = /^#[0-9a-f]{6}$/;

// 선언의 일곱 색 → shadcn 변수(1-D 스펙 6.2). 나머지 변수는 base 의 값 그대로다
export const COLOR_VARS: Record<keyof NonNullable<SiteTheme["colors"]>, string[]> = {
  background: ["--background", "--card", "--popover"],
  foreground: ["--foreground", "--card-foreground", "--popover-foreground", "--secondary-foreground", "--accent-foreground"],
  muted: ["--muted", "--secondary", "--accent"],
  "muted-foreground": ["--muted-foreground"],
  primary: ["--primary"],
  "primary-foreground": ["--primary-foreground"],
  border: ["--border", "--input"],
};

const pick = (table: string[], v: string | undefined, fallback: string) => (v && table.includes(v) ? v : fallback);

/** 테마를 root 에 쓴다. 돌려주는 함수가 쓴 것을 모두 지운다. 두 번 불러도 이전 값은 남지 않는다. */
export function applyTheme(root: HTMLElement, t: SiteTheme | undefined): () => void {
  const clear = () => {
    for (const name of Object.values(COLOR_VARS).flat()) root.style.removeProperty(name);
    if (!root.style.length) root.removeAttribute("style");
    delete root.dataset.font;
    delete root.dataset.density;
    delete root.dataset.radius;
    root.classList.remove("dark");
  };
  clear();
  if (!t) return clear;
  root.classList.toggle("dark", t.base === "dark");
  root.dataset.font = pick(FONTS, t.font, "sans");
  root.dataset.density = pick(DENSITIES, t.density, "normal");
  root.dataset.radius = pick(RADII, t.radius, "medium");
  // 서버가 이미 걸렀지만 한 번 더 막는다(8.2). 이 for 안의 한 줄이 style 을 쓰는 유일한 곳이다
  for (const [key, vars] of Object.entries(COLOR_VARS)) {
    const v: unknown = t.colors?.[key as keyof typeof COLOR_VARS];
    if (typeof v === "string" && HEX.test(v)) for (const name of vars) root.style.setProperty(name, v);
  }
  return clear;
}
