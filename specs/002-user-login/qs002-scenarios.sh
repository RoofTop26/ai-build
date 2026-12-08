#!/usr/bin/env bash
API=http://localhost:8080
H=$(mktemp); B=$(mktemp)
pass=0; fail=0
ok(){ if [ "$1" = "$2" ]; then echo "  PASS $3 ($1)"; pass=$((pass+1)); else echo "  FAIL $3: got $1 want $2"; fail=$((fail+1)); fi; }
req(){ # method path [data] [extra curl args...]
  local m=$1 p=$2 d=$3; shift 3
  if [ -n "$d" ]; then curl -s -o $B -D $H -w '%{http_code}' -X $m "$API$p" -H 'Content-Type: application/json' -d "$d" "$@"
  else curl -s -o $B -D $H -w '%{http_code}' -X $m "$API$p" "$@"; fi; }
login(){ req POST "$1" "{\"username\":\"$2\",\"password\":\"$3\"}"; }
tok(){ sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p' $B; }
ck(){ grep -i "^set-cookie: $1=" $H | sed "s/^[^=]*=\([^;]*\).*/\1/" | tr -d '\r'; }
hdr(){ grep -i "^$1:" $H | cut -d' ' -f2- | tr -d '\r'; }
body(){ cat $B; }
redis(){ docker exec qs002-redis redis-cli "$@" >/dev/null; }
sql(){ docker exec -i qs002-mysql mysql -N -uqs -pqs-pass user_management -e "$1" 2>/dev/null; }
clearlocks(){ for k in $(docker exec qs002-redis redis-cli --scan --pattern '*-login:*'); do redis DEL "$k"; done; }

echo "== 1. US1 sign-in"
t0=$(date +%s%N); c=$(login /portal/login alice Alice-Pass-1); t1=$(date +%s%N)
ok $c 200 "active user signs in (API $(( (t1-t0)/1000000 )) ms)"
grep -q '"role":"USER"' $B && ok yes yes "profile role USER" || ok no yes "profile role USER"
grep -q '\$2[aby]\$' $B && ok leak none "no hash in login body" || ok none none "no hash in login body"
c=$(login /portal/login ' ALICE ' Alice-Pass-1); ok $c 200 "case/space-insensitive username"
c=$(login /portal/login ghost whatever); g=$(body); ok $c 401 "unknown username"
c=$(login /portal/login alice wrong); ok $c 401 "wrong password"; ok "$(body)" "$g" "same body for unknown vs wrong password"
c=$(login /portal/login pending Pending-Pass-1); ok $c 403 "inactive + correct password"
ok "$(body)" '{"error":"Tài khoản chưa được kích hoạt"}' "inactive message"
ok "$(ck user_refresh)" "" "no cookie for inactive"
c=$(login /portal/login pending wrong); ok "$(body)" "$g" "inactive + wrong password = generic"
c=$(req POST /portal/login '{"username":"","password":""}'); ok $c 400 "empty fields rejected"
clearlocks

echo "== 2. US2 lockout per portal"
for i in 1 2 3 4 5; do login /portal/login shared wrong >/dev/null; done
c=$(login /portal/login shared User-Pass-1); ok $c 429 "6th portal attempt locked even with correct password"
echo "     Retry-After: $(hdr retry-after) s; $(body)"
c=$(login /admin/login shared Admin-Pass-1); ok $c 200 "admin portal not locked for same username"
clearlocks
for i in 1 2 3 4 5; do login /admin/login shared wrong >/dev/null; done
c=$(login /admin/login shared Admin-Pass-1); ok $c 429 "admin locked"
c=$(login /portal/login shared User-Pass-1); ok $c 200 "portal not locked for same username"
clearlocks
c=$(login /portal/login shared User-Pass-1); ok $c 200 "works again once the lock is gone"

echo "== 3. US3 renewal"
login /portal/login alice Alice-Pass-1 >/dev/null; A1=$(tok); R1=$(ck user_refresh)
grep -i '^set-cookie: user_refresh' $H | grep -qi 'HttpOnly' && grep -i '^set-cookie: user_refresh' $H | grep -qi 'Path=/portal' && ok yes yes "cookie HttpOnly, Path=/portal" || ok no yes "cookie flags"
c=$(req POST /portal/refresh '' -H "Cookie: user_refresh=$R1"); ok $c 401 "refresh without X-Requested-With"
c=$(req POST /portal/refresh '' -H "Cookie: user_refresh=$R1" -H 'X-Requested-With: user-portal'); ok $c 200 "refresh rotates"
R2=$(ck user_refresh); [ "$R2" != "$R1" ] && ok rotated rotated "new refresh cookie" || ok same rotated "new refresh cookie"
c=$(req POST /portal/refresh '' -H "Cookie: user_refresh=$R1" -H 'X-Requested-With: user-portal'); ok $c 401 "reuse within 10 s refused"
c=$(req POST /portal/refresh '' -H "Cookie: user_refresh=$R2" -H 'X-Requested-With: user-portal'); ok $c 200 "session kept after grace-window reuse"
R3=$(ck user_refresh)
sql "UPDATE users SET status='INACTIVE' WHERE username='alice'"
c=$(req POST /portal/refresh '' -H "Cookie: user_refresh=$R3" -H 'X-Requested-With: user-portal'); ok $c 401 "deactivated user cannot renew"
grep -i '^set-cookie: user_refresh=;' $H | grep -qi 'Max-Age=0' && ok yes yes "cookie cleared" || ok no yes "cookie cleared"
sql "UPDATE users SET status='ACTIVE' WHERE username='alice'"
c=$(req POST /portal/refresh '' -H "Cookie: user_refresh=$R3" -H 'X-Requested-With: user-portal'); ok $c 401 "session stays revoked after reactivation"

echo "== 4. US4 sign-out"
login /portal/login shared User-Pass-1 >/dev/null; LA=$(tok); LR=$(ck user_refresh)
login /portal/login shared User-Pass-1 >/dev/null; PA=$(tok); PR=$(ck user_refresh)
login /admin/login shared Admin-Pass-1 >/dev/null; AA=$(tok); AR=$(ck admin_refresh)
c=$(req POST /portal/logout '' -H "Authorization: Bearer $LA"); ok $c 204 "logout"
c=$(req GET /portal/me '' -H "Authorization: Bearer $LA"); ok $c 401 "old access token replay"
c=$(req POST /portal/refresh '' -H "Cookie: user_refresh=$LR" -H 'X-Requested-With: user-portal'); ok $c 401 "old refresh token replay"
c=$(req GET /portal/me '' -H "Authorization: Bearer $PA"); ok $c 200 "other device still signed in"
c=$(req GET /admin/me '' -H "Authorization: Bearer $AA"); ok $c 200 "admin session still signed in"

echo "== 5. US5 isolation"
c=$(req GET /admin/me '' -H "Authorization: Bearer $PA"); ok $c 403 "user token on /admin/me"
c=$(req GET /portal/me '' -H "Authorization: Bearer $AA"); ok $c 403 "admin token on /portal/me"
c=$(req POST /admin/refresh '' -H "Cookie: admin_refresh=$PR" -H 'X-Requested-With: admin-portal'); ok $c 401 "user refresh token on /admin/refresh"
c=$(req POST /portal/refresh '' -H "Cookie: user_refresh=$AR" -H 'X-Requested-With: user-portal'); ok $c 401 "admin refresh token on /portal/refresh"
c=$(req GET /portal/me ''); ok $c 401 "no token on /portal/me"
c=$(req GET /portal/me '' -H "Authorization: Bearer $PA"); grep -q '\$2[aby]\$' $B && ok leak none "no hash in /portal/me" || ok none none "no hash in /portal/me"

echo "== 6. Security"
docker stop qs002-redis >/dev/null
c=$(login /portal/login alice Alice-Pass-1); ok $c 503 "Redis down -> 503"; ok "$(ck user_refresh)" "" "no cookie while Redis down"
docker start qs002-redis >/dev/null; for i in $(seq 1 20); do docker exec qs002-redis redis-cli ping 2>/dev/null | grep -q PONG && break; done
c=$(login /portal/login alice Alice-Pass-1); ok $c 200 "sign-in works again after Redis returns"
echo "     audit (event_type|account_type|count):"; sql "SELECT event_type, account_type, COUNT(*) FROM auth_audit_events GROUP BY event_type, account_type ORDER BY account_type, event_type" | sed 's/^/       /'
n=$(sql "SELECT COUNT(*) FROM auth_audit_events WHERE event_type='LOGIN_INACTIVE' AND account_type='USER'"); [ "$n" -ge 1 ] && ok yes yes "LOGIN_INACTIVE audited as USER" || ok no yes "LOGIN_INACTIVE audited"
echo "== TOTAL: $pass passed, $fail failed"
