import { afterEach, describe, expect, it } from "vitest";
import { captureResetToken, clearResetToken, clearVerifyToken, peekResetToken, peekVerifyToken } from "./resetToken";

const TOKEN = "A".repeat(43);

afterEach(() => {
  clearResetToken();
  clearVerifyToken();
  history.replaceState(null, "", "/");
});

describe("재설정 토큰 조각", () => {
  it("/password/new 의 조각을 모듈로 옮기고 주소에서는 조각만 지운다", () => {
    history.replaceState({ k: 1 }, "", `/password/new?x=1#${TOKEN}`);
    captureResetToken();
    expect(peekResetToken()).toBe(TOKEN);
    expect(location.hash).toBe("");
    expect(location.pathname + location.search).toBe("/password/new?x=1");
    expect(history.state).toEqual({ k: 1 });
  });

  it("읽기만으로는 비우지 않는다(StrictMode 의 두 번째 차례가 본다)", () => {
    history.replaceState(null, "", `/password/new#${TOKEN}`);
    captureResetToken();
    expect(peekResetToken()).toBe(TOKEN);
    expect(peekResetToken()).toBe(TOKEN);
  });

  it("다른 경로의 조각은 건드리지 않는다", () => {
    history.replaceState(null, "", `/other#${TOKEN}`);
    captureResetToken();
    expect(peekResetToken()).toBeNull();
    expect(location.hash).toBe(`#${TOKEN}`);
  });

  it("조각이 없거나 # 뿐이면 옮기지 않는다", () => {
    history.replaceState(null, "", "/password/new");
    captureResetToken();
    expect(peekResetToken()).toBeNull();
    history.replaceState(null, "", "/password/new#");
    captureResetToken();
    expect(peekResetToken()).toBeNull();
  });

  it("clear 뒤에는 null", () => {
    history.replaceState(null, "", `/password/new#${TOKEN}`);
    captureResetToken();
    clearResetToken();
    expect(peekResetToken()).toBeNull();
  });

  it("/verify 의 조각은 확인 토큰으로 옮기고 재설정 토큰과 섞이지 않는다", () => {
    history.replaceState({ k: 1 }, "", `/verify?x=1#${TOKEN}`);
    captureResetToken();
    expect(peekVerifyToken()).toBe(TOKEN);
    expect(peekVerifyToken()).toBe(TOKEN); // 읽기만으로는 비우지 않는다
    expect(peekResetToken()).toBeNull();
    expect(location.hash).toBe("");
    expect(location.pathname + location.search).toBe("/verify?x=1");
    expect(history.state).toEqual({ k: 1 });
    clearVerifyToken();
    expect(peekVerifyToken()).toBeNull();
  });

  it("/password/new 의 조각은 확인 토큰으로 가지 않는다", () => {
    history.replaceState(null, "", `/password/new#${TOKEN}`);
    captureResetToken();
    expect(peekVerifyToken()).toBeNull();
  });

  it.each(["/verifyx", "/verify/x", "/signup", "/Verify"])("%s 의 조각은 건드리지 않는다", (path) => {
    history.replaceState(null, "", `${path}#${TOKEN}`);
    captureResetToken();
    expect(peekVerifyToken()).toBeNull();
    expect(peekResetToken()).toBeNull();
    expect(location.hash).toBe(`#${TOKEN}`);
  });
});
