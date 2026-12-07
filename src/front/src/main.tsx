import "./zod-jitless"; // 스키마를 만드는 모듈보다 먼저
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { BrowserRouter } from "react-router";
import { App } from "./app/App";
import { captureResetToken } from "./features/account/resetToken";
import "./index.css";

captureResetToken(); // 토큰이 든 주소의 조각은 첫 그리기·API 요청보다 먼저 옮겨 지운다(1-E 스펙 6.13.2)

const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <App />
      </BrowserRouter>
    </QueryClientProvider>
  </StrictMode>,
);
