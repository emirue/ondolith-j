import { useEffect, useRef, useState } from "react";
import { useSite } from "@/features/home/useSite";

/** 로더 주소(Kakao 지도 Web API Guide). autoload=false 로 싣고 kakao.maps.load 로 준비를 받는다(Docs load). CSP 는 vite.config.ts 가 연다 */
const SDK = "https://dapi.kakao.com/v2/maps/sdk.js";

/** 서버 SettingsController.MAP_KEY 와 같은 꼴(빈 값 빼고) — 주소에 싣기 전에 다시 본다 */
const KEY = /^[A-Za-z0-9_-]{1,100}$/;

type LatLng = { getLat(): number; getLng(): number };
export type KakaoMapView = { setCenter(c: LatLng): void; getCenter(): LatLng; setLevel(level: number): void; getLevel(): number };
export type Place = { place_name: string; x: string; y: string };

/** 쓰는 것만 적은 SDK 모양(Kakao 지도 Web API Docs: Map·Marker·LatLng·event, services.Places — 결과는 로컬 API 문자열 x·y) */
export type KakaoMaps = {
  load(callback: () => void): void;
  LatLng: new (lat: number, lng: number) => LatLng;
  Map: new (el: HTMLElement, options: { center: LatLng; level: number }) => KakaoMapView;
  Marker: new (options: { position: LatLng; map: KakaoMapView }) => { setPosition(p: LatLng): void };
  event: { addListener(target: KakaoMapView, type: string, fn: (e: { latLng: LatLng }) => void): void };
  services: { Places: new () => { keywordSearch(q: string, cb: (result: Place[], status: string) => void): void }; Status: { OK: string } };
};

declare global {
  interface Window {
    kakao?: { maps: KakaoMaps };
  }
}

/**
 * SDK 는 한 벌만 싣는다. 상태는 문서(script 요소)와 window.kakao 에만 둔다(Turnstile 과 같은 꼴). 못 받으면 요소를 지워 다음 부름이 다시 받는다.
 * 10초 안에 준비(kakao.maps.load 콜백)가 오지 않아도 실패다 — 받았는데 콜백이 없거나, 이미 끝난 요소만 있고 window.kakao 가 없을 때 기다리지 않는다.
 * ponytail: 키를 바꿔도 이미 실은 SDK 는 이전 키 그대로다 — 문서를 다시 읽어야 새 키로 싣는다. 키를 자주 바꾸게 되면 그때 다시 싣는다
 */
export function loadKakao(key: string): Promise<KakaoMaps> {
  return new Promise((resolve, reject) => {
    let s: HTMLScriptElement | null = null;
    const fail = () => {
      clearTimeout(timer);
      s?.remove();
      reject(new Error("kakao"));
    };
    const timer = setTimeout(fail, 10_000);
    const ready = () => {
      const maps = window.kakao?.maps;
      if (!maps) return fail();
      maps.load(() => {
        clearTimeout(timer);
        resolve(maps);
      });
    };
    if (window.kakao?.maps) return ready();
    if (!KEY.test(key)) return fail();
    s = document.querySelector<HTMLScriptElement>(`script[src^="${SDK}?"]`);
    if (!s) {
      s = document.createElement("script");
      s.src = `${SDK}?appkey=${key}&libraries=services&autoload=false`;
      s.async = true;
      document.head.append(s);
    }
    s.addEventListener("load", ready, { once: true });
    s.addEventListener("error", fail, { once: true });
  });
}

/** 서버 RichText 가 지도 이름을 지우는 글자(꺾쇠·따옴표·제어 문자·방향 덮어쓰기·격리). 편집기는 그런 이름을 버리고, 「지도 넣기」는 빼고 넣는다 */
export const LABEL_BAD = /[<>"\p{Cc}\u202a-\u202e\u2066-\u2069]/u;

/** 지도 블록 값. 확대는 카카오 level(1~14, 작을수록 가깝다) */
export type Block = { lat: number; lng: number; zoom: number; label: string };

/** 블록 요소의 값. 서버 RichText 와 같은 꼴·범위만 받는다 — DOMPurify 는 data-* 를 태그·값과 상관없이 남긴다 */
export function readBlock(el: HTMLElement): Block | null {
  const { map, lat = "", lng = "", zoom = "", label = "" } = el.dataset;
  if (map !== "kakao" || !/^-?\d{1,2}(\.\d{1,12})?$/.test(lat) || !/^-?\d{1,3}(\.\d{1,12})?$/.test(lng) || !/^([1-9]|1[0-4])$/.test(zoom)) return null;
  const b = { lat: Number(lat), lng: Number(lng), zoom: Number(zoom), label };
  return Math.abs(b.lat) <= 90 && Math.abs(b.lng) <= 180 ? b : null;
}

/** 카카오맵 「지도 바로가기」(Kakao 지도 Web API Guide 지도 URL): /link/map/이름,위도,경도 — 이름이 없으면 /link/map/위도,경도 */
const mapLink = (b: Block) => `https://map.kakao.com/link/map/${b.label ? `${encodeURIComponent(b.label)},` : ""}${b.lat},${b.lng}`;

/**
 * 본문 지도 블록 하나(6-H, FR-716). 이름과 카카오맵 링크는 늘 그린다 — 키가 없거나 SDK 를 못 받아도 남는다.
 * 키가 있으면 SDK 를 싣고, 준비된 뒤에만 지도 상자를 더한다(도메인 미등록 등으로 준비가 오지 않으면 빈 상자가 남지 않는다). 이름은 글자로만 쓴다
 */
export function MapBlock({ block }: { block: Block }) {
  const key = useSite().data?.kakao_map_key;
  const box = useRef<HTMLDivElement>(null);
  const [maps, setMaps] = useState<KakaoMaps | null>(null);
  useEffect(() => {
    if (!key) return;
    let live = true;
    loadKakao(key).then((m) => live && setMaps(m), () => {});
    return () => {
      live = false;
    };
  }, [key]);
  useEffect(() => {
    if (!maps || !box.current) return;
    try {
      const center = new maps.LatLng(block.lat, block.lng);
      new maps.Marker({ position: center, map: new maps.Map(box.current, { center, level: block.zoom }) });
    } catch {
      // SDK 안에서 던지면 상자를 거두고 링크만 남긴다
      setMaps(null);
    }
  }, [maps, block.lat, block.lng, block.zoom]);
  return (
    <>
      {maps && <div ref={box} role="img" aria-label={`지도: ${block.label || "위치"}`} className="h-72 w-full max-w-full" />}
      <p>
        {block.label && `${block.label} `}
        <a href={mapLink(block)}>카카오맵에서 보기</a>
      </p>
    </>
  );
}
