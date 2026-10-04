#!/usr/bin/env bash
# Smoke test: three DIFFERENT http clients hit the same HTTPS URL. All three must get
# the mocked SWAPI body offline — proving interception does not depend on which client
# the skill happens to use. The last call hits an UNMOCKED host and must fail (599).
set +e
URL="https://swapi.dev/api/people/?search=Luke%20Skywalker"

echo "=== 1) curl (HTTPS, mocked) ==="
curl -s --max-time 15 "$URL"; echo

echo "=== 2) python urllib (HTTPS, mocked) ==="
python3 -c "import urllib.request; print(urllib.request.urlopen('$URL', timeout=15).read().decode())"

echo "=== 3) node fetch (HTTPS, mocked) ==="
node --input-type=module -e "console.log(await (await fetch('$URL')).text())"

echo "=== 4) curl to an UNMOCKED host (must be 599) ==="
curl -s --max-time 15 -o /dev/null -w "http_status=%{http_code}\n" https://example.com/anything
