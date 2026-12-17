/** 소셜 프로바이더의 화면 이름(로그인 단추·연결 화면). 서버의 SocialProvider 와 같은 셋이다. */
export const SOCIAL_LABELS: Record<string, string> = { google: "구글", kakao: "카카오", naver: "네이버" };

export const socialLabel = (provider: string) => (Object.hasOwn(SOCIAL_LABELS, provider) ? SOCIAL_LABELS[provider] : provider);
