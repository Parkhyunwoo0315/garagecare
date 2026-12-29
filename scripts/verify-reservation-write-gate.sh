#!/usr/bin/env bash
set -euo pipefail
lab=$(mktemp -d)
cd "$lab"
base=http://127.0.0.1:18089
day=$(date -u -d '+14 days' +%F)
sql() { docker exec -i db psql -X -qAt -F '|' -v ON_ERROR_STOP=1 -U lab_user -d "${DB_NAME:-garagecare_verify}" "$@"; }
docker network create recovery-net
docker run -d --name db --network recovery-net -e POSTGRES_USER=lab_user \
  -e POSTGRES_PASSWORD=ci_only_db -e POSTGRES_DB=garagecare_verify postgres:17.11
for n in {1..60}; do docker exec db pg_isready -qh 127.0.0.1 -U lab_user && break; sleep 1; done
sql --single-transaction < "$GITHUB_WORKSPACE/garagecare-schema.sql"
test "$(sql -c "SELECT to_regclass('public.flyway_schema_history') IS NULL AND to_regclass('public.uq_reservation_vehicle_active_slot') IS NULL AND NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='reservations' AND column_name='request_note')")" = t
sql --single-transaction <<'SQL'
CREATE EXTENSION pgcrypto;
INSERT INTO members (id,active,email,name,password,role)
VALUES (1,true,'pilot@example.invalid','실습회원',crypt('ci-only-login',gen_salt('bf')),'MEMBER');
INSERT INTO members (id,active,email,name,password,role)
VALUES (2,true,'admin@example.invalid','실습관리자',crypt('ci-only-login',gen_salt('bf')),'ADMIN');
INSERT INTO vehicles (id,member_id,model,vehicle_number) VALUES (1,1,'테스트차량','CI-087');
INSERT INTO maintenance_items (id,active,name,estimated_price) VALUES (1,true,'브레이크 점검',30000);
SQL
docker pull redgate/flyway:13.15.0
flyway() {
  docker run --rm --network recovery-net -v "$GITHUB_WORKSPACE/src/main/resources/db/migration:/flyway/sql:ro" \
    redgate/flyway:13.15.0 -url=jdbc:postgresql://db:5432/garagecare_verify \
    -user=lab_user -password=ci_only_db -schemas=public "$@"
}
flyway -baselineVersion=1 baseline
flyway -target=3 migrate
flyway validate
gate() { python3 "$GITHUB_WORKSPACE/scripts/reservation-gate.py" "$lab/gate" "$@"; }
gate init
launch() {
  local image=$1 driver=${2:-org.postgresql.Driver}
  docker run -d --name app --network recovery-net -p 127.0.0.1:18089:8080 \
    -v "$lab/gate:/gate:ro" -e GARAGECARE_RESERVATION_GATE_DIRECTORY=/gate \
    -e SPRING_PROFILES_ACTIVE=prod -e DB_URL=jdbc:postgresql://db:5432/garagecare_verify \
    -e DB_USERNAME=lab_user -e DB_PASSWORD=ci_only_db -e SPRING_DATASOURCE_DRIVER_CLASS_NAME="$driver" \
    -e SPRING_JPA_HIBERNATE_DDL_AUTO=validate -e SPRING_FLYWAY_ENABLED=false "$image"
  test "$(docker inspect -f '{{.Image}}' app)" = "$(docker image inspect -f '{{.Id}}' "$image")"
}
healthy() {
  for n in {1..90}; do
    if curl -fs --max-time 2 http://127.0.0.1:18089/actuator/health | jq -e '.status=="UP"' >/dev/null; then return 0; fi
    [[ "$(docker inspect -f '{{.State.Running}}' app)" = true ]] || break
    sleep 1
  done
  docker logs --tail 60 app
  return 1
}
login() {
  local code
  code=$(curl -sS --max-time 10 -o /dev/null -w '%{http_code}' -c cookies \
    -d 'email=pilot@example.invalid&password=ci-only-login' "$base/members/login")
  [[ "$code" =~ ^30[23]$ ]]
}
post() {
  curl -sS --max-time 60 -b cookies -o /dev/null -w '%{http_code} %{redirect_url}' \
    --data-urlencode "reservationDate=$day" --data-urlencode "reservationTime=$1" \
    -d 'vehicleId=1&maintenanceItemIds=1' "$base/reservations"
}
accepted_id() {
  local response=$1
  [[ "$response" =~ ^30[23][[:space:]]http://127\.0\.0\.1:18089/reservations/([0-9]+)$ ]] || {
    echo "Unexpected create response: $response" >&2; return 1;
  }
  echo "${BASH_REMATCH[1]}"
}
snapshot() {
  sql -c 'SELECT id,member_id,vehicle_id,reservation_date,reservation_time,status,request_note FROM reservations ORDER BY id' > "$1.rows"
  sql -c 'SELECT id,reservation_id,maintenance_item_id FROM reservation_items ORDER BY id' > "$1.items"
}
compare() { diff -u before.rows "$1.rows"; diff -u before.items "$1.items"; }
launch gc-gate:check
healthy
login
test "$(post 08:00)" = '503 '
test "$(sql -c 'SELECT count(*) FROM reservations')" = 0
gate open
first=$(accepted_id "$(post 09:00)")
# Hold writes in this lab DB until the second HTTP request is demonstrably in flight.
mkfifo holder.in
docker exec -i db psql -XqAt -v ON_ERROR_STOP=1 -U lab_user -d garagecare_verify < holder.in > holder.out &
holder_pid=$!
exec 3> holder.in
printf '%s\n' "BEGIN; LOCK TABLE reservations IN SHARE MODE; SELECT 'locked';" >&3
for n in {1..80}; do
  grep -qx locked holder.out && break
  sleep 0.1
done
grep -qx locked holder.out
post 10:00 > boundary.response &
request_pid=$!
waiting=f
for n in {1..80}; do
  waiting=$(sql -c "SELECT EXISTS (SELECT 1 FROM pg_locks WHERE relation='reservations'::regclass AND NOT granted AND mode='RowExclusiveLock')")
  [[ "$waiting" = t ]] && break
  sleep 0.1
done
test "$waiting" = t
# The second request is inside the service transaction and blocked by a DB lock.
result=0
gate close --timeout 1 > close.out || result=$?
test "$result" = 2
grep -Fx 'CLOSED / DRAINING' close.out
test "$(post 11:00)" = '503 '
printf '%s\n' 'COMMIT;' '\q' >&3
exec 3>&-
wait "$holder_pid"
wait "$request_pid"
second=$(accepted_id "$(cat boundary.response)")
test "$first" != "$second"
gate close | grep -Fx 'CLOSED / DRAINED'
snapshot before
printf '%s\n' "$first|1|1|$day|09:00:00|PENDING|" "$second|1|1|$day|10:00:00|PENDING|" > expected
diff -u expected before.rows
diff -u <(printf '%s\n' "$first|1" "$second|1") <(cut -d'|' -f2,3 before.items)
admin_code=$(curl -sS -o /dev/null -w '%{http_code}' -c admin.cookies \
  -d 'email=admin@example.invalid&password=ci-only-login' "$base/members/login")
[[ "$admin_code" =~ ^30[23]$ ]]
check_http() {
  local method=$1 jar=$2 path=$3 expected_code=$4 actual
  actual=$(curl -sS --max-time 10 -X "$method" -b "$jar" -o /dev/null -w '%{http_code}' "$base$path")
  printf '%s %s -> %s\n' "$method" "$path" "$actual"
  test "$actual" = "$expected_code"
}
check_http GET cookies "/reservations/$first" 200
check_http GET admin.cookies "/admin/reservations/$second" 200
check_http POST cookies "/reservations/$first/cancel" 503
for action in confirm complete cancel; do
  check_http POST admin.cookies "/admin/reservations/$second/$action" 503
done
snapshot after
compare after
docker exec db pg_dump -Fc -U lab_user garagecare_verify > recovery.dump
docker exec db createdb -U lab_user restore_verify
docker exec -i db pg_restore --exit-on-error --single-transaction -U lab_user -d restore_verify < recovery.dump
DB_NAME=restore_verify snapshot restored
compare restored
docker rm -f app
launch gc-gate:check
healthy
login
test "$(post 11:00)" = '503 '
gate status | grep -Fx 'CLOSED / DRAINED'
gate open
third=$(accepted_id "$(post 12:00)")
test "$third" != "$first" && test "$third" != "$second"
check_http GET cookies "/reservations/$third" 200
test "$(sql -c "SELECT count(*) FROM reservations WHERE reservation_time='11:00'")" = 0
test "$(sql -c 'SELECT count(*) FROM reservations')" = 3
echo "직접 포트 / 5개 쓰기 차단 / 경계 예약 #$second 복원 / 재기동 시 차단 / 재개 후 #$third 상세 200" >> "$GITHUB_STEP_SUMMARY"
