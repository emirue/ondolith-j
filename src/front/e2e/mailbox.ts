import { createServer, type AddressInfo, type Socket } from "node:net";
import { test as stackTest } from "./stack";

/**
 * E2E 의 가짜 SMTP(1-E 스펙 13.1 Node). 127.0.0.1:0, TLS·AUTH 없음, 밖으로 보내지 않는다.
 * 받은 원문은 봉투 RCPT 주소별로 담고, 풀기는 next 에서 한다 — 받는 쪽에서 던지면 시험이 「시한 안에 없음」으로 엉뚱하게 빨개진다.
 * 1-E2 가 link(to)·useMailbox 를 더한다.
 */
export type Mail = { subject: string; text: string };
export type Mailbox = { port: number; next(to: string, timeoutMs?: number): Promise<Mail> };

/** quoted-printable·Q 의 =XX 를 바이트로(나머지 글자는 그대로 한 바이트). */
const qp = (s: string) => Buffer.from(s.replace(/=([0-9A-Fa-f]{2})/g, (_, h: string) => String.fromCharCode(parseInt(h, 16))), "latin1");

/** RFC 2047 B·Q(UTF-8). 붙은 encoded-word 사이 공백은 버리고(6.2) 바이트로 이어 붙인 뒤 한 번에 푼다. */
const words = (v: string) =>
  v.replace(/=\?[^?]+\?[BbQq]\?[^?]*\?=(?:\s+=\?[^?]+\?[BbQq]\?[^?]*\?=)*/g, (run) =>
    Buffer.concat([...run.matchAll(/=\?[^?]+\?([BbQq])\?([^?]*)\?=/g)].map(([, enc, text]) =>
      enc.toUpperCase() === "B" ? Buffer.from(text, "base64") : qp(text.replace(/_/g, " ")))).toString("utf8"));

/** 점 채우기를 되돌린 원문(latin1 = 받은 바이트 그대로) → 텍스트 한 파트의 제목·본문. multipart·모르는 전송 인코딩은 던진다. */
function parse(raw: string): Mail {
  const split = raw.indexOf("\r\n\r\n");
  const head = (split < 0 ? raw : raw.slice(0, split)).replace(/\r\n(?=[ \t])/g, "");
  const body = split < 0 ? "" : raw.slice(split + 4);
  const headers = new Map(head.split("\r\n").map((line) => {
    const i = line.indexOf(":");
    return [line.slice(0, i).trim().toLowerCase(), line.slice(i + 1).trim()] as const;
  }));
  if ((headers.get("content-type") ?? "").toLowerCase().startsWith("multipart/")) throw new Error(`multipart 는 풀지 않는다: ${headers.get("content-type")}`);
  const cte = (headers.get("content-transfer-encoding") ?? "7bit").toLowerCase();
  const bytes =
    cte === "base64" ? Buffer.from(body, "base64")
    : cte === "quoted-printable" ? qp(body.replace(/=\r\n/g, ""))
    : cte === "7bit" || cte === "8bit" ? Buffer.from(body, "latin1")
    : undefined;
  if (!bytes) throw new Error(`풀 수 없는 전송 인코딩: ${cte}`);
  return { subject: words(Buffer.from(headers.get("subject") ?? "", "latin1").toString("utf8")), text: bytes.toString("utf8") };
}

export const test = stackTest.extend<{ mailbox: Mailbox }>({
  // auto 아님 — 쓰는 시험만 연다
  // eslint-disable-next-line no-empty-pattern
  mailbox: async ({}, use) => {
    const boxes = new Map<string, string[]>();
    const sockets = new Set<Socket>();
    const server = createServer((socket) => {
      sockets.add(socket);
      socket.on("close", () => sockets.delete(socket));
      socket.on("error", () => {}); // jar 가 끊어도 시험 프로세스를 죽이지 않는다
      let buf = "";
      let rcpt: string[] = [];
      let data: string[] | null = null;
      const reply = (line: string) => socket.write(`${line}\r\n`);
      reply("220 mailbox.ondolith.test ESMTP");
      // latin1 로 쌓는다 — 덩어리 경계에서 다바이트 글자가 깨지지 않는다
      socket.on("data", (chunk) => {
        buf += chunk.toString("latin1");
        for (let i = buf.indexOf("\r\n"); i >= 0; i = buf.indexOf("\r\n")) {
          const line = buf.slice(0, i);
          buf = buf.slice(i + 2);
          if (data) {
            if (line !== ".") {
              data.push(line.startsWith(".") ? line.slice(1) : line); // 점 채우기 되돌림
              continue;
            }
            for (const to of rcpt) boxes.set(to, [...(boxes.get(to) ?? []), data.join("\r\n")]);
            data = null;
            rcpt = [];
            reply("250 OK");
            continue;
          }
          const verb = line.split(" ", 1)[0].toUpperCase();
          if (verb === "EHLO" || verb === "HELO" || verb === "NOOP") reply("250 OK");
          else if (verb === "MAIL" || verb === "RSET") {
            rcpt = [];
            reply("250 OK");
          } else if (verb === "RCPT") {
            rcpt.push(/<([^>]*)>/.exec(line)?.[1] ?? "");
            reply("250 OK");
          } else if (verb === "DATA") {
            data = [];
            reply("354 End data with <CR><LF>.<CR><LF>");
          } else if (verb === "QUIT") {
            reply("221 Bye");
            socket.end();
          } else reply("502 Command not implemented");
        }
      });
    });
    await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
    try {
      await use({
        port: (server.address() as AddressInfo).port,
        async next(to, timeoutMs = 10_000) {
          for (const end = Date.now() + timeoutMs; Date.now() < end; await new Promise((r) => setTimeout(r, 100))) {
            const raw = boxes.get(to)?.shift();
            if (raw !== undefined) return parse(raw);
          }
          throw new Error(`${timeoutMs}ms 안에 ${to} 로 온 메일이 없다`);
        },
      });
    } finally {
      sockets.forEach((s) => s.destroy());
      await new Promise((resolve) => server.close(resolve));
    }
  },
});

export { expect } from "./stack";
