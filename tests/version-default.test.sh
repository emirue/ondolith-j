#!/usr/bin/env bash
# jar 와 프런트의 기본 판이 같은 글자인지(4-G). 판을 주지 않고 만든 jar 는 <shell-url><jar 판>/index.html 을 가져오고(4-D PD-7),
# 판을 주지 않고 만든 프런트는 dist/assets/shell/<기본 판>/index.html 을 만든다 — 어긋나면 껍데기가 없어 문서 요청이 503 이다. Docker 가 필요 없다.
set -u
cd "$(dirname "$0")/.."
pass=0; fail=0

jar=$(sed -n 's|.*<revision>\(.*\)</revision>.*|\1|p' src/back/pom.xml)
front=$(sed -n 's|.*ONDOLITHJ_VERSION ?? "\([^"]*\)".*|\1|p' src/front/vite.config.ts)
if [ -n "$jar" ] && [ "$jar" = "$front" ]; then pass=$((pass+1))
else fail=$((fail+1)); echo "FAIL: 기본 판이 다르다(pom.xml revision='$jar', vite.config.ts='$front')"; fi

echo "version-default: 통과 $pass / 실패 $fail"
[ "$fail" -eq 0 ]
