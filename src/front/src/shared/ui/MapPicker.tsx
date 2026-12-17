import { useEffect, useId, useRef, useState } from "react";
import { useSite } from "@/features/home/useSite";
import { Button } from "@/shared/ui/button";
import { Input } from "@/shared/ui/input";
import { type KakaoMaps, type KakaoMapView, LABEL_BAD, loadKakao, type Place } from "@/shared/ui/KakaoMap";
import { Label } from "@/shared/ui/label";

// 처음 보이는 자리와 확대는 원문 maps.js 와 같다(서울시청, 카카오 level 3)
const START = { lat: 37.5665, lng: 126.978, level: 3 };

type Pos = { lat: number; lng: number };

/** 지도 블록 속성 — 좌표는 소수 7자리 글자(서버 꼴 \.\d{1,12} 안), 이름이 없으면 null */
export type MapAttrs = { map: "kakao"; lat: string; lng: string; zoom: string; label: string | null };

/**
 * 「지도 넣기」(6-H H2, FR-716). 장소 검색(services)·지도 누르기로 자리를 고르고 확대·이름을 정해 블록을 넣는다. 키가 없으면 안내만 — SDK 를 싣지 않는다.
 * 지도 누르기만 마우스이고, 키보드로는 장소 검색 결과 단추로 고른다. 나머지는 모두 칸과 단추다.
 */
export function MapPicker({ insert, onClose }: { insert: (attrs: MapAttrs) => void; onClose: () => void }) {
  const site = useSite();
  const key = site.data?.kakao_map_key;
  const ids = useId();
  const box = useRef<HTMLDivElement>(null);
  const searchInput = useRef<HTMLInputElement>(null);
  const view = useRef<{ maps: KakaoMaps; map: KakaoMapView; marker?: { setPosition(p: unknown): void } } | null>(null);
  const [maps, setMaps] = useState<KakaoMaps | null>(null);
  const [failed, setFailed] = useState(false);
  const [pos, setPos] = useState<Pos | null>(null);
  const [level, setLevel] = useState(START.level);
  const [query, setQuery] = useState("");
  const [results, setResults] = useState<Place[]>([]);
  const [name, setName] = useState("");
  // 매번 새 객체 — 같은 문구로 다시 실패해도 읽힌다
  const [message, setMessage] = useState<{ text: string } | null>(null);

  useEffect(() => {
    if (!key) return;
    let live = true;
    loadKakao(key).then((m) => live && setMaps(m), () => live && setFailed(true));
    return () => {
      live = false;
    };
  }, [key]);

  useEffect(() => {
    if (key) searchInput.current?.focus();
  }, [key]);

  const choose = (p: Pos) => {
    setPos(p);
    const v = view.current;
    if (!v) return;
    const at = new v.maps.LatLng(p.lat, p.lng);
    if (v.marker) v.marker.setPosition(at);
    else v.marker = new v.maps.Marker({ position: at, map: v.map });
    v.map.setCenter(at);
  };

  useEffect(() => {
    if (!maps || !box.current) return;
    const map = new maps.Map(box.current, { center: new maps.LatLng(START.lat, START.lng), level: START.level });
    view.current = { maps, map };
    maps.event.addListener(map, "click", (e) => choose({ lat: e.latLng.getLat(), lng: e.latLng.getLng() }));
    maps.event.addListener(map, "zoom_changed", () => setLevel(map.getLevel()));
    // choose 는 그릴 때마다 새 함수지만 ref 와 상태 설정만 쓴다 — 지도는 SDK 를 받은 뒤 한 번만 만든다
  }, [maps]);

  const search = () => {
    const q = query.trim();
    if (!maps || !q) return;
    new maps.services.Places().keywordSearch(q, (result, status) => {
      const found = status === maps.services.Status.OK ? result.slice(0, 5) : [];
      setResults(found);
      setMessage(found.length ? null : { text: `「${q}」 을 찾지 못했습니다. 다른 말로 찾거나 지도를 눌러 고르세요` });
    });
  };

  const pick = (p: Place) => {
    const lat = Number(p.y);
    const lng = Number(p.x);
    if (!(Math.abs(lat) <= 90 && Math.abs(lng) <= 180)) return;
    choose({ lat, lng });
    if (!name) setName(p.place_name);
  };

  const zoomTo = (l: number) => {
    setLevel(l);
    view.current?.map.setLevel(l);
  };

  const submit = () => {
    if (!pos) return setMessage({ text: "지도를 누르거나 장소를 찾아 자리를 고르세요" });
    // 서버가 이름째 지우는 글자는 빼고 넣는다. 100자에서 자른 끝이 서로게이트 반쪽이면 그것도 뺀다
    const label = name.replace(new RegExp(LABEL_BAD.source, "gu"), "").trim().slice(0, 100).replace(/[\uD800-\uDBFF]$/, "");
    insert({ map: "kakao", lat: pos.lat.toFixed(7), lng: pos.lng.toFixed(7), zoom: String(level), label: label || null });
  };

  // 칸이 페이지 폼 안이다 — Enter 가 페이지를 저장하지 않게. 한글 조합 중의 Enter 는 글자를 맺는 것이라 찾지 않는다
  const onEnter = (run: () => void) => (e: React.KeyboardEvent) => {
    if (e.key !== "Enter") return;
    e.preventDefault();
    if (!e.nativeEvent.isComposing) run();
  };

  return (
    <section aria-labelledby={`${ids}-title`} className="space-y-2 rounded-lg border border-input p-3">
      <h3 id={`${ids}-title`} className="text-sm font-medium">지도 넣기</h3>
      {site.isPending ? null : !key ? (
        <p className="text-sm text-muted-foreground">
          카카오맵 JavaScript 키가 없습니다. 관리자 「사이트 설정」에 키를 넣으면 지도를 넣을 수 있습니다.
        </p>
      ) : (
        <>
          <div className="flex items-end gap-2">
            <div className="min-w-0 flex-1 space-y-1">
              <Label htmlFor={`${ids}-q`}>장소 검색</Label>
              <Input id={`${ids}-q`} ref={searchInput} value={query} autoComplete="off" onChange={(e) => setQuery(e.target.value)} onKeyDown={onEnter(search)} />
            </div>
            <Button type="button" variant="outline" size="sm" onClick={search}>장소 찾기</Button>
          </div>
          {results.length > 0 && (
            <ul aria-label="찾은 장소" className="flex flex-wrap gap-1">
              {results.map((r, i) => (
                <li key={i}>
                  <Button type="button" variant="outline" size="sm" onClick={() => pick(r)}>{r.place_name}</Button>
                </li>
              ))}
            </ul>
          )}
          {failed ? (
            <p role="alert" className="text-sm text-destructive">카카오맵을 불러오지 못했습니다 — 키와 카카오 개발자 콘솔에 등록한 사이트 도메인을 확인하세요</p>
          ) : (
            <>
              <p className="text-sm text-muted-foreground">지도를 누르면 그 자리를 고릅니다. 키보드로는 장소 검색 결과에서 고르세요.</p>
              <div ref={box} aria-hidden="true" className="h-64 w-full max-w-full" />
            </>
          )}
          <p className="text-sm">{pos ? `고른 위치: ${pos.lat.toFixed(7)}, ${pos.lng.toFixed(7)}` : "아직 자리를 고르지 않았습니다"}</p>
          <div className="space-y-1">
            <Label htmlFor={`${ids}-zoom`}>확대 수준 (1 가장 가깝게 ~ 14 가장 멀리)</Label>
            <select id={`${ids}-zoom`} className="h-9 w-full rounded-md border px-2" value={level} onChange={(e) => zoomTo(Number(e.target.value))}>
              {Array.from({ length: 14 }, (_, i) => <option key={i}>{i + 1}</option>)}
            </select>
          </div>
          <div className="space-y-1">
            <Label htmlFor={`${ids}-name`}>이름</Label>
            <Input id={`${ids}-name`} value={name} maxLength={100} autoComplete="off" onChange={(e) => setName(e.target.value)} onKeyDown={onEnter(submit)} />
          </div>
          {message && <p role="alert" className="text-sm text-destructive">{message.text}</p>}
          <Button type="button" size="sm" onClick={submit}>본문에 넣기</Button>
        </>
      )}
      <Button type="button" variant="outline" size="sm" onClick={onClose}>지도 닫기</Button>
    </section>
  );
}
